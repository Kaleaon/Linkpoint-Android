package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlin.math.abs

fun isHud2dRectBlocked(
    clusterId: Hud2dClusterId,
    candidate: HudRect,
    context: WorldHudSlotLayout.Hud2dDragPreviewContext,
): Boolean {
    if (context.protectedTopEndBounds?.overlaps(candidate) == true) return true
    for (i in context.fixedObstacles.indices) {
        if (context.fixedObstacles[i].overlaps(candidate)) return true
    }
    for ((siblingId, siblingBounds) in context.resolvedSiblingBounds) {
        if (siblingId != clusterId && siblingBounds.overlaps(candidate)) return true
    }
    return false
}

fun resolveHud2dDirectionalNudge(
    clusterId: Hud2dClusterId,
    currentSnappedPosition: Hud2dClusterPosition,
    dxCells: Int,
    dyCells: Int,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    context: WorldHudSlotLayout.Hud2dDragPreviewContext,
): WorldHudSlotLayout.Hud2dDirectionalNudgeResult {
    val cols = context.layoutSettings.gridColumns.coerceAtLeast(1)
    val rows = context.layoutSettings.gridRows.coerceAtLeast(1)
    val safeArea = context.safeArea
    val startSnapped = currentSnappedPosition.snapped(cols, rows)
    val (startCol, startRow) = startSnapped.cellIndices(cols, rows)
    val startBounds = WorldHudSlotLayout.resolveClusterBounds(
        position = startSnapped,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        safeArea = safeArea,
        protectedTopEndBounds = context.protectedTopEndBounds,
        gutterDp = context.gutterDp,
    )
    val dirX = dxCells.coerceIn(-1, 1)
    val dirY = dyCells.coerceIn(-1, 1)
    if (dirX == 0 && dirY == 0) {
        return WorldHudSlotLayout.Hud2dDirectionalNudgeResult(
            moved = false,
            position = startSnapped,
            hitBlockedBoundary = false,
            bounds = startBounds,
        )
    }

    fun evaluateCandidateCell(col: Int, row: Int): HudRect? {
        val candidatePos = Hud2dClusterPosition(
            x = col.toFloat() / cols.toFloat(),
            y = row.toFloat() / rows.toFloat(),
        )
        val rawBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = candidatePos,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = null,
            gutterDp = context.gutterDp,
        )
        if (isHud2dRectBlocked(clusterId, rawBounds, context)) return null
        val committedBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = candidatePos,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gutterDp = context.gutterDp,
        )
        if (
            abs(committedBounds.left - rawBounds.left) > 0.5f ||
            abs(committedBounds.top - rawBounds.top) > 0.5f ||
            isHud2dRectBlocked(clusterId, committedBounds, context)
        ) {
            return null
        }
        val snappedBack = WorldHudSlotLayout.normalizedPositionFromOffset(
            topLeftXDp = committedBounds.left,
            topLeftYDp = committedBounds.top,
            clusterWidthDp = committedBounds.width,
            clusterHeightDp = committedBounds.height,
            safeArea = safeArea,
            snapToGrid = true,
            gridColumns = cols,
            gridRows = rows,
        )
        if (snappedBack.cellIndices(cols, rows) != (col to row)) return null
        return committedBounds
    }

    // Pass 1: Scan strictly ahead along the requested grid axis.
    var step = 1
    while (true) {
        val col = startCol + step * dirX
        val row = startRow + step * dirY
        if (col !in 0..cols || row !in 0..rows) break
        val bounds = evaluateCandidateCell(col, row)
        if (bounds != null) {
            return WorldHudSlotLayout.Hud2dDirectionalNudgeResult(
                moved = true,
                position = Hud2dClusterPosition(
                    x = col.toFloat() / cols.toFloat(),
                    y = row.toFloat() / rows.toFloat(),
                ),
                hitBlockedBoundary = false,
                bounds = bounds,
            )
        }
        step++
    }

    // Pass 2: Forward half-plane fallback preferring minimal perpendicular drift, then minimal forward distance.
    var bestCol = -1
    var bestRow = -1
    var bestBounds: HudRect? = null
    var bestPerpDrift = Int.MAX_VALUE
    var bestForwardDist = Int.MAX_VALUE
    for (row in 0..rows) {
        val deltaRow = row - startRow
        for (col in 0..cols) {
            val deltaCol = col - startCol
            val forwardDist = deltaCol * dirX + deltaRow * dirY
            if (forwardDist <= 0) continue
            val perpDrift = abs(deltaCol * dirY - deltaRow * dirX)
            if (perpDrift == 0) continue
            if (perpDrift > bestPerpDrift || (perpDrift == bestPerpDrift && forwardDist >= bestForwardDist)) {
                continue
            }
            val bounds = evaluateCandidateCell(col, row)
            if (bounds != null) {
                bestCol = col
                bestRow = row
                bestBounds = bounds
                bestPerpDrift = perpDrift
                bestForwardDist = forwardDist
            }
        }
    }
    if (bestBounds != null) {
        return WorldHudSlotLayout.Hud2dDirectionalNudgeResult(
            moved = true,
            position = Hud2dClusterPosition(
                x = bestCol.toFloat() / cols.toFloat(),
                y = bestRow.toFloat() / rows.toFloat(),
            ),
            hitBlockedBoundary = false,
            bounds = bestBounds,
        )
    }

    return WorldHudSlotLayout.Hud2dDirectionalNudgeResult(
        moved = false,
        position = startSnapped,
        hitBlockedBoundary = true,
        bounds = startBounds,
    )
}

