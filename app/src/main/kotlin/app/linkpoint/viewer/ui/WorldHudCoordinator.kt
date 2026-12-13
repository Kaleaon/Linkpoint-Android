package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.ThumbstickPlacement
import kotlin.math.PI

internal val HUD_SLOT_VERTICAL_GUTTER: Dp = 8.dp
internal val HUD_SLOT_HORIZONTAL_GUTTER: Dp = 8.dp
internal val HUD_MIN_TOP_BAR_HEIGHT: Dp = 58.dp
internal val HUD_MIN_TOP_END_WIDTH: Dp = 56.dp
internal val HUD_MIN_TOP_BANNER_HEIGHT: Dp = 48.dp
internal val HUD_COMPACT_PHONE_MAX_WIDTH: Dp = 600.dp
internal val HUD_NARROW_ACTION_STACK_MAX_WIDTH: Dp = 430.dp
internal val HUD_COMPACT_MINIMAP_MAX_WIDTH: Dp = 420.dp
internal val HUD_COMPACT_CHAT_BAR_MAX_WIDTH: Dp = 420.dp
internal val HUD_MINIMAP_COMPACT_WIDTH: Dp = 168.dp
internal val HUD_MINIMAP_STANDARD_WIDTH: Dp = 196.dp
internal val HUD_MINIMAP_COMPACT_CANVAS: Dp = 140.dp
internal val HUD_MINIMAP_STANDARD_CANVAS: Dp = 160.dp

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
 * Computes the trailing end padding for the top-start essentials bar so it never collides with
 * the dynamically measured top-end control row (Zen toggle, notification bell, MCP kill switch).
 */
internal fun computeHudTopStartEndPadding(
    measuredTopEndWidth: Dp,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    minTopEndWidth: Dp = HUD_MIN_TOP_END_WIDTH,
): Dp = maxOf(measuredTopEndWidth, minTopEndWidth) + gutter

/**
 * Computes the vertical top offset for [WorldMinimapHud]. On compact phones (`maxWidth < 600.dp`),
 * whenever a top-center priority banner (autopilot strip, MCP approval card, etc.) is active,
 * the minimap shifts cleanly below the banner's measured height plus an 8dp gutter.
 */
internal fun computeMinimapTopClearance(
    hudTopClearance: Dp,
    measuredBannerHeight: Dp,
    isCompactPhone: Boolean,
    bannerActive: Boolean,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): Dp = if (isCompactPhone && bannerActive) {
    hudTopClearance + maxOf(measuredBannerHeight, minBannerHeight) + gutter
} else {
    hudTopClearance
}

/**
 * Computes the bottom padding for the bottom-center band (seated Stand button / quick-touch toast)
 * so on narrow phones it sits in a dedicated band above both the movement pad and opposing action
 * cluster with an 8dp vertical gutter instead of colliding with them.
 */
