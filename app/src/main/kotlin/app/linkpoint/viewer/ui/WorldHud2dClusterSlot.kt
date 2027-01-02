package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics

/**
 * Resolved hinge-safe framing policy for a 2D World HUD cluster across `BOOK` and `TABLETOP`
 * foldable postures.
 */
internal data class WorldHudClusterHingePolicy(
    val verticalAnchor: HingeSafeOverlayVerticalAnchor,
    val horizontalAnchor: HingeSafeOverlayHorizontalAnchor,
    val defaultPaneTestTag: String,
)

private fun isStartAligned(alignment: Alignment): Boolean = alignment == Alignment.TopStart ||
    alignment == Alignment.CenterStart ||
    alignment == Alignment.BottomStart ||
    (alignment as? BiasAlignment)?.horizontalBias?.let { it < 0f } == true

/**
 * Pure, JVM-testable policy mapping each [Hud2dClusterId] and its [defaultAlignment] to the
 * vertical (`TABLETOP`) and horizontal (`BOOK`) hinge-safe overlay anchors.
 *
 * - Top clusters ([Hud2dClusterId.TOP_ESSENTIALS], [Hud2dClusterId.PERF_LAG],
 *   [Hud2dClusterId.MINIMAP], [Hud2dClusterId.HOP_ITINERARY]) target the upper tabletop pane;
 *   bottom clusters target the lower tabletop pane.
 * - [Hud2dClusterId.TOP_ESSENTIALS], [Hud2dClusterId.PERF_LAG], and start-aligned
 *   [Hud2dClusterId.MOVEMENT_PAD] or [Hud2dClusterId.ACTION_CLUSTER] target the leading book pane;
 *   end-aligned and centered clusters target the trailing book pane.
 */
internal fun resolveWorldHudClusterHingePolicy(
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
): WorldHudClusterHingePolicy {
    val verticalAnchor = when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS,
        Hud2dClusterId.PERF_LAG,
        Hud2dClusterId.MINIMAP,
        Hud2dClusterId.HOP_ITINERARY,
        -> HingeSafeOverlayVerticalAnchor.TOP

        Hud2dClusterId.MOVEMENT_PAD,
        Hud2dClusterId.ACTION_CLUSTER,
        Hud2dClusterId.CHAT_BAR,
        Hud2dClusterId.DESKTOP_CAMERA_HUD,
        Hud2dClusterId.MACRO_STRIP,
        Hud2dClusterId.VOICE_CAPTIONS,
        -> HingeSafeOverlayVerticalAnchor.BOTTOM
    }
    val horizontalAnchor = when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS,
        Hud2dClusterId.PERF_LAG,
        -> HingeSafeOverlayHorizontalAnchor.LEADING

        Hud2dClusterId.MOVEMENT_PAD,
        Hud2dClusterId.ACTION_CLUSTER,
        -> if (isStartAligned(defaultAlignment)) {
            HingeSafeOverlayHorizontalAnchor.LEADING
        } else {
            HingeSafeOverlayHorizontalAnchor.TRAILING
        }

        Hud2dClusterId.MINIMAP,
        Hud2dClusterId.DESKTOP_CAMERA_HUD,
        Hud2dClusterId.HOP_ITINERARY,
        Hud2dClusterId.MACRO_STRIP,
        Hud2dClusterId.VOICE_CAPTIONS,
        Hud2dClusterId.CHAT_BAR,
        -> HingeSafeOverlayHorizontalAnchor.TRAILING
    }
    return WorldHudClusterHingePolicy(
        verticalAnchor = verticalAnchor,
        horizontalAnchor = horizontalAnchor,
        defaultPaneTestTag = "world_${clusterId.key}_hinge_pane",
    )
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).verticalAnchor,
    hingeSafeHorizontalAnchor: HingeSafeOverlayHorizontalAnchor = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).horizontalAnchor,
    hingePaneTestTag: String = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).defaultPaneTestTag,
    content: @Composable () -> Unit,
) {
    WorldHud2dClusterSlot(
        boxScope = boxScope,
        metrics = metrics,
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
        hingeSafeVerticalAnchor = hingeSafeVerticalAnchor,
        hingeSafeHorizontalAnchor = hingeSafeHorizontalAnchor,
        hingePaneTestTag = hingePaneTestTag,
        modifierProvider = { modifier },
        defaultModeModifierProvider = { defaultModeModifier },
        content = { _ -> content() },
    )
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).verticalAnchor,
    hingeSafeHorizontalAnchor: HingeSafeOverlayHorizontalAnchor = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).horizontalAnchor,
    hingePaneTestTag: String = resolveWorldHudClusterHingePolicy(
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
    ).defaultPaneTestTag,
    modifierProvider: @Composable (HingeSafeOverlayPaneMetrics) -> Modifier = { Modifier },
    defaultModeModifierProvider: @Composable (HingeSafeOverlayPaneMetrics) -> Modifier = { Modifier },
    content: @Composable (HingeSafeOverlayPaneMetrics) -> Unit,
) {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = metrics.maxWidth.value,
        viewportHeightDp = metrics.maxHeight.value,
    )
    val resolvedPlacement = metrics.resolved2dClusterPlacements[clusterId]
    DisposableEffect(clusterId) {
        onDispose {
            clearHud2dClusterSize(clusterId)
        }
    }

    with(boxScope) {
        HingeSafeOverlayFrame(
            verticalAnchor = hingeSafeVerticalAnchor,
            horizontalAnchor = hingeSafeHorizontalAnchor,
            paneContentAlignment = defaultAlignment,
            paneTestTag = hingePaneTestTag,
            modifier = Modifier.fillMaxSize(),
        ) { overlayMetrics ->
            val isConstrained = overlayMetrics.isConstrained
            val effectiveViewportWidthDp = if (isConstrained) {
                overlayMetrics.paneWidthDp
            } else {
                metrics.maxWidth
            }
            val effectiveViewportHeightDp = if (isConstrained) {
                overlayMetrics.paneHeightDp
            } else {
                metrics.maxHeight
            }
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
                sideToolbarStartClearanceDp = if (isConstrained) 0.dp else metrics.sideToolbarStartClearance,
                sideToolbarEndClearanceDp = if (isConstrained) 0.dp else metrics.sideToolbarEndClearance,
                resolvedBoundsOverride = if (isConstrained) null else resolvedPlacement?.bounds,
                resolvedSnappedPositionOverride = if (isConstrained) null else resolvedPlacement?.snappedPosition,
                dragPreviewContext = if (isConstrained) null else metrics.hud2dDragPreviewContext,
                suspendCustomPositions = metrics.isOneHandedActive || isConstrained,
                layoutOrientation = activeOrientation,
                onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(clusterId, wDp, hDp) },
                onCommitPosition = { id, pos -> host.setHud2dClusterPosition(id, pos, activeOrientation) },
                onResetClusterPosition = { id -> host.clearHud2dClusterPosition(id, activeOrientation) },
                onDragGuideChange = { active2dDragGuide = it },
                content = { content(overlayMetrics) },
            )
        }
    }
}

