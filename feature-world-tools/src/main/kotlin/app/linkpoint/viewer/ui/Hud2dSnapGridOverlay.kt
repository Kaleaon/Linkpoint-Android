package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dGridDensity
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

data class Hud2dSnapGridStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outerCornerDp: Dp,
    val activeCellCornerDp: Dp,
    val chamferMode: ChamferMode = ChamferMode.NONE,
)

fun resolveHud2dSnapDeflectionRawCellStrokeWidth(highContrast: Boolean): Dp = resolveHighContrastHairlineWidth(highContrast = highContrast, baseWidth = 1.25.dp)

fun resolveHud2dSnapDeflectionConnectorStrokeWidth(highContrast: Boolean): Dp = resolveHighContrastHairlineWidth(highContrast = highContrast, baseWidth = 1.5.dp)

fun resolveHud2dSnapGridStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): Hud2dSnapGridStyle = when (val cornerStyle = resolveHudOverlayCornerStyle(layout, look)) {
    HudOverlayCornerStyle.CHAMFER -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = layout.cornerMedium.coerceAtLeast(8.dp),
        activeCellCornerDp = layout.cornerSmall.coerceAtLeast(4.dp),
        chamferMode = resolveHudOverlayChamferMode(layout, look),
    )

    HudOverlayCornerStyle.SHARP -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = 0.dp,
        activeCellCornerDp = 0.dp,
    )

    HudOverlayCornerStyle.ROUNDED -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
        activeCellCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 6.dp),
    )
}

/**
 * Live drag preview state surfaced to [Hud2dSnapGridOverlay] so the active snap cell and crosshair
 * highlight dynamically while the user drags a 2D HUD cluster.
 */
data class Hud2dActiveDragGuide(
    val clusterId: Hud2dClusterId,
    val snappedPosition: Hud2dClusterPosition,
    val clusterWidthDp: Float = 0f,
    val clusterHeightDp: Float = 0f,
    val previewBounds: HudRect? = null,
    val wasDeflected: Boolean = false,
    val rawBounds: HudRect? = null,
)

/**
 * Resolved snap guide footprint and crosshair anchor in dp coordinates for [Hud2dSnapGridOverlay].
 */
data class Hud2dSnapGuideGeometry(
    val highlightBoundsDp: HudRect,
    val crosshairXDp: Float,
    val crosshairYDp: Float,
    val wasDeflected: Boolean = false,
    val rawBoundsDp: HudRect? = null,
)

/**
 * Computes the active highlight rectangle and crosshair coordinates for [Hud2dSnapGridOverlay]
 * from [Hud2dActiveDragGuide.previewBounds] (or [WorldHudSlotLayout.resolveClusterBounds] when
 * cluster dimensions are supplied), falling back to cell-grid projection only when neither
 * preview bounds nor cluster dimensions are provided.
 */
fun resolveHud2dSnapGuideGeometry(
    activeDragGuide: Hud2dActiveDragGuide,
    safeAreaDp: HudRect,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
): Hud2dSnapGuideGeometry {
    val rawBounds = activeDragGuide.previewBounds
        ?: if (
            activeDragGuide.clusterWidthDp.isFinite() &&
            activeDragGuide.clusterHeightDp.isFinite() &&
            activeDragGuide.clusterWidthDp > 0f &&
            activeDragGuide.clusterHeightDp > 0f
        ) {
            WorldHudSlotLayout.resolveClusterBounds(
                position = activeDragGuide.snappedPosition,
                clusterWidthDp = activeDragGuide.clusterWidthDp,
                clusterHeightDp = activeDragGuide.clusterHeightDp,
                safeArea = safeAreaDp,
            )
        } else {
            null
        }

    val clampedRawPointerBounds = activeDragGuide.rawBounds
        ?.takeIf { it.width > 0f && it.height > 0f }
        ?.let { raw ->
            val clampedLeft = raw.left.coerceIn(safeAreaDp.left, safeAreaDp.right)
            val clampedTop = raw.top.coerceIn(safeAreaDp.top, safeAreaDp.bottom)
            HudRect(
                left = clampedLeft,
                top = clampedTop,
                right = raw.right.coerceIn(clampedLeft, safeAreaDp.right),
                bottom = raw.bottom.coerceIn(clampedTop, safeAreaDp.bottom),
            )
        }

    if (rawBounds != null && rawBounds.width > 0f && rawBounds.height > 0f) {
        val clampedLeft = rawBounds.left.coerceIn(safeAreaDp.left, safeAreaDp.right)
        val clampedTop = rawBounds.top.coerceIn(safeAreaDp.top, safeAreaDp.bottom)
        val clampedRight = rawBounds.right.coerceIn(clampedLeft, safeAreaDp.right)
        val clampedBottom = rawBounds.bottom.coerceIn(clampedTop, safeAreaDp.bottom)
        val targetBounds = HudRect(
            left = clampedLeft,
            top = clampedTop,
            right = clampedRight,
            bottom = clampedBottom,
        )
        return Hud2dSnapGuideGeometry(
            highlightBoundsDp = targetBounds,
            crosshairXDp = targetBounds.left,
            crosshairYDp = targetBounds.top,
            wasDeflected = activeDragGuide.wasDeflected,
            rawBoundsDp = clampedRawPointerBounds,
        )
    }

    val safeCols = gridColumns.coerceAtLeast(1)
    val safeRows = gridRows.coerceAtLeast(1)
    val snap = activeDragGuide.snappedPosition.clamped()
    val snapX = safeAreaDp.left + safeAreaDp.width * snap.x
    val snapY = safeAreaDp.top + safeAreaDp.height * snap.y
    val cellW = safeAreaDp.width / safeCols.toFloat()
    val cellH = safeAreaDp.height / safeRows.toFloat()
    val highlightLeft = (snapX - cellW * 0.5f).coerceIn(
        safeAreaDp.left,
        (safeAreaDp.right - cellW).coerceAtLeast(safeAreaDp.left),
    )
    val highlightTop = (snapY - cellH * 0.5f).coerceIn(
        safeAreaDp.top,
        (safeAreaDp.bottom - cellH).coerceAtLeast(safeAreaDp.top),
    )
    return Hud2dSnapGuideGeometry(
        highlightBoundsDp = HudRect(
            left = highlightLeft,
            top = highlightTop,
            right = (highlightLeft + cellW).coerceAtMost(safeAreaDp.right),
            bottom = (highlightTop + cellH).coerceAtMost(safeAreaDp.bottom),
        ),
        crosshairXDp = snapX,
        crosshairYDp = snapY,
        wasDeflected = activeDragGuide.wasDeflected,
        rawBoundsDp = clampedRawPointerBounds,
    )
}

