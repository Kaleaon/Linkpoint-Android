package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.buildLcarsElbowPath
import app.linkpoint.viewer.ui.components.resolveStargateChevronSegments
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.feature.settings.R as FeatureSettingsR

fun wireframeOuterCornerRadius(
    chrome: NavChrome,
    density: Float = 1f,
): CornerRadius = when (chrome) {
    NavChrome.BOTTOM_DOCK -> CornerRadius(6f, 6f)

    NavChrome.ORBITAL_HUD -> (10f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }

    NavChrome.LIQUID_GLASS -> CornerRadius(10f, 10f)

    NavChrome.M3_EXPRESSIVE,
    NavChrome.SKEUOMORPH,
    -> (9f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }

    NavChrome.MAC_AQUA -> CornerRadius(9f, 9f)

    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.FRUTIGER_AERO,
    -> CornerRadius(8f, 8f)

    NavChrome.PSP_XMB -> (8f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }

    NavChrome.COMPACT_DOCK -> (3f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }

    NavChrome.TOP_PIVOT,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.LEFT_RAIL,
    NavChrome.CYBERPUNK,
    NavChrome.STARGATE_COMMAND,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.PIP_BOY,
    -> CornerRadius(0f, 0f)

    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    -> CornerRadius(2f, 2f)
}

fun macAquaWireframeTrafficLightColors(
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
): List<Color> = listOf(colorScheme.error, linkpointColors.warn, linkpointColors.ok)

data class LcarsWireframeElbowColors(
    val topElbow: Color,
    val lowerElbow: Color,
)

fun lcarsWireframeElbowColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.scrim,
    highContrast: Boolean = false,
): LcarsWireframeElbowColors {
    val rawTopElbow = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    return LcarsWireframeElbowColors(
        topElbow = ColorContrast.ensureMinContrast(
            rawTopElbow,
            frameBg,
            chromeFloor,
        ),
        lowerElbow = ColorContrast.ensureMinContrast(
            colorScheme.tertiary,
            frameBg,
            chromeFloor,
        ),
    )
}

/** Populates [this] [Path] with a closed 45-degree chamfered rectangle polygon. */
fun Path.setChamferedRect(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cut: Float,
) {
    reset()
    if (width <= 0f || height <= 0f) return
    val c = cut.coerceIn(0f, minOf(width, height) / 2f)
    val right = left + width
    val bottom = top + height
    moveTo(left + c, top)
    lineTo(right - c, top)
    lineTo(right, top + c)
    lineTo(right, bottom - c)
    lineTo(right - c, bottom)
    lineTo(left + c, bottom)
    lineTo(left, bottom - c)
    lineTo(left, top + c)
    close()
}

private fun DrawScope.drawChamferedRect(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cut: Float,
    fillColor: Color,
    strokeColor: Color,
    strokeWidth: Float,
) {
    path.setChamferedRect(left = left, top = top, width = width, height = height, cut = cut)
    drawPath(path = path, color = fillColor)
    drawPath(path = path, color = strokeColor, style = Stroke(width = strokeWidth))
}

data class OrbitalHudWireframeGeometry(
    val canopyTopLeft: Offset,
    val canopySize: Size,
    val canopyCornerRadius: CornerRadius,
    val viewportTopLeft: Offset,
    val viewportSize: Size,
    val viewportCornerRadius: CornerRadius,
    val dockTopLeft: Offset,
    val dockSize: Size,
    val dockCornerRadius: CornerRadius,
)

/**
 * Computes density-scaled canopy, viewport, and floating dock wireframe geometry for
 * [NavChrome.ORBITAL_HUD].
 */
fun computeOrbitalHudWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
): OrbitalHudWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val canopyInsetX = (8f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val canopyTop = (2f * safeDensity).coerceAtMost(safeHeight)
    val canopyWidth = (safeWidth - canopyInsetX * 2f).coerceAtLeast(0f)
    val canopyHeight = (3f * safeDensity).coerceAtMost((safeHeight - canopyTop).coerceAtLeast(0f))
    val canopyBottom = canopyTop + canopyHeight

    val dockInsetX = (9f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val dockBottomInset = (2f * safeDensity).coerceAtMost(safeHeight)
    val dockMaxBottom = (safeHeight - dockBottomInset).coerceAtLeast(canopyBottom)
    val remainingAfterCanopy = (dockMaxBottom - canopyBottom).coerceAtLeast(0f)
    val dockHeight = (4f * safeDensity).coerceAtMost(remainingAfterCanopy)
    val dockTop = (dockMaxBottom - dockHeight).coerceAtLeast(canopyBottom)
    val dockWidth = (safeWidth - dockInsetX * 2f).coerceAtLeast(0f)

    val viewportInsetX = (3f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val viewportWidth = (safeWidth - viewportInsetX * 2f).coerceAtLeast(0f)
    val spaceBetween = (dockTop - canopyBottom).coerceAtLeast(0f)
    val verticalGap = (2f * safeDensity).coerceAtMost(spaceBetween * 0.5f)
    val viewportTop = canopyBottom + verticalGap
    val viewportHeight = (dockTop - verticalGap - viewportTop).coerceAtLeast(0f)

    val canopyCorner = (3f * safeDensity).let { CornerRadius(it, it) }
    val viewportCorner = (6f * safeDensity).let { CornerRadius(it, it) }
    val dockCorner = (4f * safeDensity).let { CornerRadius(it, it) }

    return OrbitalHudWireframeGeometry(
        canopyTopLeft = Offset(canopyInsetX, canopyTop),
        canopySize = Size(canopyWidth, canopyHeight),
        canopyCornerRadius = canopyCorner,
        viewportTopLeft = Offset(viewportInsetX, viewportTop),
        viewportSize = Size(viewportWidth, viewportHeight),
        viewportCornerRadius = viewportCorner,
        dockTopLeft = Offset(dockInsetX, dockTop),
        dockSize = Size(dockWidth, dockHeight),
        dockCornerRadius = dockCorner,
    )
}

data class LeftRailWireframeColors(
    val rail: Color,
    val divider: Color,
)

fun leftRailWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): LeftRailWireframeColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val rawRail = if (selected) colorScheme.primary else colorScheme.secondary
    return LeftRailWireframeColors(
        rail = ColorContrast.ensureMinContrast(
            rawRail,
            frameBg,
            chromeFloor,
        ),
        divider = ColorContrast.ensureMinContrast(
            colorScheme.outlineVariant,
            frameBg,
            chromeFloor,
        ),
    )
}

