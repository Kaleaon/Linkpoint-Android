package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Resolved height, width, and edge padding bounds for [WorldHudSideToolbarDockRail] inside a
 * hinge-safe [WorldHudToolbarDockSlot].
 */
data class WorldSideToolbarDockRailBounds(
    val maxRailHeightDp: Dp,
    val maxRailWidthDp: Dp,
    val bottomPaddingDp: Dp,
    val rightEndPaddingDp: Dp,
)

/**
 * Pure, JVM-testable visibility guard for `WorldSideToolbarDockRails`.
 *
 * Suppresses side toolbar dock rails whenever Zen mode, an active object pick, one-handed HUD
 * mode, 2D HUD layout editing, AR camera passthrough, any modal/blocking overlay, or a docked
 * viewport tool/camera host is active so scrollable side rails never cover overlays or intercept
 * edge drags.
 */
fun shouldShowWorldSideToolbarDockRails(
    zenMode: Boolean,
    hasSelectedPick: Boolean,
    isOneHandedActive: Boolean,
    hud2dEditLayoutMode: Boolean,
    showArPassthroughHud: Boolean,
    anyOverlayOpen: Boolean,
    dockedViewportHostActive: Boolean,
): Boolean = !zenMode &&
    !hasSelectedPick &&
    !isOneHandedActive &&
    !hud2dEditLayoutMode &&
    !showArPassthroughHud &&
    !anyOverlayOpen &&
    !dockedViewportHostActive

/**
 * Pure, JVM-testable resolver combining standard HUD bottom clearance, extra HUD bottom inset, and
 * any unconsumed IME bottom inset so side toolbar rails stay above the soft keyboard on flat and
 * book postures.
 */
fun computeWorldSideToolbarDockRailBottomClearanceDp(
    hudBottomClearanceDp: Dp,
    extraHudPadBottomDp: Dp,
    unconsumedHudImeBottomInsetDp: Dp,
): Dp = maxOf(hudBottomClearanceDp.coerceAtLeast(0.dp), extraHudPadBottomDp.coerceAtLeast(0.dp)) +
    unconsumedHudImeBottomInsetDp.coerceAtLeast(0.dp)

/**
 * Pure, JVM-testable resolver computing side toolbar rail bounds from active pane metrics across
 * `FLAT`, `BOOK`, and `TABLETOP` postures.
 *
 * - In `TABLETOP` posture, rails anchor to the upper pane above the horizontal hinge, so lower-pane
 *   [bottomClearanceDp] is replaced with [tabletopBottomMarginDp] and subtracted from
 *   [paneHeightDp] alongside [topClearanceDp].
 * - In `BOOK` posture, [maxRailWidthDp] scales from `paneWidthDp * 0.34f` (instead of full viewport
 *   width) and [rightEndPaddingDp] ignores [trailingDrawerClearanceDp] so docked drawer clearance
 *   does not push the trailing rail across the vertical hinge, while clamping [extraEndClearanceDp]
 *   within the trailing pane to keep at least [HUD_MIN_TOUCH_TARGET] width.
 * - In `FLAT` (unconstrained) posture, preserves full-viewport sizing and clearances verbatim.
 */
fun computeWorldSideToolbarDockRailBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    paneWidthDp: Dp,
    paneHeightDp: Dp,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
    topClearanceDp: Dp,
    bottomClearanceDp: Dp,
    edgePaddingDp: Dp,
    trailingDrawerClearanceDp: Dp,
    tabletopBottomMarginDp: Dp = HUD_SLOT_VERTICAL_GUTTER,
    extraEndClearanceDp: Dp = 0.dp,
): WorldSideToolbarDockRailBounds {
    val isTabletopConstrained = isConstrained && postureKind == DevicePostureKind.TABLETOP
    val isBookConstrained = isConstrained && postureKind == DevicePostureKind.BOOK

    val effectiveBottomPadding = if (isTabletopConstrained) {
        tabletopBottomMarginDp.coerceAtLeast(0.dp)
    } else {
        bottomClearanceDp
    }
    val effectiveHeight = if (isConstrained) {
        (paneHeightDp - topClearanceDp - effectiveBottomPadding).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    } else {
        (viewportHeightDp - topClearanceDp - bottomClearanceDp).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
    val sanitizedExtraEndClearance = extraEndClearanceDp.coerceAtLeast(0.dp)
    val effectiveRightEndPadding = if (isBookConstrained) {
        val maxBookEndPadding = (paneWidthDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(edgePaddingDp)
        maxOf(edgePaddingDp, sanitizedExtraEndClearance).coerceAtMost(maxBookEndPadding)
    } else {
        maxOf(edgePaddingDp, trailingDrawerClearanceDp, sanitizedExtraEndClearance)
    }
    val effectiveMaxRailWidth = if (isBookConstrained) {
        val availableBookPaneWidth = (paneWidthDp - effectiveRightEndPadding).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        minOf(paneWidthDp * 0.34f, availableBookPaneWidth).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    } else {
        (viewportWidthDp * 0.34f).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
    return WorldSideToolbarDockRailBounds(
        maxRailHeightDp = effectiveHeight,
        maxRailWidthDp = effectiveMaxRailWidth,
        bottomPaddingDp = effectiveBottomPadding,
        rightEndPaddingDp = effectiveRightEndPadding,
    )
}

/**
 * Pure, JVM-testable resolver for [DesktopCameraHudTaskbarToggle] end padding inside its
 * [HingeSafeOverlayFrame].
 *
 * When constrained in `BOOK` posture, returns `HUD_BOTTOM_CLUSTER_EDGE_PADDING +
 * extraHorizontalInsetDp` so [trailingDrawerClearance] baked into [placementEndPaddingDp] never
 * pushes the toggle across the vertical book hinge. On `FLAT` and `TABLETOP` postures, preserves
 * [placementEndPaddingDp] verbatim.
 */
fun computeDesktopCameraTaskbarToggleEndPaddingDp(
    placementEndPaddingDp: Dp,
    extraHorizontalInsetDp: Dp,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
): Dp = if (isConstrained && postureKind == DevicePostureKind.BOOK) {
    HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHorizontalInsetDp
} else {
    placementEndPaddingDp
}