/** Returns the localized human-readable label resource for each 2D HUD cluster. */
fun hud2dClusterLabelRes(clusterId: Hud2dClusterId): Int = when (clusterId) {
    Hud2dClusterId.TOP_ESSENTIALS -> FeatureWorldToolsR.string.hud_layout_cluster_top_essentials
    Hud2dClusterId.MOVEMENT_PAD -> FeatureWorldToolsR.string.hud_layout_cluster_movement_pad
    Hud2dClusterId.ACTION_CLUSTER -> FeatureWorldToolsR.string.hud_layout_cluster_action_cluster
    Hud2dClusterId.CHAT_BAR -> FeatureWorldToolsR.string.hud_layout_cluster_chat_bar
    Hud2dClusterId.MINIMAP -> FeatureWorldToolsR.string.hud_layout_cluster_minimap
    Hud2dClusterId.PERF_LAG -> ViewerResourceBridge.stringResByName("hud_layout_cluster_perf_lag", "Performance & Lag")
    Hud2dClusterId.DESKTOP_CAMERA_HUD -> FeatureWorldToolsR.string.hud_layout_cluster_desktop_camera_hud
    Hud2dClusterId.MACRO_STRIP -> FeatureWorldToolsR.string.hud_layout_cluster_macro_strip
    Hud2dClusterId.VOICE_CAPTIONS -> FeatureWorldToolsR.string.hud_layout_cluster_voice_captions
    Hud2dClusterId.HOP_ITINERARY -> FeatureWorldToolsR.string.hud_layout_cluster_hop_itinerary
}

const val HUD_2D_SNAP_GRID_HALO_ALPHA: Float = 0.94f
const val HUD_2D_SNAP_DEFLECTION_RAW_GHOST_ALPHA: Float = 0.45f

/**
 * Resolved viewport-space keep-out band rectangles (in dp) for active Left and Right side
 * toolbar reserves rendered behind the 6x6 snap grid in [Hud2dSnapGridOverlay].
 */
data class Hud2dKeepOutBands(
    val leftBandDp: HudRect? = null,
    val rightBandDp: HudRect? = null,
)

/**
 * Pure, JVM-testable resolver for Left and Right side toolbar keep-out bands in
 * [Hud2dSnapGridOverlay]. Each band sits strictly outside [safeAreaDp] along the active rail edge
 * and collapses to `null` when no rail clearance or keep-out bounds are active.
 */