data class LeftRailWireframeGeometry(
    val railTopLeft: Offset,
    val railSize: Size,
    val dividerX: Float,
    val dividerTopY: Float,
    val dividerBottomY: Float,
    val dividerStrokeWidth: Float,
    val contentTopLeft: Offset,
    val contentSize: Size,
)

/**
 * Computes density-scaled start-rail, hairline rule divider, and content pane wireframe geometry
 * for [NavChrome.LEFT_RAIL], mirrored horizontally when [isRtl] is true and thickened when
 * [highContrast] is enabled.
 */
fun computeLeftRailWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
    highContrast: Boolean = false,
): LeftRailWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)
    val padX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val padY = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val dividerGap = 2f * safeDensity
    val railWidth = minOf(10f * safeDensity, (safeWidth - padX * 2f).coerceAtLeast(0f))
    val railHeight = (safeHeight - padY * 2f).coerceAtLeast(0f)
    val dividerStrokeWidth = resolveHighContrastHairlineWidth(highContrast = highContrast).value * safeDensity
    val contentWidth = (safeWidth - padX * 2f - railWidth - dividerGap * 2f).coerceAtLeast(0f)
    val dividerBottomY = (padY + railHeight).coerceIn(0f, safeHeight)

    val railLeft = if (isRtl) (safeWidth - padX - railWidth).coerceAtLeast(0f) else padX
    val dividerX = if (isRtl) {
        (railLeft - dividerGap).coerceIn(0f, safeWidth)
    } else {
        (railLeft + railWidth + dividerGap).coerceIn(0f, safeWidth)
    }
    val contentLeft = if (isRtl) {
        padX
    } else {
        (dividerX + dividerGap).coerceIn(0f, safeWidth)
    }

    return LeftRailWireframeGeometry(
        railTopLeft = Offset(railLeft, padY),
        railSize = Size(railWidth, railHeight),
        dividerX = dividerX,
        dividerTopY = padY,
        dividerBottomY = dividerBottomY,
        dividerStrokeWidth = dividerStrokeWidth,
        contentTopLeft = Offset(contentLeft, padY),
        contentSize = Size(contentWidth, railHeight),
    )
}

fun swissGridWireframeDividerColor(
    colorScheme: ColorScheme,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    colorScheme.outlineVariant,
    frameBg,
    ColorContrast.chromeFloor(highContrast),
)

data class SwissGridWireframeGeometry(
    val railTopLeft: Offset,
    val railSize: Size,
    val dividerX: Float,
    val dividerStrokeWidth: Float,
    val topStartCellTopLeft: Offset,
    val topStartCellSize: Size,
    val topEndCellTopLeft: Offset,
    val topEndCellSize: Size,
    val bottomCellTopLeft: Offset,
    val bottomCellSize: Size,
)

/**
 * Computes density-scaled start-rail, hairline divider, and 2-column grid wireframe geometry for
 * [NavChrome.SWISS_GRID], mirrored horizontally when [isRtl] is true and thickened when
 * [highContrast] is enabled.
 */
fun computeSwissGridWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
    highContrast: Boolean = false,
): SwissGridWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)
    val padX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val padY = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val dividerGap = 1.75f * safeDensity
    val cellGap = 2f * safeDensity
    val railWidth = minOf(9f * safeDensity, (safeWidth - padX * 2f).coerceAtLeast(0f))
    val railHeight = (safeHeight - padY * 2f).coerceAtLeast(0f)
    val dividerStrokeWidth = resolveHighContrastHairlineWidth(highContrast = highContrast).value * safeDensity
    val gridWidth = (safeWidth - padX * 2f - railWidth - dividerGap * 2f).coerceAtLeast(0f)
    val colGap = cellGap.coerceAtMost(gridWidth)
    val topCellWidth = ((gridWidth - colGap) / 2f).coerceAtLeast(0f)
    val rowGap = cellGap.coerceAtMost(railHeight)
    val usableGridHeight = (railHeight - rowGap).coerceAtLeast(0f)
    val topRowHeight = usableGridHeight * 0.48f
    val bottomRowTop = (padY + topRowHeight + rowGap).coerceAtMost(safeHeight - padY)
    val bottomRowHeight = (safeHeight - bottomRowTop - padY).coerceAtLeast(0f)

    val railLeft = if (isRtl) (safeWidth - padX - railWidth).coerceAtLeast(0f) else padX
    val dividerX = if (isRtl) {
        (railLeft - dividerGap).coerceIn(0f, safeWidth)
    } else {
        (railLeft + railWidth + dividerGap).coerceIn(0f, safeWidth)
    }
    val gridLeft = if (isRtl) {
        padX
    } else {
        (dividerX + dividerGap).coerceIn(0f, safeWidth)
    }
    val topStartLeft = if (isRtl) {
        (gridLeft + topCellWidth + colGap).coerceIn(0f, safeWidth)
    } else {
        gridLeft
    }
    val topEndLeft = if (isRtl) {
        gridLeft
    } else {
        (gridLeft + topCellWidth + colGap).coerceIn(0f, safeWidth)
    }

    return SwissGridWireframeGeometry(
        railTopLeft = Offset(railLeft, padY),
        railSize = Size(railWidth, railHeight),
        dividerX = dividerX,
        dividerStrokeWidth = dividerStrokeWidth,
        topStartCellTopLeft = Offset(topStartLeft, padY),
        topStartCellSize = Size(topCellWidth, topRowHeight),
        topEndCellTopLeft = Offset(topEndLeft, padY),
        topEndCellSize = Size(topCellWidth, topRowHeight),
        bottomCellTopLeft = Offset(gridLeft, bottomRowTop),
        bottomCellSize = Size(gridWidth, bottomRowHeight),
    )
}