/**
 * Pure, JVM-testable hinge-safe framing policy for customizable Left, Right, and Bottom HUD
 * toolbar docks across `BOOK` and `TABLETOP` foldable postures.
 */
internal fun resolveWorldHudToolbarDockHingePolicy(
    edge: HudToolbarDockEdge,
): WorldHudClusterHingePolicy = when (edge) {
    HudToolbarDockEdge.LEFT -> WorldHudClusterHingePolicy(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
        defaultPaneTestTag = "world_toolbar_left_hinge_pane",
    )

    HudToolbarDockEdge.RIGHT -> WorldHudClusterHingePolicy(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        defaultPaneTestTag = "world_toolbar_right_hinge_pane",
    )

    HudToolbarDockEdge.BOTTOM -> WorldHudClusterHingePolicy(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        defaultPaneTestTag = "world_toolbar_bottom_hinge_pane",
    )
}

/**
 * Hinge-safe, orientation-aware slot for optional Left and Right customizable HUD toolbar dock
 * rails. Automatically suspends when [WorldHudLayoutMetrics.isOneHandedActive] is active on compact
 * portrait phones or while 2D HUD layout editing is active.
 */
@Composable
internal fun WorldScreenState.WorldHudToolbarDockSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    edge: HudToolbarDockEdge,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(HingeSafeOverlayPaneMetrics) -> Unit,
) {
    if (metrics.isOneHandedActive || hud2dEditLayoutMode) return
    val policy = resolveWorldHudToolbarDockHingePolicy(edge)
    with(boxScope) {
        HingeSafeOverlayFrame(
            verticalAnchor = policy.verticalAnchor,
            horizontalAnchor = policy.horizontalAnchor,
            paneContentAlignment = defaultAlignment,
            paneTestTag = policy.defaultPaneTestTag,
            modifier = modifier.fillMaxSize(),
            content = content,
        )
    }
}