internal fun computeBottomCenterBandBottomPadding(
    hudBottomClearance: Dp,
    measuredMovementPadHeight: Dp,
    measuredActionClusterHeight: Dp,
    isCompactPhone: Boolean,
    bottomClustersVisible: Boolean,
    minClusterHeight: Dp = 0.dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp = if (isCompactPhone && bottomClustersVisible) {
    val clusterHeight = maxOf(measuredMovementPadHeight, measuredActionClusterHeight, minClusterHeight)
    hudBottomClearance + clusterHeight + gutter
} else {
    hudBottomClearance
}

/**
 * Computes the available horizontal width (in dp) for `BasicTextField` inside [WorldChatBar]
 * given the viewport width. On viewports narrower than 420dp, the range toggle and channel label
 * combine into a single 48dp stacked pill (`Say` over `Ch 0`), leaving >= 180dp on a 360dp phone.
 */
internal fun computeChatBarInputWidthDp(
    viewportWidthDp: Float,
    outerHorizontalPaddingDp: Float = 16f,
    rowHorizontalPaddingDp: Float = 8f,
    itemSpacingDp: Float = 2f,
    historyButtonWidthDp: Float = 48f,
    sendButtonWidthDp: Float = 48f,
    compactRangeChannelWidthDp: Float = 48f,
    wideRangeWidthDp: Float = 62f,
    wideChannelWidthDp: Float = 46f,
    wideInputInnerPaddingDp: Float = 8f,
    compactInputInnerPaddingDp: Float = 4f,
): Float {
    val barWidth = (viewportWidthDp - outerHorizontalPaddingDp).coerceAtMost(680f).coerceAtLeast(0f)
    val isCompact = viewportWidthDp < HUD_COMPACT_CHAT_BAR_MAX_WIDTH.value
    val fixedChrome = if (isCompact) {
        // 4 row items (history, stacked range+channel pill, input box, send) -> 3 gaps
        rowHorizontalPaddingDp +
            (itemSpacingDp * 3f) +
            historyButtonWidthDp +
            compactRangeChannelWidthDp +
            sendButtonWidthDp +
            compactInputInnerPaddingDp
    } else {
        // 4 row items + channel badge inside input row (6dp gap between badge and text field)
        rowHorizontalPaddingDp +
            (itemSpacingDp * 3f) +
            historyButtonWidthDp +
            wideRangeWidthDp +
            wideChannelWidthDp +
            6f +
            sendButtonWidthDp +
            wideInputInnerPaddingDp
    }
    return (barWidth - fixedChrome).coerceAtLeast(0f)
}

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

    fun openTool(tool: ActiveWorldTool): WorldHudOverlayState = if (tool == ActiveWorldTool.NONE) {
        copy(activeTool = ActiveWorldTool.NONE)
    } else {
        copy(
            activeTool = tool,
            hasSelectedPick = false,
            camControlsExpanded = false,
            showHoverPopover = false,
        )
    }

    fun toggleTool(tool: ActiveWorldTool): WorldHudOverlayState = if (activeTool == tool) {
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

    fun setCameraControlsExpanded(expanded: Boolean): WorldHudOverlayState = if (expanded) {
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

    fun setHoverPopoverVisible(visible: Boolean): WorldHudOverlayState = copy(showHoverPopover = visible)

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

/** Axis-aligned bounding box in dp coordinates used by the pure JVM HUD geometry solver. */
data class HudRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun overlaps(other: HudRect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun verticalGapTo(below: HudRect): Float = below.top - bottom

    fun horizontalGapTo(rightward: HudRect): Float = rightward.left - right
}

/** Resolved top-region HUD slot bounding boxes for collision verification. */
data class WorldHudTopLayoutGeometry(
    val topStartBounds: HudRect?,
    val topEndBounds: HudRect,
    val bannerBounds: HudRect?,
    val minimapBounds: HudRect?,
)

/** Resolved bottom-region HUD slot bounding boxes for collision verification. */
data class WorldHudBottomLayoutGeometry(
    val movementPadBounds: HudRect,
    val actionClusterBounds: HudRect,
    val standButtonBounds: HudRect?,
    val chatBarBounds: HudRect?,
    val standButtonBottomPaddingDp: Float,
    val compactActionRows: Boolean,
)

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
     * Pure JVM-testable geometry solver for the top HUD region (top-start essentials bar,
     * top-end controls including MCP Kill Switch and Zen toggle, top-center priority banner,
     * and top-end minimap).
     */
    fun solveTopSlots(
        viewportWidthDp: Float,
        zenMode: Boolean = false,
        mcpKillSwitchVisible: Boolean = false,
        mcpKillSwitchWidthDp: Float = 112f,
        topStartContentHeightDp: Float = 48f,
        bannerActive: Boolean = false,
        bannerHeightDp: Float = 56f,
        minimapVisible: Boolean = false,
    ): WorldHudTopLayoutGeometry {
        val isCompactPhone = viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH.value
        val edgeMargin = 8f
        val topEndContentWidth = buildList {
            if (mcpKillSwitchVisible) add(mcpKillSwitchWidthDp)
            if (zenMode) {
                add(48f) // MasterAudioMuteButton
                add(48f) // NotificationBellButton
            }
            add(48f) // world_zen_toggle
        }.let { widths ->
            widths.sum() + (widths.size - 1).coerceAtLeast(0) * 8f
        }
        val topEndFootprintFromRight = topEndContentWidth + edgeMargin
        val topEndBounds = HudRect(
            left = (viewportWidthDp - edgeMargin - topEndContentWidth).coerceAtLeast(0f),
            top = edgeMargin,
            right = viewportWidthDp - edgeMargin,
            bottom = edgeMargin + 48f,
        )

        val topStartEndPadding = computeHudTopStartEndPadding(
            measuredTopEndWidth = topEndFootprintFromRight.dp,
        ).value
        val topStartBounds = if (zenMode) {
            null
        } else {
            HudRect(
                left = edgeMargin,
                top = edgeMargin,
                right = (viewportWidthDp - topStartEndPadding).coerceAtLeast(edgeMargin),
                bottom = edgeMargin + topStartContentHeightDp,
            )
        }

        val measuredTopHudHeight = if (zenMode) 0.dp else (edgeMargin + topStartContentHeightDp).dp
        val hudTopClearance = computeHudTopClearance(measuredTopHudHeight = measuredTopHudHeight).value

        val bannerBounds = if (bannerActive) {
            val bannerWidth = (viewportWidthDp - 24f).coerceIn(0f, 460f)
            val bannerLeft = ((viewportWidthDp - bannerWidth) * 0.5f).coerceAtLeast(12f)
            HudRect(
                left = bannerLeft,
                top = hudTopClearance,
                right = bannerLeft + bannerWidth,
                bottom = hudTopClearance + bannerHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value),
            )
        } else {
            null
        }

        val minimapBounds = if (minimapVisible && !zenMode) {
            val isCompactMinimap = viewportWidthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH.value
            val minimapWidth = if (isCompactMinimap) HUD_MINIMAP_COMPACT_WIDTH.value else HUD_MINIMAP_STANDARD_WIDTH.value
            val minimapHeight = if (isCompactMinimap) 236f else 256f
            val minimapTop = computeMinimapTopClearance(
                hudTopClearance = hudTopClearance.dp,
                measuredBannerHeight = if (bannerActive) bannerHeightDp.dp else 0.dp,
                isCompactPhone = isCompactPhone,
                bannerActive = bannerActive,
            ).value
            val right = viewportWidthDp - 10f
            HudRect(
                left = (right - minimapWidth).coerceAtLeast(0f),
                top = minimapTop,
                right = right,
                bottom = minimapTop + minimapHeight,
            )
        } else {
            null
        }

        return WorldHudTopLayoutGeometry(
            topStartBounds = topStartBounds,
            topEndBounds = topEndBounds,
            bannerBounds = bannerBounds,
            minimapBounds = minimapBounds,
        )
    }

    /**
     * Pure JVM-testable geometry solver for the bottom thumb zone (movement pad, opposing action
     * cluster, seated Stand band, and bottom chat bar) across [ThumbstickPlacement] modes.
     */
    fun solveBottomSlots(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        placement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
        useDpad: Boolean = false,
        movementPadRevealed: Boolean = true,
        isSeated: Boolean = false,
        isFlying: Boolean = false,
        hasWornHud: Boolean = false,
        hudAdjustActive: Boolean = false,
        chatBarVisible: Boolean = true,
    ): WorldHudBottomLayoutGeometry {
        val isCompactPhone = viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH.value
        val compactActionRows = viewportWidthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
        val slots = resolve(placement)
        val edgePadding = 12f
        val hudBottomClearance = if (chatBarVisible) 70f else 16f
        val bottomY = viewportHeightDp - hudBottomClearance

        val chatBarBounds = if (chatBarVisible) {
            val chatWidth = (viewportWidthDp - 16f).coerceIn(0f, 680f)
            val chatLeft = (viewportWidthDp - chatWidth) * 0.5f
            HudRect(
                left = chatLeft,
                top = viewportHeightDp - 58f,
                right = chatLeft + chatWidth,
                bottom = viewportHeightDp - 6f,
            )
        } else {
            null
        }

        val joystickDiameter = if (isCompactPhone) 112f else 136f
        val (padWidth, padHeight) = when {
            slots.autoHideWhenIdle && !movementPadRevealed -> 48f to 48f

            useDpad -> 152f to 208f

            // 3x48 + 2x4 wide; 48 toggle + 8 gap + 152 d-pad tall
            else -> joystickDiameter to (48f + 8f + joystickDiameter)
        }

        // Opposing action cluster width & height
        val (actionWidth, actionHeight) = if (compactActionRows) {
            // Narrow phone (< 430dp): max 2 chips per row (<= 166dp wide) and worn-HUD scale/pan collapsed behind Adjust HUD
            var rows = 1 // [Cam, Fly]
            if ((!isSeated && !isFlying) || hasWornHud) rows++ // [Sit, HUD]
            if (!isSeated) rows++ // [Jump/Up, Crouch/Down]
            if (hasWornHud) {
                rows++ // [Adjust HUD]
                if (hudAdjustActive) {
                    rows += 2 // compact 2x2 scale/pan/reset rows
                }
            }
            val maxRowWidth = when {
                hasWornHud && hudAdjustActive -> 166f

                !isSeated -> 158f

                // Jump + Crouch
                hasWornHud -> 162f

                // Cam + Fly / HUD
                else -> 156f // Cam + Fly
            }
            maxRowWidth to (rows * 48f + (rows - 1).coerceAtLeast(0) * 6f)
        } else {
            // Wide viewport (>= 430dp): single row of Cam/Sit/Fly/HUD
            var rows = 1
            if (!isSeated) rows++
            if (hasWornHud) rows++
            val wideWidth = when {
                hasWornHud -> 312f
                !isSeated && !isFlying -> 228f
                else -> 160f
            }
            wideWidth to (rows * 48f + (rows - 1).coerceAtLeast(0) * 6f)
        }

        val movementPadBounds = if (slots.movementPadHorizontalAlignment == Alignment.Start) {
            HudRect(
                left = edgePadding,
                top = bottomY - padHeight,
                right = edgePadding + padWidth,
                bottom = bottomY,
            )
        } else {
            HudRect(
                left = viewportWidthDp - edgePadding - padWidth,
                top = bottomY - padHeight,
                right = viewportWidthDp - edgePadding,
                bottom = bottomY,
            )
        }

        val actionClusterBounds = if (slots.camFlyHorizontalAlignment == Alignment.End) {
            HudRect(
                left = viewportWidthDp - edgePadding - actionWidth,
                top = bottomY - actionHeight,
                right = viewportWidthDp - edgePadding,
                bottom = bottomY,
            )
        } else {
            HudRect(
                left = edgePadding,
                top = bottomY - actionHeight,
                right = edgePadding + actionWidth,
                bottom = bottomY,
            )
        }

        val standBottomPadding = computeBottomCenterBandBottomPadding(
            hudBottomClearance = hudBottomClearance.dp,
            measuredMovementPadHeight = padHeight.dp,
            measuredActionClusterHeight = actionHeight.dp,
            isCompactPhone = isCompactPhone,
            bottomClustersVisible = true,
        ).value

        val standButtonBounds = if (isSeated) {
            val standWidth = 128f
            val standHeight = 48f
            val standLeft = (viewportWidthDp - standWidth) * 0.5f
            val standBottom = viewportHeightDp - standBottomPadding
            HudRect(
                left = standLeft,
                top = standBottom - standHeight,
                right = standLeft + standWidth,
                bottom = standBottom,
            )
        } else {
            null
        }

        return WorldHudBottomLayoutGeometry(
            movementPadBounds = movementPadBounds,
            actionClusterBounds = actionClusterBounds,
            standButtonBounds = standButtonBounds,
            chatBarBounds = chatBarBounds,
            standButtonBottomPaddingDp = standBottomPadding,
            compactActionRows = compactActionRows,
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

/**
 * Three-detent vertical sizing model for the unified non-modal docked viewport host on [WorldScreen].
 */
internal enum class DockedViewportDetent {
    /** Collapsed to header-only peek bar so almost the entire 3D viewport is unobstructed. */
    PEEK,

    /** Compact docked height (~36% of viewport height) for live tweaking while orbiting the 3D scene. */
    COMPACT,

    /** Expanded docked height (~56% of viewport height) for deeper editing without covering the upper viewport. */
    EXPANDED,
}

/**
 * Pure, JVM-testable detent math for the interactive vertical drag handle on the unified
 * docked viewport host.
 */
internal object DockedViewportDetentMath {
    const val COMPACT_HEIGHT_FRACTION: Float = 0.36f
    const val EXPANDED_HEIGHT_FRACTION: Float = 0.56f
    const val DEFAULT_PEEK_HEIGHT_DP: Float = 112f
    const val MIN_COMPACT_HEIGHT_DP: Float = 180f
    const val MIN_EXPANDED_HEIGHT_DP: Float = 240f
    const val FLING_VELOCITY_THRESHOLD_PX_PER_SEC: Float = 600f

    fun heightForDetent(
        detent: DockedViewportDetent,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): Dp {
        val safePeek = peekHeight.coerceAtLeast(72.dp)
        val expanded = if (viewportHeight > 0.dp) {
            (viewportHeight * EXPANDED_HEIGHT_FRACTION).coerceAtLeast(MIN_EXPANDED_HEIGHT_DP.dp)
        } else {
            420.dp
        }
        val compact = if (viewportHeight > 0.dp) {
            (viewportHeight * COMPACT_HEIGHT_FRACTION)
                .coerceAtLeast(MIN_COMPACT_HEIGHT_DP.dp)
                .coerceAtMost(expanded)
        } else {
            280.dp
        }
        return when (detent) {
            DockedViewportDetent.PEEK -> safePeek.coerceAtMost(compact)
            DockedViewportDetent.COMPACT -> compact
            DockedViewportDetent.EXPANDED -> expanded
        }
    }

    /**
     * Snaps a vertical drag/fling to the target [DockedViewportDetent].
     *
     * Negative [velocityPxPerSec] means dragging upward (expanding the panel);
     * positive [velocityPxPerSec] means dragging downward (collapsing the panel).
     */
    fun resolveSnapDetent(
        currentHeight: Dp,
        velocityPxPerSec: Float,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): DockedViewportDetent {
        val peekH = heightForDetent(DockedViewportDetent.PEEK, viewportHeight, peekHeight).value
        val compactH = heightForDetent(DockedViewportDetent.COMPACT, viewportHeight, peekHeight).value
        val expandedH = heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight, peekHeight).value
        val h = currentHeight.value

        if (velocityPxPerSec <= -FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h < (peekH + compactH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.EXPANDED
            }
        }
        if (velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h > (compactH + expandedH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.PEEK
            }
        }

        val peekMid = (peekH + compactH) * 0.5f
        val compactMid = (compactH + expandedH) * 0.5f
        return when {
            h < peekMid -> DockedViewportDetent.PEEK
            h < compactMid -> DockedViewportDetent.COMPACT
            else -> DockedViewportDetent.EXPANDED
        }
    }

    fun nextCycleDetent(current: DockedViewportDetent): DockedViewportDetent = when (current) {
        DockedViewportDetent.EXPANDED -> DockedViewportDetent.COMPACT
        DockedViewportDetent.COMPACT -> DockedViewportDetent.PEEK
        DockedViewportDetent.PEEK -> DockedViewportDetent.EXPANDED
    }

    fun togglePeek(
        current: DockedViewportDetent,
        lastNonPeekDetent: DockedViewportDetent,
    ): DockedViewportDetent = if (current == DockedViewportDetent.PEEK) {
        if (lastNonPeekDetent == DockedViewportDetent.PEEK) {
            DockedViewportDetent.EXPANDED
        } else {
            lastNonPeekDetent
        }
    } else {
        DockedViewportDetent.PEEK
    }
}

/**
 * Computes a viewport-proportional max-height cap for [WorldActionSheet] so long object/avatar
 * action lists scroll internally without obscuring the upper 3D scene.
 */
internal fun computeWorldActionSheetMaxHeight(windowHeight: Dp): Dp = if (windowHeight > 0.dp) {
    (windowHeight * DockedViewportDetentMath.EXPANDED_HEIGHT_FRACTION)
        .coerceAtLeast(DockedViewportDetentMath.MIN_EXPANDED_HEIGHT_DP.dp)
} else {
    420.dp
}