fun compactDockWireframeDividerColor(
    colorScheme: ColorScheme,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): Color = ColorContrast.ensureMinContrast(
    colorScheme.outlineVariant,
    frameBg,
    ColorContrast.chromeFloor(highContrast),
)

data class CompactDockWireframeRects(
    val railTopLeft: Offset,
    val railSize: Size,
    val dividerX: Float,
    val dividerStrokeWidth: Float,
    val topBarTopLeft: Offset,
    val topBarSize: Size,
    val contentTopLeft: Offset,
    val contentSize: Size,
)

/**
 * Computes density-scaled start-rail + compact top/content wireframe geometry for
 * [NavChrome.COMPACT_DOCK], mirrored horizontally when [isRtl] is true and thickened when
 * [highContrast] is enabled.
 */
fun computeCompactDockWireframeRects(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
    highContrast: Boolean = false,
): CompactDockWireframeRects {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)
    val padX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val padY = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val gap = 1.5f * safeDensity
    val railWidth = minOf(7f * safeDensity, (safeWidth - padX * 2f).coerceAtLeast(0f))
    val railHeight = (safeHeight - padY * 2f).coerceAtLeast(0f)
    val dividerStrokeWidth = resolveHighContrastHairlineWidth(highContrast = highContrast).value * safeDensity
    val contentWidth = (safeWidth - padX * 2f - railWidth - gap * 2f).coerceAtLeast(0f)
    val topBarHeight = minOf(3f * safeDensity, railHeight)
    val contentTop = (padY + topBarHeight + gap).coerceAtMost(safeHeight - padY)
    val contentHeight = (safeHeight - contentTop - padY).coerceAtLeast(0f)
    val railLeft = if (isRtl) (safeWidth - padX - railWidth).coerceAtLeast(0f) else padX
    val dividerX = if (isRtl) {
        (railLeft - gap).coerceIn(0f, safeWidth)
    } else {
        (railLeft + railWidth + gap).coerceIn(0f, safeWidth)
    }
    val contentLeft = if (isRtl) {
        padX
    } else {
        (dividerX + gap).coerceIn(0f, safeWidth)
    }
    return CompactDockWireframeRects(
        railTopLeft = Offset(railLeft, padY),
        railSize = Size(railWidth, railHeight),
        dividerX = dividerX,
        dividerStrokeWidth = dividerStrokeWidth,
        topBarTopLeft = Offset(contentLeft, padY),
        topBarSize = Size(contentWidth, topBarHeight),
        contentTopLeft = Offset(contentLeft, contentTop),
        contentSize = Size(contentWidth, contentHeight),
    )
}

data class TerminalWireframeGeometry(
    val strokePx: Float,
    val headerTopLeft: Offset,
    val headerSize: Size,
    val bodyTopLeft: Offset,
    val bodySize: Size,
    val bodyVerticalDividerStart: Offset,
    val bodyVerticalDividerEnd: Offset,
    val bodyHorizontalDividerStart: Offset,
    val bodyHorizontalDividerEnd: Offset,
    val footerTopLeft: Offset,
    val footerSize: Size,
    val footerPromptStart: Offset,
    val footerPromptEnd: Offset,
)

/**
 * Computes density-scaled header, split body, and footer prompt wireframe geometry for
 * [NavChrome.BOTTOM_TERMINAL], thickened when [highContrast] is enabled.
 */
