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

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor? = null,
    hingePaneTestTag: String? = null,
    content: @Composable () -> Unit,
) {
    WorldHud2dClusterSlot(
        boxScope = boxScope,
        metrics = metrics,
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
        hingeSafeVerticalAnchor = hingeSafeVerticalAnchor,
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
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor?,
    hingePaneTestTag: String? = null,
    modifierProvider: @Composable (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    defaultModeModifierProvider: @Composable (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    content: @Composable (HingeSafeOverlayPaneMetrics?) -> Unit,
) {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = metrics.maxWidth.value,
        viewportHeightDp = metrics.maxHeight.value,
    )
    val resolvedPlacement = metrics.resolved2dClusterPlacements[clusterId]

    @Composable
    fun BoxScope.RenderSlot(overlayMetrics: HingeSafeOverlayPaneMetrics?) {
        val isConstrained = overlayMetrics?.isConstrained == true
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

    if (hingeSafeVerticalAnchor != null) {
        with(boxScope) {
            HingeSafeOverlayFrame(
                verticalAnchor = hingeSafeVerticalAnchor,
                paneContentAlignment = defaultAlignment,
                paneTestTag = hingePaneTestTag,
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                RenderSlot(overlayMetrics)
            }
        }
    } else {
        with(boxScope) {
            RenderSlot(overlayMetrics = null)
        }
    }
}