fun resolveHud2dKeepOutBands(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    safeAreaDp: HudRect,
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
    leftToolbarKeepOutBoundsDp: HudRect? = null,
    rightToolbarKeepOutBoundsDp: HudRect? = null,
    isRtl: Boolean = false,
): Hud2dKeepOutBands {
    val safeW = viewportWidthDp.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val safeH = viewportHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val bandTop = safeAreaDp.top.coerceIn(0f, safeH)
    val bandBottom = safeAreaDp.bottom.coerceIn(bandTop, safeH)
    if (bandBottom <= bandTop) {
        return Hud2dKeepOutBands()
    }

    val sanitizedStart = sideToolbarStartClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val sanitizedEnd = sideToolbarEndClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val physicalLeftClearance = if (isRtl) sanitizedEnd else sanitizedStart
    val physicalRightClearance = if (isRtl) sanitizedStart else sanitizedEnd
    val physicalLeftBounds = if (isRtl) rightToolbarKeepOutBoundsDp else leftToolbarKeepOutBoundsDp
    val physicalRightBounds = if (isRtl) leftToolbarKeepOutBoundsDp else rightToolbarKeepOutBoundsDp

    val leftBand = if (physicalLeftClearance > 0f || physicalLeftBounds != null) {
        val rawRight = if (physicalLeftClearance > 0f) {
            physicalLeftClearance
        } else {
            physicalLeftBounds?.right ?: 0f
        }
        val bandRight = rawRight.coerceIn(0f, safeAreaDp.left.coerceIn(0f, safeW))
        if (bandRight > 0f) {
            HudRect(left = 0f, top = bandTop, right = bandRight, bottom = bandBottom)
        } else {
            null
        }
    } else {
        null
    }

    val rightBand = if (physicalRightClearance > 0f || physicalRightBounds != null) {
        val rawWidth = if (physicalRightClearance > 0f) {
            physicalRightClearance
        } else {
            physicalRightBounds?.let { (safeW - it.left).coerceAtLeast(0f) } ?: 0f
        }
        val bandLeft = (safeW - rawWidth).coerceIn(safeAreaDp.right.coerceIn(0f, safeW), safeW)
        if (bandLeft < safeW) {
            HudRect(left = bandLeft, top = bandTop, right = safeW, bottom = bandBottom)
        } else {
            null
        }
    } else {
        null
    }

    return Hud2dKeepOutBands(
        leftBandDp = leftBand,
        rightBandDp = rightBand,
    )
}

/** Resolved dual-layer foreground and halo colors for [Hud2dSnapGridOverlay]. */
data class Hud2dSnapGridContrastColors(
    val outerGuide: Color,
    val outerGuideHalo: Color,
    val gridLine: Color,
    val gridLineHalo: Color,
    val cornerTick: Color,
    val cornerTickHalo: Color,
    val activeSnap: Color,
    val activeSnapHalo: Color,
    val activeCellFill: Color,
    val deflectedSnap: Color = activeSnap,
    val deflectedSnapHalo: Color = activeSnapHalo,
    val deflectedRawGhost: Color = deflectedSnap,
    val deflectedRawGhostHalo: Color = deflectedSnapHalo,
    val deflectedCellFill: Color = activeCellFill,
    val keepOutBandFill: Color = outerGuideHalo.copy(alpha = 0.22f),
    val keepOutBandBorder: Color = outerGuide,
    val keepOutBandBorderHalo: Color = outerGuideHalo,
)

/**
 * Resolves contrasting dual-layer foreground and halo colors for [Hud2dSnapGridOverlay] so the
 * outer frame, interior grid lines, corner ticks, and active snap crosshair maintain >= 3.0:1
 * non-text contrast over both bright and dark 3D scenes across all 64 palettes.
 */
fun resolveHud2dSnapGridContrastColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    highContrast: Boolean = false,
): Hud2dSnapGridContrastColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    fun resolveHalo(foreground: Color): Color = ColorContrast.bestOnColor(
        container = foreground,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    ).copy(alpha = HUD_2D_SNAP_GRID_HALO_ALPHA)

    val primaryHalo = resolveHalo(colorScheme.primary)
    val primaryForeground = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.primary,
        halo = primaryHalo,
        minRatio = chromeFloor,
    )
    val activeSnapHalo = resolveHalo(colorScheme.tertiary)
    val activeSnapForeground = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.tertiary,
        halo = activeSnapHalo,
        minRatio = chromeFloor,
    )
    val deflectedHalo = resolveHalo(colorScheme.secondary)
    val deflectedForeground = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.secondary,
        halo = deflectedHalo,
        minRatio = chromeFloor,
    )
    val deflectedRawGhostPair = resolveViewportDualToneStrokeColors(
        strokeColor = deflectedForeground,
        preferredHalo = extra.reticleHalo,
        alternateHalo = colorScheme.surface,
        highContrast = highContrast,
        preferredHaloAlpha = HUD_2D_SNAP_GRID_HALO_ALPHA,
        preferredStrokeAlpha = HUD_2D_SNAP_DEFLECTION_RAW_GHOST_ALPHA,
    )
    val keepOutHalo = resolveHalo(colorScheme.outline)
    val keepOutBorder = ColorContrast.ensureMinContrastOnTranslucentHalo(
        fg = colorScheme.outline,
        halo = keepOutHalo,
        minRatio = chromeFloor,
    )
    val keepOutFill = colorScheme.surfaceContainerHighest.copy(
        alpha = if (highContrast) 0.36f else 0.22f,
    )

    return Hud2dSnapGridContrastColors(
        outerGuide = primaryForeground,
        outerGuideHalo = primaryHalo,
        gridLine = primaryForeground,
        gridLineHalo = primaryHalo,
        cornerTick = primaryForeground,
        cornerTickHalo = primaryHalo,
        activeSnap = activeSnapForeground,
        activeSnapHalo = activeSnapHalo,
        activeCellFill = colorScheme.tertiary.copy(alpha = 0.16f),
        deflectedSnap = deflectedForeground,
        deflectedSnapHalo = deflectedHalo,
        deflectedRawGhost = deflectedRawGhostPair.stroke,
        deflectedRawGhostHalo = deflectedRawGhostPair.halo,
        deflectedCellFill = colorScheme.secondary.copy(alpha = 0.22f),
        keepOutBandFill = keepOutFill,
        keepOutBandBorder = keepOutBorder,
        keepOutBandBorderHalo = keepOutHalo,
    )
}

