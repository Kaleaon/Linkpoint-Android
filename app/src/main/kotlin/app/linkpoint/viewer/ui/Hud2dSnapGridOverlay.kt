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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

internal data class Hud2dSnapGridStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outerCornerDp: Dp,
    val activeCellCornerDp: Dp,
)

internal fun resolveHud2dSnapDeflectionRawCellStrokeWidth(highContrast: Boolean): Dp = resolveHighContrastHairlineWidth(highContrast = highContrast, baseWidth = 1.25.dp)

internal fun resolveHud2dSnapDeflectionConnectorStrokeWidth(highContrast: Boolean): Dp = resolveHighContrastHairlineWidth(highContrast = highContrast, baseWidth = 1.5.dp)

internal fun resolveHud2dSnapGridStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): Hud2dSnapGridStyle = when (val cornerStyle = resolveHudOverlayCornerStyle(layout, look)) {
    HudOverlayCornerStyle.CHAMFER -> Hud2dSnapGridStyle(
        cornerStyle = cornerStyle,
        outerCornerDp = layout.cornerMedium.coerceAtLeast(8.dp),
        activeCellCornerDp = layout.cornerSmall.coerceAtLeast(4.dp),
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
internal data class Hud2dActiveDragGuide(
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
internal data class Hud2dSnapGuideGeometry(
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
internal fun resolveHud2dSnapGuideGeometry(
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
internal fun hud2dClusterLabelRes(clusterId: Hud2dClusterId): Int = when (clusterId) {
    Hud2dClusterId.TOP_ESSENTIALS -> R.string.hud_layout_cluster_top_essentials
    Hud2dClusterId.MOVEMENT_PAD -> R.string.hud_layout_cluster_movement_pad
    Hud2dClusterId.ACTION_CLUSTER -> R.string.hud_layout_cluster_action_cluster
    Hud2dClusterId.CHAT_BAR -> R.string.hud_layout_cluster_chat_bar
    Hud2dClusterId.MINIMAP -> R.string.hud_layout_cluster_minimap
    Hud2dClusterId.PERF_LAG -> R.string.hud_layout_cluster_perf_lag
    Hud2dClusterId.DESKTOP_CAMERA_HUD -> R.string.hud_layout_cluster_desktop_camera_hud
    Hud2dClusterId.MACRO_STRIP -> R.string.hud_layout_cluster_macro_strip
    Hud2dClusterId.VOICE_CAPTIONS -> R.string.hud_layout_cluster_voice_captions
    Hud2dClusterId.HOP_ITINERARY -> R.string.hud_layout_cluster_hop_itinerary
}

internal const val HUD_2D_SNAP_GRID_HALO_ALPHA: Float = 0.94f

/** Resolved dual-layer foreground and halo colors for [Hud2dSnapGridOverlay]. */
internal data class Hud2dSnapGridContrastColors(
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
    val deflectedCellFill: Color = activeCellFill,
)

/**
 * Resolves contrasting dual-layer foreground and halo colors for [Hud2dSnapGridOverlay] so the
 * outer frame, interior grid lines, corner ticks, and active snap crosshair maintain >= 3.0:1
 * non-text contrast over both bright and dark 3D scenes across all 64 palettes.
 */
internal fun resolveHud2dSnapGridContrastColors(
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
        deflectedCellFill = colorScheme.secondary.copy(alpha = 0.22f),
    )
}

internal fun Modifier.consumeAllPointerEvents(): Modifier = pointerInput(Unit) {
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
internal fun Hud2dSnapGridOverlay(
    layoutSettings: HudOverlayLayoutSettings,
    activeDragGuide: Hud2dActiveDragGuide?,
    modifier: Modifier = Modifier,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    trailingDrawerClearanceDp: Dp = 0.dp,
    imeBottomInsetDp: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val gridStyle = remember(layout, look) { resolveHud2dSnapGridStyle(layout, look) }
    val colors = remember(cs, extra, look.highContrast) {
        resolveHud2dSnapGridContrastColors(cs, extra, highContrast = look.highContrast)
    }
    val framePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .consumeAllPointerEvents()
            .testTag("world_hud_2d_snap_grid_guide"),
    ) {
        val density = this
        val safeAreaDp = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = size.width / density.density,
            viewportHeightDp = size.height / density.density,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
        )
        val left = (safeAreaDp.left * density.density).coerceIn(0f, size.width)
        val top = (safeAreaDp.top * density.density).coerceIn(0f, size.height)
        val right = (safeAreaDp.right * density.density).coerceIn(left, size.width)
        val bottom = (safeAreaDp.bottom * density.density).coerceIn(top, size.height)
        val rectW = (right - left).coerceAtLeast(32.dp.toPx())
        val rectH = (bottom - top).coerceAtLeast(32.dp.toPx())
        val cornerRad = gridStyle.outerCornerDp.toPx()
        val strokePx = 1.25.dp.toPx()
        val haloPadPx = 2.dp.toPx()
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
        )
        drawHudOverlayFrame(
            cornerStyle = gridStyle.cornerStyle,
            path = framePath,
            color = colors.outerGuide,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerSizePx = cornerRad,
            stroke = outerDashedStroke,
        )

        // Interior dashed grid lines (halo pass then foreground pass for clean intersections)
        val safeCols = gridColumns.coerceAtLeast(1)
        val safeRows = gridRows.coerceAtLeast(1)
        val gridDash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f), 0f)
        val gridStrokePx = 1.dp.toPx()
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

        // Corner ticks (halo pass then foreground pass)
        val tickLen = 14.dp.toPx()
        val tickStroke = 2.dp.toPx()
        val tickHaloStroke = tickStroke + haloPadPx
        if (gridStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER) {
            val cutPx = cornerRad.coerceIn(0f, minOf(rectW, rectH) * 0.25f)
            val maxTickReach = minOf(rectW, rectH) * 0.45f
            val armEnd = maxOf(minOf(tickLen, maxTickReach), cutPx + 6.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
            drawSnapGridChamferTicks(
                color = colors.cornerTickHalo,
                strokeWidth = tickHaloStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cutPx = cutPx,
                armEnd = armEnd,
            )
            drawSnapGridChamferTicks(
                color = colors.cornerTick,
                strokeWidth = tickStroke,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cutPx = cutPx,
                armEnd = armEnd,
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
                        color = targetStrokeColor.copy(alpha = 0.45f),
                        topLeft = Offset(rawLeft, rawTop),
                        size = Size(rawW, rawH),
                        cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                        stroke = Stroke(width = rawCellStrokePx, pathEffect = deflectDash),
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
                )
                drawHudOverlayFrame(
                    cornerStyle = gridStyle.cornerStyle,
                    path = framePath,
                    color = targetStrokeColor,
                    topLeft = Offset(highlightLeft, highlightTop),
                    size = Size(highlightW, highlightH),
                    cornerSizePx = gridStyle.activeCellCornerDp.toPx(),
                    stroke = Stroke(width = highlightStrokePx, pathEffect = highlightDash),
                )
            }
            val snapStrokePx = 1.5.dp.toPx()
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
                drawCircle(
                    color = targetStrokeColor,
                    radius = dotRadiusPx + 4.dp.toPx(),
                    center = Offset(snapX, snapY),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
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

private fun DrawScope.drawSnapGridChamferTicks(
    color: Color,
    strokeWidth: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cutPx: Float,
    armEnd: Float,
) {
    // Top-left chamfer bevel + aligned ticks
    drawLine(color, Offset(left, top + cutPx), Offset(left + cutPx, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, top + cutPx), Offset(left, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cutPx, top), Offset(left + armEnd, top), strokeWidth, cap = StrokeCap.Square)
    // Top-right chamfer bevel + aligned ticks
    drawLine(color, Offset(right - cutPx, top), Offset(right, top + cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, top), Offset(right - cutPx, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, top + cutPx), Offset(right, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    // Bottom-left chamfer bevel + aligned ticks
    drawLine(color, Offset(left, bottom - cutPx), Offset(left + cutPx, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, bottom - armEnd), Offset(left, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cutPx, bottom), Offset(left + armEnd, bottom), strokeWidth, cap = StrokeCap.Square)
    // Bottom-right chamfer bevel + aligned ticks
    drawLine(color, Offset(right - cutPx, bottom), Offset(right, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, bottom), Offset(right - cutPx, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, bottom - armEnd), Offset(right, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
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

internal const val HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA: Float = 0.4f

/**
 * Returns `true` when an active 2D HUD drag guide overlaps [bannerBoundsDp], signaling that
 * [Hud2dLayoutEditBanner] should dim slightly so the user can inspect the top-center slot clearly.
 */
internal fun isHud2dDragOverlappingBanner(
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
internal fun Hud2dLayoutEditBanner(
    hasCustomPositions: Boolean,
    onResetLayout: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.DEFAULT,
    dimmedForDragOverlap: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val announceText = stringResource(R.string.hud_layout_edit_2d_banner_announce)
    val orientationLabel = stringResource(hud2dOrientationLabelRes(orientation))
    ThemedHudSurface(
        accentColor = cs.primary,
        modifier = modifier
            .widthIn(max = 380.dp)
            .graphicsLayer {
                alpha = if (dimmedForDragOverlap) HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA else 1f
            }
            .linkpointPoliteStatus(announceText)
            .testTag("world_hud_2d_edit_bar"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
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
                        text = stringResource(R.string.hud_layout_edit_2d_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.hud_layout_edit_2d_banner_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing, Alignment.End),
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
                        text = stringResource(R.string.hud_layout_edit_2d_reset_button, orientationLabel),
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
                        text = stringResource(R.string.world_world_ao_done),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