fun dispatchHud2dDirectionalNudge(
    context: Context,
    clusterId: Hud2dClusterId,
    clusterLabel: String,
    currentSnappedPosition: Hud2dClusterPosition,
    dxCells: Int,
    dyCells: Int,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    safeArea: HudRect,
    layoutSettings: HudOverlayLayoutSettings,
    thumbstickPlacement: ThumbstickPlacement,
    protectedTopEndBounds: HudRect?,
    dragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext?,
    onCommit: (Hud2dClusterId, Hud2dClusterPosition) -> Unit,
    onAnnouncement: (String) -> Unit,
) {
    val nudgeContext = dragPreviewContext ?: WorldHudSlotLayout.Hud2dDragPreviewContext(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        safeArea = safeArea,
        clusters = emptyList(),
        resolvedSiblingBounds = emptyMap(),
        layoutSettings = layoutSettings,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
    )
    val result = WorldHudSlotLayout.resolveDirectionalNudge(
        clusterId = clusterId,
        currentSnappedPosition = currentSnappedPosition,
        dxCells = dxCells,
        dyCells = dyCells,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        context = nudgeContext,
    )
    if (result.moved) {
        val (nextCol, nextRow) = result.position.cellIndices(
            columns = nudgeContext.layoutSettings.gridColumns,
            rows = nudgeContext.layoutSettings.gridRows,
        )
        onAnnouncement(
            context.getString(
                ViewerResourceBridge.stringRes(ViewerHostStringKey.HUD_LAYOUT_EDIT_2D_NUDGE_MOVED),
                clusterLabel,
                nextCol,
                nextRow,
            ),
        )
        onCommit(clusterId, result.position)
    } else if (result.hitBlockedBoundary) {
        val blockedKey = when {
            dxCells < 0 -> ViewerHostStringKey.HUD_LAYOUT_EDIT_2D_NUDGE_BLOCKED_LEFT
            dxCells > 0 -> ViewerHostStringKey.HUD_LAYOUT_EDIT_2D_NUDGE_BLOCKED_RIGHT
            dyCells < 0 -> ViewerHostStringKey.HUD_LAYOUT_EDIT_2D_NUDGE_BLOCKED_UP
            else -> ViewerHostStringKey.HUD_LAYOUT_EDIT_2D_NUDGE_BLOCKED_DOWN
        }
        onAnnouncement(context.getString(ViewerResourceBridge.stringRes(blockedKey), clusterLabel))
    }
}