fun Modifier.consumeAllPointerEvents(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { change ->
                if (!change.isConsumed) {
                    change.consume()
                }
            }
        }
    }
}

/**
 * Safe-area dashed snap grid drawn over the live 3D viewport while 2D HUD layout edit mode is
 * active. Consumes unconsumed background pointer events so missed drags do not pass through to
 * the 3D viewport, while edit banners and clusters rendered above remain interactive.
 */
@Composable
fun Hud2dSnapGridOverlay(
    layoutSettings: HudOverlayLayoutSettings,
    activeDragGuide: Hud2dActiveDragGuide?,
    modifier: Modifier = Modifier,
    gridColumns: Int = layoutSettings.gridColumns,
    gridRows: Int = layoutSettings.gridRows,
    showInteriorGridLines: Boolean = layoutSettings.snapToGrid,
    trailingDrawerClearanceDp: Dp = 0.dp,
    imeBottomInsetDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    leftToolbarKeepOutBoundsDp: HudRect? = null,
    rightToolbarKeepOutBoundsDp: HudRect? = null,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val gridStyle = remember(layout, look) { resolveHud2dSnapGridStyle(layout, look) }
    val colors = remember(cs, extra, look.highContrast) {
        resolveHud2dSnapGridContrastColors(cs, extra, highContrast = look.highContrast)
    }
    val tacticalStrokes = remember(look.highContrast) { resolveTacticalStrokeTokens(look.highContrast) }
    val framePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .consumeAllPointerEvents()
            .testTag("world_hud_2d_snap_grid_guide"),
    ) {
        val density = this
        val viewportWidthDp = size.width / density.density
        val viewportHeightDp = size.height / density.density
        val safeAreaDp = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
            sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
            sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
            isRtl = isRtl,
        )
        val left = (safeAreaDp.left * density.density).coerceIn(0f, size.width)
        val top = (safeAreaDp.top * density.density).coerceIn(0f, size.height)
        val right = (safeAreaDp.right * density.density).coerceIn(left, size.width)
        val bottom = (safeAreaDp.bottom * density.density).coerceIn(top, size.height)
        val rectW = (right - left).coerceAtLeast(32.dp.toPx())
        val rectH = (bottom - top).coerceAtLeast(32.dp.toPx())
        val cornerRad = gridStyle.outerCornerDp.toPx()
        val strokePx = tacticalStrokes.snapGridFrame.toPx()
        val haloPadPx = 2.dp.toPx()

        // Shaded keep-out bands for active Left and Right side toolbar reserves
        val keepOutBands = resolveHud2dKeepOutBands(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            safeAreaDp = safeAreaDp,
            sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
            sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
            leftToolbarKeepOutBoundsDp = leftToolbarKeepOutBoundsDp,
            rightToolbarKeepOutBoundsDp = rightToolbarKeepOutBoundsDp,
            isRtl = isRtl,
        )
        val keepOutStrokePx = resolveHighContrastHairlineWidth(look.highContrast, baseWidth = 1.dp).toPx()
        val keepOutDash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
        drawSideToolbarKeepOutBand(
            bandDp = keepOutBands.leftBandDp,
            railBoundsDp = if (isRtl) rightToolbarKeepOutBoundsDp else leftToolbarKeepOutBoundsDp,
            isLeft = true,
            densityScale = density.density,
            colors = colors,
            gridStyle = gridStyle,
            framePath = framePath,
            strokePx = keepOutStrokePx,
            haloPadPx = haloPadPx,
            dashEffect = keepOutDash,
        )
        drawSideToolbarKeepOutBand(
            bandDp = keepOutBands.rightBandDp,
            railBoundsDp = if (isRtl) leftToolbarKeepOutBoundsDp else rightToolbarKeepOutBoundsDp,
            isLeft = false,
            densityScale = density.density,
            colors = colors,
            gridStyle = gridStyle,
            framePath = framePath,
            strokePx = keepOutStrokePx,
            haloPadPx = haloPadPx,
            dashEffect = keepOutDash,
        )
        val outerDash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
        val outerDashedHaloStroke = Stroke(
            width = strokePx + haloPadPx,
            pathEffect = outerDash,
        )
        val outerDashedStroke = Stroke(
            width = strokePx,
            pathEffect = outerDash,
        )

        // Outer safe-area dashed frame (halo backing + foreground)
        drawHudOverlayFrame(
            cornerStyle = gridStyle.cornerStyle,
            path = framePath,
            color = colors.outerGuideHalo,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerSizePx = cornerRad,
            stroke = outerDashedHaloStroke,
            chamferMode = gridStyle.chamferMode,
        )
        drawHudOverlayFrame(
            cornerStyle = gridStyle.cornerStyle,
            path = framePath,
            color = colors.outerGuide,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerSizePx = cornerRad,
            stroke = outerDashedStroke,
            chamferMode = gridStyle.chamferMode,
        )

        // Interior dashed grid lines (halo pass then foreground pass for clean intersections).
        // Omitted when freeform placement (snapToGrid = false) is active while keeping the outer safe-area frame.
        val safeCols = gridColumns.coerceAtLeast(1)
        val safeRows = gridRows.coerceAtLeast(1)
        if (showInteriorGridLines) {
            val gridDash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f), 0f)
            val gridStrokePx = tacticalStrokes.snapGridInterior.toPx()
            val gridHaloStrokePx = gridStrokePx + haloPadPx
            drawSnapGridInteriorLines(
                color = colors.gridLineHalo,
                strokeWidth = gridHaloStrokePx,
                pathEffect = gridDash,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                rectW = rectW,
                rectH = rectH,
                cols = safeCols,
                rows = safeRows,
            )
            drawSnapGridInteriorLines(
                color = colors.gridLine,
                strokeWidth = gridStrokePx,
                pathEffect = gridDash,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                rectW = rectW,
                rectH = rectH,
                cols = safeCols,
                rows = safeRows,
            )
        }

        // Corner ticks (halo pass then foreground pass)
        val tickLen = 14.dp.toPx()
        val tickStroke = 2.dp.toPx()
        val tickHaloStroke = tickStroke + haloPadPx
        if (gridStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER) {
            val cutPx = cornerRad.coerceIn(0f, minOf(rectW, rectH) * 0.25f)
            val maxTickReach = minOf(rectW, rectH) * 0.45f
            val armEnd = maxOf(minOf(tickLen, maxTickReach), cutPx + 6.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
            drawChamferedCornerTicks(
                color = colors.cornerTickHalo,
                strokeWidth = tickHaloStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cutPx = cutPx,
                armEnd = armEnd,
                chamferMode = gridStyle.chamferMode,
                layoutDirection = layoutDirection,
            )
            drawChamferedCornerTicks(
                color = colors.cornerTick,
                strokeWidth = tickStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cutPx = cutPx,
                armEnd = armEnd,
                chamferMode = gridStyle.chamferMode,
                layoutDirection = layoutDirection,
            )
        } else {
            drawSnapGridStandardTicks(
                color = colors.cornerTickHalo,
                strokeWidth = tickHaloStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRad = cornerRad,
                tickLen = tickLen,
            )
            drawSnapGridStandardTicks(
                color = colors.cornerTick,
                strokeWidth = tickStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRad = cornerRad,
                tickLen = tickLen,
            )
        }

        // Live snapped target crosshair when actively dragging a cluster
        if (activeDragGuide != null) {
            val guideGeometry = resolveHud2dSnapGuideGeometry(
                activeDragGuide = activeDragGuide,
                safeAreaDp = safeAreaDp,
                gridColumns = safeCols,
                gridRows = safeRows,
            )
            val highlightLeft = (guideGeometry.highlightBoundsDp.left * density.density).coerceIn(left, right)
            val highlightTop = (guideGeometry.highlightBoundsDp.top * density.density).coerceIn(top, bottom)
            val highlightW = (guideGeometry.highlightBoundsDp.width * density.density).coerceIn(0f, right - highlightLeft)
            val highlightH = (guideGeometry.highlightBoundsDp.height * density.density).coerceIn(0f, bottom - highlightTop)
            val snapX = (guideGeometry.crosshairXDp * density.density).coerceIn(left, right)
            val snapY = (guideGeometry.crosshairYDp * density.density).coerceIn(top, bottom)
            val targetFillColor = if (guideGeometry.wasDeflected) colors.deflectedCellFill else colors.activeCellFill
            val targetStrokeColor = if (guideGeometry.wasDeflected) colors.deflectedSnap else colors.activeSnap
            val targetHaloColor = if (guideGeometry.wasDeflected) colors.deflectedSnapHalo else colors.activeSnapHalo

            // When deflected by a collision, draw a subtle ghost outline at the blocked raw cell
            // and a dashed connector into the resolved highlight rectangle so the shift is clear.
            if (guideGeometry.wasDeflected) {
                val rawDp = guideGeometry.rawBoundsDp
                val deflectDash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                if (rawDp != null && rawDp.width > 0f && rawDp.height > 0f) {
                    val rawLeft = (rawDp.left * density.density).coerceIn(left, right)
                    val rawTop = (rawDp.top * density.density).coerceIn(top, bottom)
                    val rawW = (rawDp.width * density.density).coerceIn(0f, right - rawLeft)
                    val rawH = (rawDp.height * density.density).coerceIn(0f, bottom - rawTop)
                    val rawCellStrokePx = resolveHud2dSnapDeflectionRawCellStrokeWidth(look.highContrast).toPx()
                    val connectorStrokePx = resolveHud2dSnapDeflectionConnectorStrokeWidth(look.highContrast).toPx()
                    drawHudOverlayFrame(
                        cornerStyle = gridStyle.cornerStyle,
                        path = framePath,
                        color = colors.deflectedRawGhostHalo,
                        topLeft = Offset(rawLeft, rawTop),
                        size = Size(rawW, rawH),
                        cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                        stroke = Stroke(width = rawCellStrokePx + haloPadPx, pathEffect = deflectDash),
                        chamferMode = gridStyle.chamferMode,
                    )
                    drawHudOverlayFrame(
                        cornerStyle = gridStyle.cornerStyle,
                        path = framePath,
                        color = colors.deflectedRawGhost,
                        topLeft = Offset(rawLeft, rawTop),
                        size = Size(rawW, rawH),
                        cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                        stroke = Stroke(width = rawCellStrokePx, pathEffect = deflectDash),
                        chamferMode = gridStyle.chamferMode,
                    )
                    val rawCenter = Offset(rawLeft + rawW * 0.5f, rawTop + rawH * 0.5f)
                    val resolvedCenter = Offset(highlightLeft + highlightW * 0.5f, highlightTop + highlightH * 0.5f)
                    drawLine(
                        color = targetHaloColor,
                        start = rawCenter,
                        end = resolvedCenter,
                        strokeWidth = connectorStrokePx + haloPadPx,
                        pathEffect = deflectDash,
                    )
                    drawLine(
                        color = targetStrokeColor,
                        start = rawCenter,
                        end = resolvedCenter,
                        strokeWidth = connectorStrokePx,
                        pathEffect = deflectDash,
                    )
                }
            }

            drawHudOverlayFrame(
                cornerStyle = gridStyle.cornerStyle,
                path = framePath,
                color = targetFillColor,
                topLeft = Offset(highlightLeft, highlightTop),
                size = Size(highlightW, highlightH),
                cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                chamferMode = gridStyle.chamferMode,
            )
            if (guideGeometry.wasDeflected && highlightW > 0f && highlightH > 0f) {
                val highlightStrokePx = 2.dp.toPx()
                val highlightDash = PathEffect.dashPathEffect(floatArrayOf(14f, 6f), 0f)
                drawHudOverlayFrame(
                    cornerStyle = gridStyle.cornerStyle,
                    path = framePath,
                    color = targetHaloColor,
                    topLeft = Offset(highlightLeft, highlightTop),
                    size = Size(highlightW, highlightH),
                    cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                    stroke = Stroke(width = highlightStrokePx + haloPadPx, pathEffect = highlightDash),
                    chamferMode = gridStyle.chamferMode,
                )
                drawHudOverlayFrame(
                    cornerStyle = gridStyle.cornerStyle,
                    path = framePath,
                    color = targetStrokeColor,
                    topLeft = Offset(highlightLeft, highlightTop),
                    size = Size(highlightW, highlightH),
                    cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                    stroke = Stroke(width = highlightStrokePx, pathEffect = highlightDash),
                    chamferMode = gridStyle.chamferMode,
                )
            }
            val snapStrokePx = tacticalStrokes.snapCrosshair.toPx()
            val snapHaloStrokePx = snapStrokePx + haloPadPx
            val dotRadiusPx = 5.dp.toPx()
            val dotHaloRadiusPx = dotRadiusPx + haloPadPx * 0.5f
            drawLine(
                color = targetHaloColor,
                start = Offset(snapX, top),
                end = Offset(snapX, bottom),
                strokeWidth = snapHaloStrokePx,
            )
            drawLine(
                color = targetHaloColor,
                start = Offset(left, snapY),
                end = Offset(right, snapY),
                strokeWidth = snapHaloStrokePx,
            )
            drawCircle(
                color = targetHaloColor,
                radius = dotHaloRadiusPx,
                center = Offset(snapX, snapY),
            )
            drawLine(
                color = targetStrokeColor,
                start = Offset(snapX, top),
                end = Offset(snapX, bottom),
                strokeWidth = snapStrokePx,
            )
            drawLine(
                color = targetStrokeColor,
                start = Offset(left, snapY),
                end = Offset(right, snapY),
                strokeWidth = snapStrokePx,
            )
            drawCircle(
                color = targetStrokeColor,
                radius = dotRadiusPx,
                center = Offset(snapX, snapY),
            )
            if (guideGeometry.wasDeflected) {
                val deflectedRingRadius = dotRadiusPx + 4.dp.toPx()
                drawCircle(
                    color = targetHaloColor,
                    radius = deflectedRingRadius,
                    center = Offset(snapX, snapY),
                    style = Stroke(width = snapHaloStrokePx),
                )
                drawCircle(
                    color = targetStrokeColor,
                    radius = deflectedRingRadius,
                    center = Offset(snapX, snapY),
                    style = Stroke(width = snapStrokePx),
                )
            }
        }
    }
}