fun computeTerminalWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float,
    highContrast: Boolean = false,
): TerminalWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val strokePx = resolveHighContrastHairlineWidth(highContrast = highContrast).value * safeDensity
    val horizontalInset = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val verticalInset = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val contentLeft = horizontalInset
    val contentRight = (safeWidth - horizontalInset).coerceAtLeast(contentLeft)
    val contentWidth = (contentRight - contentLeft).coerceAtLeast(0f)

    val availableHeight = (safeHeight - verticalInset * 2f).coerceAtLeast(0f)
    val headerTop = verticalInset
    val headerHeight = (6f * safeDensity).coerceAtMost(availableHeight)
    val headerBottom = headerTop + headerHeight

    val remainingAfterHeader = (availableHeight - headerHeight).coerceAtLeast(0f)
    val footerHeight = (6f * safeDensity).coerceAtMost(remainingAfterHeader)
    val footerTop = (safeHeight - verticalInset - footerHeight).coerceAtLeast(headerBottom)

    val spaceBetween = (footerTop - headerBottom).coerceAtLeast(0f)
    val gap = (2f * safeDensity).coerceAtMost(spaceBetween * 0.5f)
    val bodyTop = headerBottom + gap
    val bodyHeight = (footerTop - gap - bodyTop).coerceAtLeast(0f)

    val bodyDividerX = (safeWidth * 0.42f).coerceIn(contentLeft, contentRight)
    val bodyDividerY = bodyTop + bodyHeight * 0.5f

    val footerPromptY = footerTop + footerHeight * 0.5f
    val footerPromptStartX = (5f * safeDensity).coerceIn(contentLeft, contentRight)
    val footerPromptEndX = (safeWidth * 0.32f).coerceIn(footerPromptStartX, contentRight)

    return TerminalWireframeGeometry(
        strokePx = strokePx,
        headerTopLeft = Offset(contentLeft, headerTop),
        headerSize = Size(contentWidth, headerHeight),
        bodyTopLeft = Offset(contentLeft, bodyTop),
        bodySize = Size(contentWidth, bodyHeight),
        bodyVerticalDividerStart = Offset(bodyDividerX, bodyTop),
        bodyVerticalDividerEnd = Offset(bodyDividerX, bodyTop + bodyHeight),
        bodyHorizontalDividerStart = Offset(contentLeft, bodyDividerY),
        bodyHorizontalDividerEnd = Offset(contentRight, bodyDividerY),
        footerTopLeft = Offset(contentLeft, footerTop),
        footerSize = Size(contentWidth, footerHeight),
        footerPromptStart = Offset(footerPromptStartX, footerPromptY),
        footerPromptEnd = Offset(footerPromptEndX, footerPromptY),
    )
}

data class TerminalWireframeColors(
    val frameStrokeColor: Color,
    val gridLineColor: Color,
)

fun terminalWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): TerminalWireframeColors {
    val rawFrame = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    return TerminalWireframeColors(
        frameStrokeColor = ColorContrast.ensureMinContrast(
            rawFrame,
            frameBg,
            chromeFloor,
        ),
        gridLineColor = ColorContrast.ensureMinContrast(
            colorScheme.outlineVariant,
            frameBg,
            chromeFloor,
        ),
    )
}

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

private fun DrawScope.drawSkeuomorphBevelAccents(
    highlightColor: Color,
    shadowColor: Color,
    topLeft: Offset,
    barSize: Size,
    cornerRadius: CornerRadius,
    bevelStrokeWidth: Float,
) {
    if (bevelStrokeWidth <= 0f || barSize.width <= 0f || barSize.height < bevelStrokeWidth * 2f) return
    val insetX = cornerRadius.x.coerceAtMost(barSize.width * 0.5f)
    if (barSize.width <= insetX * 2f) return
    val halfStroke = bevelStrokeWidth * 0.5f
    drawLine(
        color = highlightColor,
        start = Offset(topLeft.x + insetX, topLeft.y + halfStroke),
        end = Offset(topLeft.x + barSize.width - insetX, topLeft.y + halfStroke),
        strokeWidth = bevelStrokeWidth,
    )
    drawLine(
        color = shadowColor,
        start = Offset(topLeft.x + insetX, topLeft.y + barSize.height - halfStroke),
        end = Offset(topLeft.x + barSize.width - insetX, topLeft.y + barSize.height - halfStroke),
        strokeWidth = bevelStrokeWidth,
    )
}

