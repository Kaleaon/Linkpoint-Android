package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.ThumbstickPlacement
import kotlin.math.PI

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

/**
 * Single-item priority banner kinds rendered in the Top-Center HUD slot of [WorldScreen].
 * Ordered strictly from highest to lowest priority so overlapping status banners never stack.
 */
enum class TopCenterBannerKind {
    HUD_ADJUST,
    DIAGNOSTIC_PICK,
    MCP_APPROVAL,
    LOVENSE_CONSENT,
    RENDER_FALLBACK,
    AUTOPILOT,
    CAPTURE_STATUS,
}

/** Pure, JVM-testable priority resolver for the World HUD top-center banner slot. */
object WorldHudBannerQueue {
    fun selectHighestPriority(
        hudAdjustActive: Boolean = false,
        diagnosticPickActive: Boolean = false,
        mcpApprovalPending: Boolean = false,
        lovenseConsentPending: Boolean = false,
        renderFallbackVisible: Boolean = false,
        autopilotActive: Boolean = false,
        captureStatusVisible: Boolean = false,
    ): TopCenterBannerKind? = when {
        hudAdjustActive -> TopCenterBannerKind.HUD_ADJUST
        diagnosticPickActive -> TopCenterBannerKind.DIAGNOSTIC_PICK
        mcpApprovalPending -> TopCenterBannerKind.MCP_APPROVAL
        lovenseConsentPending -> TopCenterBannerKind.LOVENSE_CONSENT
        renderFallbackVisible -> TopCenterBannerKind.RENDER_FALLBACK
        autopilotActive -> TopCenterBannerKind.AUTOPILOT
        captureStatusVisible -> TopCenterBannerKind.CAPTURE_STATUS
        else -> null
    }
}

/** Resolved bottom-corner alignments for the movement pad and Cam/Fly cluster. */
data class WorldHudBottomSlots(
    val movementPadAlignment: Alignment,
    val movementPadHorizontalAlignment: Alignment.Horizontal,
    val camFlyAlignment: Alignment,
    val camFlyHorizontalAlignment: Alignment.Horizontal,
    val autoHideWhenIdle: Boolean,
)

/** Pure slot coordinator for mirroring bottom thumb-zone controls across [ThumbstickPlacement] modes. */
object WorldHudSlotLayout {
    fun resolve(placement: ThumbstickPlacement): WorldHudBottomSlots = when (placement) {
        ThumbstickPlacement.LEFT -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomStart,
            movementPadHorizontalAlignment = Alignment.Start,
            camFlyAlignment = Alignment.BottomEnd,
            camFlyHorizontalAlignment = Alignment.End,
            autoHideWhenIdle = false,
        )
        ThumbstickPlacement.RIGHT -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomEnd,
            movementPadHorizontalAlignment = Alignment.End,
            camFlyAlignment = Alignment.BottomStart,
            camFlyHorizontalAlignment = Alignment.Start,
            autoHideWhenIdle = false,
        )
        ThumbstickPlacement.AUTO_HIDE -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomStart,
            movementPadHorizontalAlignment = Alignment.Start,
            camFlyAlignment = Alignment.BottomEnd,
            camFlyHorizontalAlignment = Alignment.End,
            autoHideWhenIdle = true,
        )
    }

    /**
     * Computes default mobile HUD chrome coverage ratio for a portrait phone viewport
     * (used by unit tests to verify the >= 85% unobstructed 3D viewport guardrail).
     */
    fun defaultChromeCoverageFraction(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        joystickDiameterDp: Float = if (viewportWidthDp < 600f) 112f else 136f,
    ): Float {
        if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 1f
        val viewportArea = viewportWidthDp * viewportHeightDp
        // Top-start 3 pills (Voice, Quick, Tools) + Top-end 48dp Zen button
        val topStartBarArea = 210f * 48f
        val topEndZenArea = 48f * 48f
        // Bottom-start circular joystick + 48dp style toggle
        val joystickRadius = joystickDiameterDp * 0.5f
        val joystickArea = (PI * joystickRadius * joystickRadius).toFloat()
        val styleToggleArea = 48f * 48f
        // Bottom-end compact Cam + Fly pills
        val camFlyArea = 132f * 48f
        // Bottom-center persistent chat bar
        val chatBarWidth = (viewportWidthDp - 16f).coerceAtLeast(0f).coerceAtMost(680f)
        val chatBarArea = chatBarWidth * 48f
        val totalChromeArea = topStartBarArea + topEndZenArea + joystickArea + styleToggleArea + camFlyArea + chatBarArea
        return (totalChromeArea / viewportArea).coerceIn(0f, 1f)
    }
}
