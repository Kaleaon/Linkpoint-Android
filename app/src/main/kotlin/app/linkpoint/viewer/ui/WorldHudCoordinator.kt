package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val HUD_SLOT_VERTICAL_GUTTER: Dp = 8.dp
internal val HUD_MIN_TOP_BAR_HEIGHT: Dp = 58.dp

/**
 * Computes the vertical top offset for floating drawers, mini-map, autopilot strip, and MCP
 * approval cards directly below the measured top-start HUD stack with an 8dp vertical gutter.
 *
 * Enforces [minTopBarHeight] so top-end persistent controls (Zen toggle and MCP kill switch)
 * are always cleared even before the first [onSizeChanged] callback or when only the compact
 * essentials row is visible.
 */
internal fun computeHudTopClearance(
    measuredTopHudHeight: Dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minTopBarHeight: Dp = HUD_MIN_TOP_BAR_HEIGHT,
): Dp = maxOf(measuredTopHudHeight, minTopBarHeight) + gutter

/**
 * Immutable coordination model for mutually exclusive transient 3D HUD overlays on [WorldScreen].
 *
 * Rules:
 * - Expanding camera controls closes any open [ActiveWorldTool] drawer or object pick sheet.
 * - Opening any [ActiveWorldTool] drawer or object pick sheet collapses camera controls and
 *   the hover height popover.
 * - [camControlsExpanded] participates in [anyTransientOverlayOpen] and deterministic system
 *   Back dismissal right after [showHoverPopover] and [hudMenuOpen].
 */
internal data class WorldHudOverlayState(
    val activeTool: ActiveWorldTool = ActiveWorldTool.NONE,
    val hasSelectedPick: Boolean = false,
    val camControlsExpanded: Boolean = false,
    val showHoverPopover: Boolean = false,
    val hudMenuOpen: Boolean = false,
    val hudEditLayoutMode: Boolean = false,
    val diagnosticPickMode: Boolean = false,
) {
    val anyTransientOverlayOpen: Boolean
        get() = hasSelectedPick ||
            activeTool != ActiveWorldTool.NONE ||
            camControlsExpanded ||
            hudMenuOpen ||
            hudEditLayoutMode ||
            showHoverPopover ||
            diagnosticPickMode

    val hasBackDismissibleOverlay: Boolean
        get() = diagnosticPickMode ||
            hudEditLayoutMode ||
            showHoverPopover ||
            hudMenuOpen ||
            camControlsExpanded ||
            hasSelectedPick ||
            activeTool != ActiveWorldTool.NONE

    fun openTool(tool: ActiveWorldTool): WorldHudOverlayState =
        if (tool == ActiveWorldTool.NONE) {
            copy(activeTool = ActiveWorldTool.NONE)
        } else {
            copy(
                activeTool = tool,
                hasSelectedPick = false,
                camControlsExpanded = false,
                showHoverPopover = false,
            )
        }

    fun toggleTool(tool: ActiveWorldTool): WorldHudOverlayState =
        if (activeTool == tool) {
            copy(activeTool = ActiveWorldTool.NONE)
        } else {
            openTool(tool)
        }

    fun openPick(): WorldHudOverlayState = copy(
        hasSelectedPick = true,
        activeTool = ActiveWorldTool.NONE,
        camControlsExpanded = false,
        showHoverPopover = false,
    )

    fun dismissPick(): WorldHudOverlayState = copy(hasSelectedPick = false)

    fun setCameraControlsExpanded(expanded: Boolean): WorldHudOverlayState =
        if (expanded) {
            copy(
                camControlsExpanded = true,
                activeTool = ActiveWorldTool.NONE,
                hasSelectedPick = false,
            )
        } else {
            copy(
                camControlsExpanded = false,
                showHoverPopover = false,
            )
        }

    fun setHoverPopoverVisible(visible: Boolean): WorldHudOverlayState =
        copy(showHoverPopover = visible)

    fun dismissTopOverlayOnBack(): WorldHudOverlayState = when {
        diagnosticPickMode -> copy(diagnosticPickMode = false)
        hudEditLayoutMode -> copy(hudEditLayoutMode = false)
        showHoverPopover -> copy(showHoverPopover = false)
        hudMenuOpen -> copy(hudMenuOpen = false)
        camControlsExpanded -> copy(camControlsExpanded = false)
        hasSelectedPick -> copy(hasSelectedPick = false)
        activeTool != ActiveWorldTool.NONE -> copy(activeTool = ActiveWorldTool.NONE)
        else -> this
    }

    fun resetForZenMode(): WorldHudOverlayState = WorldHudOverlayState()
}
