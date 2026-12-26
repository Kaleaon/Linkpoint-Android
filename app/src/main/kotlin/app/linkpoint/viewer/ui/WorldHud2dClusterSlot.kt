package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics

/**
 * Resolves the default [HingeSafeOverlayVerticalAnchor] for a 2D HUD cluster slot.
 *
 * Center-aligned clusters (`VOICE_CAPTIONS`, `MACRO_STRIP`, `HOP_ITINERARY`, `CHAT_BAR`, and any
 * future `TopCenter`/`BottomCenter` slot) receive shared [HingeSafeOverlayFrame] framing so they
 * never straddle vertical (`BOOK`) or horizontal (`TABLETOP`) hinges. Corner-aligned clusters return
 * `null` and keep their direct viewport placement untouched.
 */
internal fun resolveHud2dClusterHingeSafeAnchor(
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
): HingeSafeOverlayVerticalAnchor? = when (clusterId) {
    Hud2dClusterId.HOP_ITINERARY -> HingeSafeOverlayVerticalAnchor.TOP

    Hud2dClusterId.VOICE_CAPTIONS,
    Hud2dClusterId.MACRO_STRIP,
    Hud2dClusterId.CHAT_BAR,
    -> HingeSafeOverlayVerticalAnchor.BOTTOM

    else -> when (defaultAlignment) {
        Alignment.TopCenter -> HingeSafeOverlayVerticalAnchor.TOP
        Alignment.BottomCenter -> HingeSafeOverlayVerticalAnchor.BOTTOM
        else -> null
    }
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor? = resolveHud2dClusterHingeSafeAnchor(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ),
    hingeSafePaneTestTag: String? = null,
    content: @Composable () -> Unit,
) {
    WorldHud2dClusterSlot(
        boxScope = boxScope,
        metrics = metrics,
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
        modifierProvider = { modifier },
        defaultModeModifierProvider = { defaultModeModifier },
        hingeSafeVerticalAnchor = hingeSafeVerticalAnchor,
        hingeSafePaneTestTag = hingeSafePaneTestTag,
        content = { _ -> content() },
    )
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifierProvider: (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    defaultModeModifierProvider: (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor? = resolveHud2dClusterHingeSafeAnchor(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ),
    hingeSafePaneTestTag: String? = null,
    content: @Composable (HingeSafeOverlayPaneMetrics?) -> Unit,
) {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = metrics.maxWidth.value,
        viewportHeightDp = metrics.maxHeight.value,
    )
    val resolvedPlacement = metrics.resolved2dClusterPlacements[clusterId]
    if (hingeSafeVerticalAnchor != null) {
        with(boxScope) {
            HingeSafeOverlayFrame(
                verticalAnchor = hingeSafeVerticalAnchor,
                paneContentAlignment = defaultAlignment,
                paneTestTag = hingeSafePaneTestTag ?: "world_${clusterId.key}_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val isConstrained = overlayMetrics.isConstrained
                val effectiveViewportWidthDp = if (isConstrained) overlayMetrics.paneWidthDp else metrics.maxWidth
                val effectiveViewportHeightDp = if (isConstrained) overlayMetrics.paneHeightDp else metrics.maxHeight
                val effectiveTrailingClearance = if (
                    isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                ) {
                    0.dp
                } else {
                    metrics.trailingDrawerClearance
                }
                Hud2dClusterSlotBox(
                    clusterId = clusterId,
                    editMode = hud2dEditLayoutMode && !isConstrained,
                    viewportWidthDp = effectiveViewportWidthDp,
                    viewportHeightDp = effectiveViewportHeightDp,
                    layoutSettings = hudOverlayLayout,
                    thumbstickPlacement = thumbstickPlacement,
                    protectedTopEndBounds = metrics.protectedTopEndBounds,
                    defaultAlignment = defaultAlignment,
                    modifier = modifierProvider(overlayMetrics),
                    defaultModeModifier = defaultModeModifierProvider(overlayMetrics),
                    trailingDrawerClearanceDp = effectiveTrailingClearance,
                    imeBottomInsetDp = metrics.imeBottomInsetDp,
                    resolvedBoundsOverride = if (isConstrained) null else resolvedPlacement?.bounds,
                    resolvedSnappedPositionOverride = if (isConstrained) null else resolvedPlacement?.snappedPosition,
                    dragPreviewContext = if (isConstrained) null else metrics.hud2dDragPreviewContext,
                    suspendCustomPositions = metrics.isOneHandedActive || isConstrained,
                    layoutOrientation = activeOrientation,
                    onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(clusterId, wDp, hDp) },
                    onCommitPosition = { id, pos -> host.setHud2dClusterPosition(id, pos, activeOrientation) },
                    onResetClusterPosition = { id -> host.clearHud2dClusterPosition(id, activeOrientation) },
                    onDragGuideChange = { active2dDragGuide = it },
                ) {
                    content(overlayMetrics)
                }
            }
        }
    } else {
        with(boxScope) {
            Hud2dClusterSlotBox(
                clusterId = clusterId,
                editMode = hud2dEditLayoutMode,
                viewportWidthDp = metrics.maxWidth,
                viewportHeightDp = metrics.maxHeight,
                layoutSettings = hudOverlayLayout,
                thumbstickPlacement = thumbstickPlacement,
                protectedTopEndBounds = metrics.protectedTopEndBounds,
                defaultAlignment = defaultAlignment,
                modifier = modifierProvider(null),
                defaultModeModifier = defaultModeModifierProvider(null),
                trailingDrawerClearanceDp = metrics.trailingDrawerClearance,
                imeBottomInsetDp = metrics.imeBottomInsetDp,
                resolvedBoundsOverride = resolvedPlacement?.bounds,
                resolvedSnappedPositionOverride = resolvedPlacement?.snappedPosition,
                dragPreviewContext = metrics.hud2dDragPreviewContext,
                suspendCustomPositions = metrics.isOneHandedActive,
                layoutOrientation = activeOrientation,
                onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(clusterId, wDp, hDp) },
                onCommitPosition = { id, pos -> host.setHud2dClusterPosition(id, pos, activeOrientation) },
                onResetClusterPosition = { id -> host.clearHud2dClusterPosition(id, activeOrientation) },
                onDragGuideChange = { active2dDragGuide = it },
            ) {
                content(null)
            }
        }
    }
}
