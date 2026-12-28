package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame

/**
 * Returns true when an active docked World tool trailing drawer should be suppressed inside
 * Layer 1 (`worldViewport`) and rendered in [DesktopFloatersHost]'s dedicated Layer 3 overlay slot
 * above floating windows.
 */
internal fun shouldHoistDesktopDockedTool(
    hasOverlayBridge: Boolean,
    isDesktopFloatersActive: Boolean,
    dockedTrailingDrawerActive: Boolean,
    zenMode: Boolean = false,
): Boolean = hasOverlayBridge && isDesktopFloatersActive && dockedTrailingDrawerActive && !zenMode

/**
 * Resolved trailing drawer geometry published from [WorldDockedOverlayBand] to
 * [DesktopDockedToolOverlayBridge].
 */
@Immutable
data class DesktopDockedToolDrawerBounds(
    val topPaddingDp: Dp,
    val endPaddingDp: Dp,
    val bottomPaddingDp: Dp,
    val startPaddingDp: Dp,
    val widthDp: Dp,
    val maxHeightDp: Dp,
)

/**
 * Snapshot state bridge connecting [WorldScreen]'s `movableContentOf` docked World tool drawer
 * and resolved trailing bounds to [DesktopFloatersHost]'s hoisted `desktopDockedToolOverlay` slot.
 */
@Stable
class DesktopDockedToolOverlayBridge {
    var visible by mutableStateOf(false)
    var drawerBounds by mutableStateOf<DesktopDockedToolDrawerBounds?>(null)
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)

    fun clear() {
        visible = false
        drawerBounds = null
        content = null
    }
}

/**
 * Publishes [WorldScreen]'s active docked tool drawer composable and bounds into [bridge] when
 * hoisting is active, and clears the bridge when hoisting turns off or the world overlay leaves
 * composition.
 */
@Composable
internal fun SyncHoistedDesktopDockedToolBridge(
    bridge: DesktopDockedToolOverlayBridge?,
    hoistActive: Boolean,
    drawerBounds: DesktopDockedToolDrawerBounds?,
    content: (@Composable () -> Unit)?,
) {
    if (bridge == null) return
    SideEffect {
        if (hoistActive && drawerBounds != null && content != null) {
            if (bridge.drawerBounds != drawerBounds) {
                bridge.drawerBounds = drawerBounds
            }
            if (bridge.content !== content) {
                bridge.content = content
            }
            if (!bridge.visible) {
                bridge.visible = true
            }
        } else if (bridge.visible || bridge.drawerBounds != null || bridge.content != null) {
            bridge.clear()
        }
    }
    DisposableEffect(bridge) {
        onDispose {
            bridge.clear()
        }
    }
}

/**
 * Renders the hoisted docked World tool drawer inside [DesktopFloatersHost]'s Layer 3 overlay
 * above `desktop_floaters_safe_overlay` and below [DesktopModalOverlayDialog].
 */
@Composable
internal fun BoxScope.HoistedDesktopDockedToolOverlay(
    bridge: DesktopDockedToolOverlayBridge,
) {
    val bounds = bridge.drawerBounds
    val content = bridge.content
    if (!bridge.visible || bounds == null || content == null) return
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        paneContentAlignment = Alignment.TopEnd,
        paneTestTag = "world_docked_trailing_drawer_hinge_pane",
        modifier = Modifier.fillMaxSize(),
    ) { overlayMetrics ->
        val horizontalEdge = bounds.endPaddingDp
        val bottomMargin = bounds.bottomPaddingDp
        val drawerWidthDp = if (
            overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.BOOK
        ) {
            minOf(
                bounds.widthDp,
                (overlayMetrics.paneWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp),
            )
        } else {
            bounds.widthDp
        }
        val drawerTopClearanceDp = if (
            overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
        ) {
            minOf(bounds.topPaddingDp, HUD_DOCKED_SIDE_DRAWER_MARGIN)
        } else {
            bounds.topPaddingDp
        }
        val drawerMaxHeightDp = if (
            overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
        ) {
            minOf(
                bounds.maxHeightDp,
                (overlayMetrics.paneHeightDp - drawerTopClearanceDp - bottomMargin).coerceAtLeast(0.dp),
            )
        } else {
            bounds.maxHeightDp
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(
                    top = drawerTopClearanceDp,
                    end = horizontalEdge,
                    bottom = bottomMargin,
                    start = bounds.startPaddingDp,
                )
                .width(drawerWidthDp)
                .heightIn(max = drawerMaxHeightDp)
                .consumeUnconsumedOverlayPointerEvents()
                .testTag("world_docked_trailing_drawer_slot"),
            contentAlignment = Alignment.TopEnd,
        ) {
            content()
        }
    }
}
