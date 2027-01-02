package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth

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
    -> (2f * density.coerceAtLeast(0f)).let { CornerRadius(it, it) }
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
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) {
    if (width <= 0f || height <= 0f) {
        reset()
        return
    }
    buildChamferedRectPath(
        path = this,
        left = left,
        top = top,
        width = width,
        height = height,
        cutPx = cut,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    )
}

fun wireframeChamferMode(chrome: NavChrome): ChamferMode = when (chrome) {
    NavChrome.CYBERPUNK -> ChamferMode.ASYMMETRIC_TWO_CORNER

    NavChrome.STARGATE_COMMAND -> ChamferMode.SYMMETRIC_FOUR_CORNER

    NavChrome.BOTTOM_DOCK,
    NavChrome.ORBITAL_HUD,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.SKEUOMORPH,
    NavChrome.MAC_AQUA,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    NavChrome.COMPACT_DOCK,
    NavChrome.TOP_PIVOT,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.LEFT_RAIL,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.PIP_BOY,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    -> ChamferMode.NONE
}

data class CyberpunkWireframeRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val cut: Float,
)

data class CyberpunkWireframeGeometry(
    val outer: CyberpunkWireframeRect,
    val rail: CyberpunkWireframeRect,
    val header: CyberpunkWireframeRect,
    val viewport: CyberpunkWireframeRect,
    val chamferMode: ChamferMode,
    val layoutDirection: LayoutDirection,
)

/**
 * Computes LTR/RTL-mirrored outer frame, telemetry rail, top HUD bar, and viewport rectangles for
 * [NavChrome.CYBERPUNK] with [ChamferMode.ASYMMETRIC_TWO_CORNER].
 */
fun computeCyberpunkWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): CyberpunkWireframeGeometry {
    val safeW = widthPx.coerceAtLeast(0f)
    val safeH = heightPx.coerceAtLeast(0f)
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val railWidth = 8f
    val railLeft = if (isRtl) (safeW - 2f - railWidth).coerceAtLeast(0f) else 2f
    val contentLeft = if (isRtl) 2f else 12f
    val contentWidth = (safeW - 14f).coerceAtLeast(0f)
    return CyberpunkWireframeGeometry(
        outer = CyberpunkWireframeRect(
            left = 0f,
            top = 0f,
            width = safeW,
            height = safeH,
            cut = 3.5f,
        ),
        rail = CyberpunkWireframeRect(
            left = railLeft,
            top = 2f,
            width = railWidth,
            height = (safeH - 4f).coerceAtLeast(0f),
            cut = 2.5f,
        ),
        header = CyberpunkWireframeRect(
            left = contentLeft,
            top = 2f,
            width = contentWidth,
            height = 5.5f,
            cut = 2f,
        ),
        viewport = CyberpunkWireframeRect(
            left = contentLeft,
            top = 9.5f,
            width = contentWidth,
            height = (safeH - 11.5f).coerceAtLeast(0f),
            cut = 3.5f,
        ),
        chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
        layoutDirection = layoutDirection,
    )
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