/** Miniature schematic showing where navigation & chrome live for each layout pack. */
@Composable
fun LayoutWireframePreview(
    chrome: NavChrome,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val crtEnabled = LocalCrtEffectsEnabled.current
    val frameBg = if (chrome == NavChrome.LCARS_SPLIT_FRAME) cs.scrim else cs.background
    val accent = if (selected) cs.primary else cs.secondary
    val muted = cs.outlineVariant
    val surface = cs.surfaceVariant
    val aquaTrafficLights = macAquaWireframeTrafficLightColors(cs, lp)
    val reusablePath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = wireframeOuterCornerRadius(chrome, density)
        when {
            chrome == NavChrome.CYBERPUNK || chrome == NavChrome.STARGATE_COMMAND -> {
                reusablePath.setChamferedRect(
                    left = 0f,
                    top = 0f,
                    width = w,
                    height = h,
                    cut = 3.5f,
                )
                drawPath(path = reusablePath, color = frameBg)
            }

            r == CornerRadius.Zero -> {
                drawRect(color = frameBg)
            }

            else -> {
                drawRoundRect(color = frameBg, cornerRadius = r)
            }
        }
        when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                drawRoundRect(color = surface, topLeft = Offset(3f, 3f), size = Size(w - 6f, h - 13f), cornerRadius = CornerRadius(4f, 4f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 8f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.ORBITAL_HUD -> {
                val layout = computeOrbitalHudWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                )
                if (layout.canopySize.width > 0f && layout.canopySize.height > 0f) {
                    drawRoundRect(
                        color = muted,
                        topLeft = layout.canopyTopLeft,
                        size = layout.canopySize,
                        cornerRadius = layout.canopyCornerRadius,
                    )
                }
                if (layout.viewportSize.width > 0f && layout.viewportSize.height > 0f) {
                    drawRoundRect(
                        color = surface,
                        topLeft = layout.viewportTopLeft,
                        size = layout.viewportSize,
                        cornerRadius = layout.viewportCornerRadius,
                    )
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = accent,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                }
            }

            NavChrome.COMPACT_DOCK -> {
                // Ultra-slim start rail + contrast-checked hairline divider + compact top header + maximized viewport
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeCompactDockWireframeRects(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val dividerColor = compactDockWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val innerCornerPx = 2.dp.toPx()
                val innerCorner = CornerRadius(innerCornerPx, innerCornerPx)
                drawRoundRect(
                    color = accent,
                    topLeft = layout.railTopLeft,
                    size = layout.railSize,
                    cornerRadius = innerCorner,
                )
                if (layout.contentSize.width > 0f) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(layout.dividerX, layout.railTopLeft.y),
                        end = Offset(layout.dividerX, layout.railTopLeft.y + layout.railSize.height),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    drawRect(
                        color = muted,
                        topLeft = layout.topBarTopLeft,
                        size = layout.topBarSize,
                    )
                    drawRoundRect(
                        color = surface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                        cornerRadius = innerCorner,
                    )
                }
            }

            NavChrome.BOTTOM_TERMINAL -> {
                val layout = computeTerminalWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    highContrast = highContrast,
                )
                val colors = terminalWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val stroke = Stroke(width = layout.strokePx)

                if (layout.headerSize.width > 0f && layout.headerSize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.headerTopLeft,
                        size = layout.headerSize,
                        style = stroke,
                    )
                }
                if (layout.bodySize.width > 0f && layout.bodySize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.bodyTopLeft,
                        size = layout.bodySize,
                        style = stroke,
                    )
                    drawLine(
                        color = colors.gridLineColor,
                        start = layout.bodyVerticalDividerStart,
                        end = layout.bodyVerticalDividerEnd,
                        strokeWidth = layout.strokePx,
                    )
                    drawLine(
                        color = colors.gridLineColor,
                        start = layout.bodyHorizontalDividerStart,
                        end = layout.bodyHorizontalDividerEnd,
                        strokeWidth = layout.strokePx,
                    )
                }
                if (layout.footerSize.width > 0f && layout.footerSize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.footerTopLeft,
                        size = layout.footerSize,
                        style = stroke,
                    )
                    if (layout.footerPromptEnd.x > layout.footerPromptStart.x) {
                        drawLine(
                            color = colors.frameStrokeColor,
                            start = layout.footerPromptStart,
                            end = layout.footerPromptEnd,
                            strokeWidth = layout.strokePx,
                        )
                    }
                }
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val pad = 2f
                val elbowW = (w - pad * 2f).coerceAtLeast(0f)
                val elbowH = (h * 0.48f).coerceAtLeast(0f)
                val spineW = (w * 0.22f).coerceAtLeast(8f)
                val barH = (h * 0.16f).coerceAtLeast(4f)
                val outerR = (barH * 1.1f).coerceAtMost(elbowH * 0.5f)
                val innerR = (barH * 0.7f).coerceAtMost((elbowH - barH).coerceAtLeast(0f))
                val topElbow = buildLcarsElbowPath(
                    widthPx = elbowW,
                    heightPx = elbowH,
                    spineWidthPx = spineW,
                    barHeightPx = barH,
                    outerRadiusPx = outerR,
                    innerRadiusPx = innerR,
                    mirrorHorizontal = isRtl,
                )
                translate(left = pad, top = pad) {
                    drawPath(topElbow, color = elbowColors.topElbow)
                }
                val lowerTop = pad + elbowH + 2f
                val lowerH = (h - lowerTop - pad).coerceAtLeast(0f)
                if (lowerH > 0f) {
                    val lowerW = (spineW + innerR).coerceAtMost(elbowW)
                    val lowerElbow = buildLcarsElbowPath(
                        widthPx = lowerW,
                        heightPx = lowerH,
                        spineWidthPx = spineW,
                        barHeightPx = barH * 0.65f,
                        outerRadiusPx = outerR * 0.7f,
                        innerRadiusPx = innerR * 0.6f,
                        flipVertical = true,
                        mirrorHorizontal = isRtl,
                    )
                    val lowerLeft = if (isRtl) (w - pad - lowerW).coerceAtLeast(pad) else pad
                    translate(left = lowerLeft, top = lowerTop) {
                        drawPath(lowerElbow, color = elbowColors.lowerElbow)
                    }
                }
                val surfaceWidth = (w - pad * 2f - spineW - 3f).coerceAtLeast(0f)
                val surfaceLeft = if (isRtl) pad else pad + spineW + 3f
                drawRect(
                    color = surface,
                    topLeft = Offset(surfaceLeft, pad + barH + 3f),
                    size = Size(
                        surfaceWidth,
                        (h - pad * 2f - barH - 3f).coerceAtLeast(0f),
                    ),
                )
            }

            NavChrome.TOP_PIVOT -> {
                drawRect(color = accent, topLeft = Offset(2f, 3f), size = Size(w * 0.45f, 4f))
                drawRect(color = muted, topLeft = Offset(w * 0.52f, 3f), size = Size(w * 0.35f, 4f))
                drawRect(color = accent, topLeft = Offset(2f, 9f), size = Size(w * 0.35f, 2f))
                drawRect(color = surface, topLeft = Offset(2f, 13f), size = Size(w - 4f, h - 15f))
            }

            NavChrome.LEFT_RAIL -> {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeLeftRailWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = leftRailWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.railSize.width > 0f && layout.railSize.height > 0f) {
                    drawRect(
                        color = colors.rail,
                        topLeft = layout.railTopLeft,
                        size = layout.railSize,
                    )
                }
                if (layout.contentSize.width > 0f && layout.contentSize.height > 0f) {
                    drawLine(
                        color = colors.divider,
                        start = Offset(layout.dividerX, layout.dividerTopY),
                        end = Offset(layout.dividerX, layout.dividerBottomY),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    drawRect(
                        color = surface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                    )
                }
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                drawLine(color = accent, start = Offset(3f, 7f), end = Offset(w - 3f, 7f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(3f, 10f), size = Size(w - 6f, h - 18f))
                drawLine(color = accent, start = Offset(3f, h - 6f), end = Offset(w - 3f, h - 6f), strokeWidth = 2f)
            }

            NavChrome.PIP_BOY -> {
                // Top segmented telemetry strip + CRT phosphor viewport + bottom notched tab bar opening upward
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computePipBoyWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = pipBoyWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                for (segment in layout.telemetrySegments) {
                    if (segment.size.width > 0f && segment.size.height > 0f) {
                        drawRect(
                            color = if (segment.isActive) colors.accent else colors.muted,
                            topLeft = segment.topLeft,
                            size = segment.size,
                        )
                    }
                }
                if (layout.screenSize.width > 0f && layout.screenSize.height > 0f) {
                    drawRect(
                        color = surface,
                        topLeft = layout.screenTopLeft,
                        size = layout.screenSize,
                    )
                    if (
                        shouldDrawPipBoyWireframeScanlines(
                            crtEnabled = crtEnabled,
                            highContrast = highContrast,
                        ) &&
                        layout.scanlineStrokeWidth > 0f &&
                        layout.scanlineEndX > layout.scanlineStartX
                    ) {
                        for (scanlineY in layout.scanlineYs) {
                            drawLine(
                                color = colors.scanline,
                                start = Offset(layout.scanlineStartX, scanlineY),
                                end = Offset(layout.scanlineEndX, scanlineY),
                                strokeWidth = layout.scanlineStrokeWidth,
                            )
                        }
                    }
                }
                val activeTabLeft = layout.activeTabTopLeft.x
                val activeTabRight = activeTabLeft + layout.activeTabSize.width
                val activeTabBottom = layout.activeTabTopLeft.y + layout.activeTabSize.height
                if (layout.activeTabSize.width > 0f && layout.activeTabSize.height > 0f) {
                    drawRect(
                        color = colors.accent.copy(alpha = 0.2f),
                        topLeft = layout.activeTabTopLeft,
                        size = layout.activeTabSize,
                    )
                }
                if (layout.strokeWidth > 0f) {
                    if (activeTabLeft > layout.tabBarLeft) {
                        drawLine(
                            color = colors.muted,
                            start = Offset(layout.tabBarLeft, layout.tabBarRuleY),
                            end = Offset(activeTabLeft, layout.tabBarRuleY),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                    if (layout.tabBarRight > activeTabRight) {
                        drawLine(
                            color = colors.muted,
                            start = Offset(activeTabRight, layout.tabBarRuleY),
                            end = Offset(layout.tabBarRight, layout.tabBarRuleY),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                    if (layout.activeTabSize.width > 0f && layout.activeTabSize.height > 0f) {
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabLeft, layout.tabBarRuleY),
                            end = Offset(activeTabLeft, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabLeft, activeTabBottom),
                            end = Offset(activeTabRight, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabRight, layout.tabBarRuleY),
                            end = Offset(activeTabRight, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                }
            }

            NavChrome.STARGATE_COMMAND -> {
                // 7-chevron angled trapezoid strip at top (RTL-aware) + chamfered angular viewport + chamfered tactical bottom dock
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val trapezoids = computeStargateWireframeChevronTrapezoids(
                    widthPx = w,
                    heightPx = h,
                    isRtl = isRtl,
                )
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = accent,
                    surfaceBackground = frameBg,
                    highContrast = highContrast,
                )
                val activeIndex = 2
                for (trapezoid in trapezoids) {
                    val color = when {
                        trapezoid.logicalIndex == activeIndex -> tactical.chevronActive
                        trapezoid.logicalIndex < activeIndex -> tactical.chevronIdle
                        else -> tactical.chevronUnengaged
                    }
                    val left = trapezoid.left
                    val right = trapezoid.right
                    val top = trapezoid.top
                    val bottom = top + trapezoid.height
                    val tip = trapezoid.tipInset
                    reusablePath.rewind()
                    reusablePath.moveTo(left + tip, top)
                    reusablePath.lineTo(right - tip, top)
                    reusablePath.lineTo(right, bottom)
                    reusablePath.lineTo(left, bottom)
                    reusablePath.close()
                    drawPath(path = reusablePath, color = color)
                }
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = 7f,
                    width = w - 4f,
                    height = h - 14f,
                    cut = 3f,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = h - 5f,
                    width = w - 4f,
                    height = 3f,
                    cut = 1.5f,
                    fillColor = accent,
                    strokeColor = accent,
                    strokeWidth = 0.8f,
                )
            }

            NavChrome.LIQUID_GLASS -> {
                // Floating translucent capsule canopy + floating capsule dock island
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(5f, 2f), size = Size(w - 10f, 5f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 17f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 7f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(8f, 8f))
            }

            NavChrome.M3_EXPRESSIVE -> {
                val (layout, colors) = m3ExpressiveWireframeSpec(w, h, density, layoutDirection == LayoutDirection.Rtl, cs, selected, frameBg, highContrast)
                if (layout.viewportSize.width > 0f && layout.viewportSize.height > 0f) drawRoundRect(color = colors.viewport, topLeft = layout.viewportTopLeft, size = layout.viewportSize, cornerRadius = layout.viewportCornerRadius)
                if (layout.bottomBarSize.width > 0f && layout.bottomBarSize.height > 0f) drawRect(color = colors.bottomBar, topLeft = layout.bottomBarTopLeft, size = layout.bottomBarSize)
                if (layout.activePillSize.width > 0f && layout.activePillSize.height > 0f) drawRoundRect(color = colors.activePill, topLeft = layout.activePillTopLeft, size = layout.activePillSize, cornerRadius = layout.activePillCornerRadius)
            }

            NavChrome.WINAMP_CLASSIC -> {
                // Beveled dark player deck + glowing green LCD EQ spectrum + bottom transport keys
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 4f))
                drawRect(color = cs.scrim, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f))
                val barW = (w - 14f) / 6f
                val heights = floatArrayOf(0.55f, 0.85f, 0.65f, 0.95f, 0.50f, 0.72f)
                for (i in 0..5) {
                    val bh = (h - 19f) * heights[i]
                    drawRect(color = accent, topLeft = Offset(5f + i * (barW + 1f), h - 9f - bh), size = Size(barW, bh))
                }
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 4f))
            }

            NavChrome.WIN95_CLASSIC -> {
                // Classic blue titlebar + beveled 3D window + bottom Start taskbar
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 8f), size = Size(w - 4f, h - 15f))
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f))
                drawRect(color = accent, topLeft = Offset(3f, h - 5f), size = Size(w * 0.26f, 3f))
            }

            NavChrome.FRUTIGER_AERO -> {
                // Wet-glass Aurora reflection band + glossy orb bottom taskbar
                drawRoundRect(color = accent.copy(alpha = 0.55f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 16f), cornerRadius = CornerRadius(5f, 5f))
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = accent, radius = 3.2f, center = Offset(8f, h - 3.5f))
            }

            NavChrome.PSP_XMB -> {
                // Flowing sine ribbon backdrop + top 5-dot pivot axis + bottom thumb crossbar dock
                val layout = computePspXmbWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    highContrast = highContrast,
                )
                val colors = pspXmbWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (w > 0f && h > 0f && layout.waveStrokeWidth > 0f && layout.waveEnd.x > layout.waveStart.x) {
                    reusablePath.rewind()
                    reusablePath.moveTo(layout.waveStart.x, layout.waveStart.y)
                    reusablePath.cubicTo(
                        layout.waveControl1.x,
                        layout.waveControl1.y,
                        layout.waveControl2.x,
                        layout.waveControl2.y,
                        layout.waveEnd.x,
                        layout.waveEnd.y,
                    )
                    drawPath(
                        path = reusablePath,
                        color = colors.wave,
                        style = Stroke(width = layout.waveStrokeWidth),
                    )
                }
                for (dot in layout.pivotDots) {
                    if (dot.radius > 0f && w > 0f && h > 0f) {
                        drawCircle(
                            color = if (dot.isActive) colors.activeDot else colors.inactiveDot,
                            radius = dot.radius,
                            center = dot.center,
                        )
                    }
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = colors.dock,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                }
                if (layout.activePillSize.width > 0f && layout.activePillSize.height > 0f) {
                    drawRoundRect(
                        color = colors.activePill,
                        topLeft = layout.activePillTopLeft,
                        size = layout.activePillSize,
                        cornerRadius = layout.activePillCornerRadius,
                    )
                }
            }

            NavChrome.MAC_AQUA -> {
                // Brushed pinstripe header with 3 traffic lights + floating bottom Aqua dock
                drawRoundRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = aquaTrafficLights[0], radius = 1.6f, center = Offset(6f, 5f))
                drawCircle(color = aquaTrafficLights[1], radius = 1.6f, center = Offset(10.5f, 5f))
                drawCircle(color = aquaTrafficLights[2], radius = 1.6f, center = Offset(15f, 5f))
                val viewportTop = 10f
                val viewportHeight = h - 17f
                drawRoundRect(color = surface, topLeft = Offset(3f, viewportTop), size = Size(w - 6f, viewportHeight), cornerRadius = CornerRadius(4f, 4f))
                val pinstripeColor = muted.copy(alpha = 0.28f)
                for (fraction in floatArrayOf(0.28f, 0.52f, 0.76f)) {
                    val y = viewportTop + viewportHeight * fraction
                    drawLine(
                        color = pinstripeColor,
                        start = Offset(4f, y),
                        end = Offset(w - 4f, y),
                        strokeWidth = 0.8f,
                    )
                }
                drawRoundRect(color = accent.copy(alpha = 0.7f), topLeft = Offset(7f, h - 6f), size = Size(w - 14f, 4.5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.SWISS_GRID -> {
                // Strict start rail + contrast-checked hairline divider + sharp 2-column grid
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeSwissGridWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val dividerColor = swissGridWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.railSize.width > 0f && layout.railSize.height > 0f) {
                    drawRect(
                        color = accent,
                        topLeft = layout.railTopLeft,
                        size = layout.railSize,
                    )
                }
                if (layout.bottomCellSize.width > 0f) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(layout.dividerX, layout.railTopLeft.y),
                        end = Offset(layout.dividerX, layout.railTopLeft.y + layout.railSize.height),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    if (layout.topStartCellSize.width > 0f && layout.topStartCellSize.height > 0f) {
                        drawRect(
                            color = surface,
                            topLeft = layout.topStartCellTopLeft,
                            size = layout.topStartCellSize,
                        )
                    }
                    if (layout.topEndCellSize.width > 0f && layout.topEndCellSize.height > 0f) {
                        drawRect(
                            color = surface,
                            topLeft = layout.topEndCellTopLeft,
                            size = layout.topEndCellSize,
                        )
                    }
                    if (layout.bottomCellSize.height > 0f) {
                        drawRect(
                            color = muted.copy(alpha = 0.65f),
                            topLeft = layout.bottomCellTopLeft,
                            size = layout.bottomCellSize,
                        )
                    }
                }
            }

            NavChrome.BRUTALIST -> {
                // Raw 1px sharp boxes: exposed top header + 3-column hard-bordered grid
                drawRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f))
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), style = Stroke(width = 1f))
                val colW = (w - 8f) / 3f
                val rowY = 10f
                val rowH = h - 12f
                for (i in 0..2) {
                    val x = 2f + i * (colW + 2f)
                    drawRect(color = surface, topLeft = Offset(x, rowY), size = Size(colW, rowH))
                    drawRect(color = accent, topLeft = Offset(x, rowY), size = Size(colW, rowH), style = Stroke(width = 1f))
                }
            }

            NavChrome.SKEUOMORPH -> {
                // Tactile beveled rounded top header + content surface + rounded filled segmented bottom dock
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeSkeuomorphWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = skeuomorphWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.headerSize.width > 0f && layout.headerSize.height > 0f) {
                    drawRoundRect(
                        color = colors.header,
                        topLeft = layout.headerTopLeft,
                        size = layout.headerSize,
                        cornerRadius = layout.headerCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.headerTopLeft,
                        barSize = layout.headerSize,
                        cornerRadius = layout.headerCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.contentSize.width > 0f && layout.contentSize.height > 0f) {
                    drawRoundRect(
                        color = colors.contentSurface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                        cornerRadius = layout.contentCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.contentTopLeft,
                        barSize = layout.contentSize,
                        cornerRadius = layout.contentCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = colors.dock,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.dockTopLeft,
                        barSize = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.segmentWidth > 0f && layout.segmentHeight > 0f) {
                    val segSize = Size(layout.segmentWidth, layout.segmentHeight)
                    for (i in 0..2) {
                        drawRoundRect(
                            color = if (i == layout.activeSegmentIndex) colors.activeSegment else colors.inactiveSegment,
                            topLeft = layout.segmentTopLeft(i),
                            size = segSize,
                            cornerRadius = layout.segmentCornerRadius,
                        )
                    }
                }
            }

            NavChrome.CYBERPUNK -> {
                // Chamfered telemetry left rail + wireframe top HUD bar + main viewport
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = 2f,
                    width = 8f,
                    height = h - 4f,
                    cut = 2.5f,
                    fillColor = accent.copy(alpha = 0.25f),
                    strokeColor = accent,
                    strokeWidth = 1.2f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 12f,
                    top = 2f,
                    width = w - 14f,
                    height = 5.5f,
                    cut = 2f,
                    fillColor = cs.secondary.copy(alpha = 0.22f),
                    strokeColor = cs.secondary,
                    strokeWidth = 1f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 12f,
                    top = 9.5f,
                    width = w - 14f,
                    height = h - 11.5f,
                    cut = 3.5f,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                )
            }
        }
    }
}