private fun DrawScope.drawSideToolbarKeepOutBand(
    bandDp: HudRect?,
    railBoundsDp: HudRect?,
    isLeft: Boolean,
    densityScale: Float,
    colors: Hud2dSnapGridContrastColors,
    gridStyle: Hud2dSnapGridStyle,
    framePath: Path,
    strokePx: Float,
    haloPadPx: Float,
    dashEffect: PathEffect,
) {
    if (bandDp == null) return
    val bandLeft = (bandDp.left * densityScale).coerceIn(0f, size.width)
    val bandTop = (bandDp.top * densityScale).coerceIn(0f, size.height)
    val bandRight = (bandDp.right * densityScale).coerceIn(bandLeft, size.width)
    val bandBottom = (bandDp.bottom * densityScale).coerceIn(bandTop, size.height)
    val bandW = bandRight - bandLeft
    val bandH = bandBottom - bandTop
    if (bandW <= 0f || bandH <= 0f) return

    drawRect(
        color = colors.keepOutBandFill,
        topLeft = Offset(bandLeft, bandTop),
        size = Size(bandW, bandH),
    )

    val edgeX = if (isLeft) bandRight else bandLeft
    drawLine(
        color = colors.keepOutBandBorderHalo,
        start = Offset(edgeX, bandTop),
        end = Offset(edgeX, bandBottom),
        strokeWidth = strokePx + haloPadPx,
        pathEffect = dashEffect,
    )
    drawLine(
        color = colors.keepOutBandBorder,
        start = Offset(edgeX, bandTop),
        end = Offset(edgeX, bandBottom),
        strokeWidth = strokePx,
        pathEffect = dashEffect,
    )

    if (railBoundsDp != null && railBoundsDp.width > 0f && railBoundsDp.height > 0f) {
        val railLeft = (railBoundsDp.left * densityScale).coerceIn(bandLeft, bandRight)
        val railTop = (railBoundsDp.top * densityScale).coerceIn(bandTop, bandBottom)
        val railRight = (railBoundsDp.right * densityScale).coerceIn(railLeft, bandRight)
        val railBottom = (railBoundsDp.bottom * densityScale).coerceIn(railTop, bandBottom)
        val railW = railRight - railLeft
        val railH = railBottom - railTop
        if (railW > 0f && railH > 0f) {
            val railCornerPx = gridStyle.activeCellCornerDp.toPx()
            drawHudOverlayFrame(
                cornerStyle = gridStyle.cornerStyle,
                path = framePath,
                color = colors.keepOutBandBorderHalo,
                topLeft = Offset(railLeft, railTop),
                size = Size(railW, railH),
                cornerSizePx = railCornerPx,
                stroke = Stroke(width = strokePx + haloPadPx, pathEffect = dashEffect),
                chamferMode = gridStyle.chamferMode,
            )
            drawHudOverlayFrame(
                cornerStyle = gridStyle.cornerStyle,
                path = framePath,
                color = colors.keepOutBandBorder,
                topLeft = Offset(railLeft, railTop),
                size = Size(railW, railH),
                cornerSizePx = railCornerPx,
                stroke = Stroke(width = strokePx, pathEffect = dashEffect),
                chamferMode = gridStyle.chamferMode,
            )
        }
    }
}

