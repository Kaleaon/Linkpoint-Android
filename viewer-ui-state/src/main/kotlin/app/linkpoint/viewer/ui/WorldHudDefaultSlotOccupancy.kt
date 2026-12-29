package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode

/**
 * Immutable per-layout-pass snapshot of which 2D HUD clusters still occupy their default slots
 * (or bottom-row / bottom-end zones) so every clearance solver, top-essentials height write,
 * and Sound Radar obstacle collector reads one consistent source of truth.
 *
 * When [isOneHandedActive] is `true`, custom 2D grid placements are ignored so one-handed
 * thumb-arc layout behavior is preserved verbatim.
 */
data class WorldHudDefaultSlotOccupancy(
    val isOneHandedActive: Boolean,
    val dockedTrailingDrawerActive: Boolean,
    val hud2dEditLayoutMode: Boolean,
    val topEssentialsInDefaultSlot: Boolean,
    val perfLagInDefaultSlot: Boolean,
    val minimapInDefaultSlot: Boolean,
    val chatBarInDefaultSlot: Boolean,
    val macroStripInDefaultSlot: Boolean,
    val desktopCameraHudInDefaultSlot: Boolean,
    val hopItineraryInDefaultSlot: Boolean,
    val movementPadInBottomRow: Boolean,
    val actionClusterInBottomRow: Boolean,
    val movementPadInBottomEndCorner: Boolean,
    val actionClusterInBottomEndCorner: Boolean,
) {
    /** Returns `true` when `TOP_ESSENTIALS` is visible and still occupies its default Top-Start slot. */
    fun isTopEssentialsOccupyingDefaultSlot(showTopEssentialsBar: Boolean): Boolean = showTopEssentialsBar && topEssentialsInDefaultSlot

    /** Returns `true` when `MINIMAP` is visible and still occupies its default Top-End slot. */
    fun isMinimapOccupyingDefaultSlot(minimapVisible: Boolean): Boolean = minimapVisible && minimapInDefaultSlot

    /** Returns `true` when `CHAT_BAR` is visible and still occupies its default Bottom-Center slot. */
    fun isChatBarOccupyingDefaultSlot(chatBarVisible: Boolean): Boolean = chatBarVisible && chatBarInDefaultSlot

    /** Returns `true` when `MACRO_STRIP` is visible and still occupies its default Bottom-Center slot. */
    fun isMacroStripOccupyingDefaultSlot(showMacroStrip: Boolean): Boolean = showMacroStrip && macroStripInDefaultSlot

    /** Returns `true` when `DESKTOP_CAMERA_HUD` is visible and still occupies its default Bottom-End slot. */
    fun isDesktopCameraHudOccupyingDefaultSlot(desktopCameraHudVisible: Boolean): Boolean = desktopCameraHudVisible && desktopCameraHudInDefaultSlot

    /** Returns `true` when the active bottom-end cluster still occupies the bottom-end corner. */
    fun isBottomEndClusterAtBottomEnd(camFlyOnTrailingEdge: Boolean): Boolean = if (camFlyOnTrailingEdge) actionClusterInBottomEndCorner else movementPadInBottomEndCorner

    companion object {
        /** Default occupancy snapshot when no custom 2D cluster positions or drawer/edit overrides are active. */
        val ALL_DEFAULT: WorldHudDefaultSlotOccupancy = WorldHudDefaultSlotOccupancy(
            isOneHandedActive = false,
            dockedTrailingDrawerActive = false,
            hud2dEditLayoutMode = false,
            topEssentialsInDefaultSlot = true,
            perfLagInDefaultSlot = true,
            minimapInDefaultSlot = true,
            chatBarInDefaultSlot = true,
            macroStripInDefaultSlot = true,
            desktopCameraHudInDefaultSlot = true,
            hopItineraryInDefaultSlot = true,
            movementPadInBottomRow = true,
            actionClusterInBottomRow = true,
            movementPadInBottomEndCorner = true,
            actionClusterInBottomEndCorner = true,
        )
    }
}

/**
 * Computes a single immutable [WorldHudDefaultSlotOccupancy] snapshot once per layout pass from
 * the active orientation's custom cluster map, one-handed mode, docked trailing drawer state, and
 * 2D HUD edit-mode state.
 */
fun resolveWorldHudDefaultSlotOccupancy(
    activeClusterPositions: Map<Hud2dClusterId, Hud2dClusterPosition>,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    dockedTrailingDrawerActive: Boolean = false,
    hud2dEditLayoutMode: Boolean = false,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
): WorldHudDefaultSlotOccupancy {
    val isOneHandedActive = effectiveOneHandedMode.isActive
    fun hasCustomPosition(clusterId: Hud2dClusterId): Boolean = !isOneHandedActive && activeClusterPositions.containsKey(clusterId)

    val movementPadPos = if (isOneHandedActive) null else activeClusterPositions[Hud2dClusterId.MOVEMENT_PAD]
    val actionClusterPos = if (isOneHandedActive) null else activeClusterPositions[Hud2dClusterId.ACTION_CLUSTER]
    return WorldHudDefaultSlotOccupancy(
        isOneHandedActive = isOneHandedActive,
        dockedTrailingDrawerActive = dockedTrailingDrawerActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        topEssentialsInDefaultSlot = !hasCustomPosition(Hud2dClusterId.TOP_ESSENTIALS),
        perfLagInDefaultSlot = !hud2dEditLayoutMode && !hasCustomPosition(Hud2dClusterId.PERF_LAG),
        minimapInDefaultSlot = !dockedTrailingDrawerActive && !hasCustomPosition(Hud2dClusterId.MINIMAP),
        chatBarInDefaultSlot = !hasCustomPosition(Hud2dClusterId.CHAT_BAR),
        macroStripInDefaultSlot = !hasCustomPosition(Hud2dClusterId.MACRO_STRIP),
        desktopCameraHudInDefaultSlot = !hud2dEditLayoutMode && !hasCustomPosition(Hud2dClusterId.DESKTOP_CAMERA_HUD),
        hopItineraryInDefaultSlot = !hud2dEditLayoutMode && !hasCustomPosition(Hud2dClusterId.HOP_ITINERARY),
        movementPadInBottomRow = isOneHandedActive || isBottomClusterInBottomRow(
            customPosition = movementPadPos,
            gridRows = gridRows,
        ),
        actionClusterInBottomRow = isOneHandedActive || isBottomClusterInBottomRow(
            customPosition = actionClusterPos,
            gridRows = gridRows,
        ),
        movementPadInBottomEndCorner = isOneHandedActive || isBottomClusterInBottomEndCorner(
            customPosition = movementPadPos,
            gridColumns = gridColumns,
            gridRows = gridRows,
        ),
        actionClusterInBottomEndCorner = isOneHandedActive || isBottomClusterInBottomEndCorner(
            customPosition = actionClusterPos,
            gridColumns = gridColumns,
            gridRows = gridRows,
        ),
    )
}

/**
 * Resolves the effective bottom-row `(movementPadWidthDp, actionClusterWidthDp)` reserved for
 * inline bottom-row clearance, zeroing either cluster once moved above the bottom grid row.
 */
fun resolveBottomRowClusterWidthsDp(
    movementPadWidthDp: Dp,
    actionClusterWidthDp: Dp,
    occupancy: WorldHudDefaultSlotOccupancy,
): Pair<Dp, Dp> = (if (occupancy.movementPadInBottomRow) movementPadWidthDp else 0.dp) to
    (if (occupancy.actionClusterInBottomRow) actionClusterWidthDp else 0.dp)