@Composable
fun PalettePolarityIcon(
    isLight: Boolean,
    tint: Color,
) {
    Icon(
        imageVector = if (isLight) LinkpointIcons.System.LightMode else LinkpointIcons.System.DarkMode,
        contentDescription = stringResource(
            if (isLight) {
                FeatureSettingsR.string.settings_appearance_palette_light_cd
            } else {
                FeatureSettingsR.string.settings_appearance_palette_dark_cd
            },
        ),
        modifier = Modifier.size(13.dp),
        tint = tint,
    )
}

@Composable
fun MaterialYouPaletteTile(
    selected: Boolean,
    swatches: List<Color>,
    onClick: () -> Unit,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val systemDarkTheme = isSystemInDarkTheme()
    val bgColor = if (selected) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolveMaterialYouPaletteTileBorder(
            look = tileLook,
            selected = selected,
            colorScheme = cs,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(
                Palettes.MATERIAL_YOU.localizedName(),
                activeLayout,
                preserveProperNoun = true,
            ),
            summary = stringResource(
                if (isDynamicColorSupported()) {
                    ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_note", "Dynamic wallpaper colors following system dark mode")
                } else {
                    FeatureSettingsR.string.settings_theme_palette_material_you_fallback_note
                },
            ),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointLook.current.densityTokens.microSpacing, vertical = 2.dp)
                .testTag("palette_${Palettes.MATERIAL_YOU_KEY}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (swatch in swatches) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(LocalLinkpointLook.current.badgeShape)
                                .background(swatch)
                                .themedBorder(
                                    color = contentCs.outlineVariant,
                                    width = 0.75.dp,
                                    shape = LocalLinkpointLook.current.badgeShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = !systemDarkTheme,
                    tint = if (selected) contentCs.primary else contentCs.onSurfaceVariant,
                )
            },
        )
    }
}

@Composable
fun PaletteRow(
    palette: PaletteDef,
    groupAccent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val bgColor = if (selected) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolvePaletteRowBorder(
            activeLayout = activeLayout,
            look = tileLook,
            selected = selected,
            groupAccent = groupAccent,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(
                palette.localizedName(),
                activeLayout,
                preserveProperNoun = true,
            ),
            summary = palette.localizedNote(),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointLook.current.densityTokens.microSpacing, vertical = 2.dp)
                .testTag("palette_${palette.key}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(LocalLinkpointLook.current.badgeShape)
                                .background(Color(palette.c.getValue(k)))
                                .themedBorder(
                                    color = contentCs.outlineVariant,
                                    width = 0.75.dp,
                                    shape = LocalLinkpointLook.current.badgeShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = palette.light,
                    tint = if (selected) groupAccent else contentCs.onSurfaceVariant,
                )
            },
        )
    }
}