private fun DrawScope.drawSnapGridInteriorLines(
    color: Color,
    strokeWidth: Float,
    pathEffect: PathEffect,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    rectW: Float,
    rectH: Float,
    cols: Int,
    rows: Int,
) {
    for (c in 1 until cols) {
        val x = left + rectW * (c.toFloat() / cols.toFloat())
        drawLine(
            color = color,
            start = Offset(x, top),
            end = Offset(x, bottom),
            strokeWidth = strokeWidth,
            pathEffect = pathEffect,
        )
    }
    for (r in 1 until rows) {
        val y = top + rectH * (r.toFloat() / rows.toFloat())
        drawLine(
            color = color,
            start = Offset(left, y),
            end = Offset(right, y),
            strokeWidth = strokeWidth,
            pathEffect = pathEffect,
        )
    }
}

private fun DrawScope.drawSnapGridStandardTicks(
    color: Color,
    strokeWidth: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerRad: Float,
    tickLen: Float,
) {
    drawLine(color, Offset(left, top + cornerRad), Offset(left, top + tickLen), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cornerRad, top), Offset(left + tickLen, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - tickLen, top), Offset(right - cornerRad, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, top + cornerRad), Offset(right, top + tickLen), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, bottom - tickLen), Offset(left, bottom - cornerRad), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cornerRad, bottom), Offset(left + tickLen, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - tickLen, bottom), Offset(right - cornerRad, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, bottom - tickLen), Offset(right, bottom - cornerRad), strokeWidth, cap = StrokeCap.Square)
}

const val HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA: Float = 0.4f

/**
 * Resolves the opacity for [Hud2dLayoutEditBanner], keeping it fully opaque when wireframe
 * chrome policy is active or when no active drag overlaps the banner.
 */
fun resolveHud2dEditBannerAlpha(
    dimmedForDragOverlap: Boolean,
    usesWireframeChrome: Boolean,
): Float = if (dimmedForDragOverlap && !usesWireframeChrome) {
    HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA
} else {
    1f
}

/**
 * Returns `true` when an active 2D HUD drag guide overlaps [bannerBoundsDp], signaling that
 * [Hud2dLayoutEditBanner] should dim slightly so the user can inspect the top-center slot clearly.
 */
fun isHud2dDragOverlappingBanner(
    activeDragGuide: Hud2dActiveDragGuide?,
    bannerBoundsDp: HudRect?,
): Boolean {
    if (activeDragGuide == null || bannerBoundsDp == null) return false
    if (bannerBoundsDp.width <= 0f || bannerBoundsDp.height <= 0f) return false
    return activeDragGuide.previewBounds?.overlaps(bannerBoundsDp) == true ||
        activeDragGuide.rawBounds?.overlaps(bannerBoundsDp) == true
}

/**
 * Top-center priority banner shown while 2D HUD layout edit mode is active.
 * Exposes >= 48dp Reset Layout and Done buttons with deterministic Back dismissal, and dims
 * slightly without displacing clusters whenever an active drag overlaps its bounds.
 */
@Composable
fun Hud2dLayoutEditBanner(
    hasCustomPositions: Boolean,
    onResetLayout: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.DEFAULT,
    gridDensity: Hud2dGridDensity = Hud2dGridDensity.DEFAULT,
    snapToGrid: Boolean = HudOverlayLayoutSettings.DEFAULT_SNAP_TO_GRID,
    onGridDensityChange: (Hud2dGridDensity) -> Unit = {},
    onSnapToGridChange: (Boolean) -> Unit = {},
    dimmedForDragOverlap: Boolean = false,
    scrollable: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val announceText = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_banner_announce)
    val orientationLabel = stringResource(hud2dOrientationLabelRes(orientation))
    ThemedHudSurface(
        accentColor = cs.primary,
        modifier = modifier
            .widthIn(max = 380.dp)
            .graphicsLayer {
                alpha = resolveHud2dEditBannerAlpha(
                    dimmedForDragOverlap = dimmedForDragOverlap,
                    usesWireframeChrome = look.usesWireframeChromePolicy,
                )
            }
            .linkpointPoliteStatus(announceText)
            .testTag("world_hud_2d_edit_bar"),
    ) {
        Column(
            modifier = Modifier
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(cs.primary, look.badgeShape),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (snapToGrid) {
                            stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_banner_hint)
                        } else {
                            viewerStringResource(
                                "hud_layout_edit_2d_banner_hint_freeform",
                                "Drag any handle to place freely inside the safe area",
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedSwitchRow(
                title = viewerStringResource("hud_layout_snap_to_grid_title", "Snap to Grid"),
                checked = snapToGrid,
                onCheckedChange = onSnapToGridChange,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_2d_edit_snap_toggle"),
            )
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (densityPreset in Hud2dGridDensity.entries) {
                    val presetLabel = hud2dGridDensityLabel(densityPreset)
                    val presetCd = viewerStringResource(
                        "hud_layout_grid_density_cd",
                        "Grid density %1\$d by %2\$d",
                        densityPreset.columns,
                        densityPreset.rows,
                    )
                    ThemedChip(
                        selected = gridDensity == densityPreset,
                        onClick = { onGridDensityChange(densityPreset) },
                        label = { Text(presetLabel) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = presetCd }
                            .testTag("world_hud_2d_edit_grid_${densityPreset.key}"),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing, Alignment.End),
                verticalSpacing = densityTokens.listSpacing,
            ) {
                ThemedButton(
                    onClick = onResetLayout,
                    enabled = hasCustomPositions,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_2d_edit_reset"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("hud_layout_edit_2d_reset_button", "Reset %1\$s Positions"), orientationLabel),
                        color = if (hasCustomPositions) cs.onSurface else cs.onSurfaceVariant,
                    )
                }
                ThemedButton(
                    onClick = onDone,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                    ),
                    contentPadding = LocalLinkpointDensity.current.rowContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_2d_edit_done"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_world_ao_done", "Done")),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun hud2dGridDensityLabel(density: Hud2dGridDensity): String = when (density) {
    Hud2dGridDensity.COARSE -> viewerStringResource("hud_layout_grid_density_coarse", "4×4")
    Hud2dGridDensity.STANDARD -> viewerStringResource("hud_layout_grid_density_standard", "6×6")
    Hud2dGridDensity.FINE -> viewerStringResource("hud_layout_grid_density_fine", "8×8")
    Hud2dGridDensity.ULTRA_FINE -> viewerStringResource("hud_layout_grid_density_ultra_fine", "12×12")
}
