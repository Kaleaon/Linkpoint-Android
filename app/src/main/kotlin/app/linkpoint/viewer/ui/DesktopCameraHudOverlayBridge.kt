package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import kotlin.math.roundToInt

/**
 * Returns true when [DesktopCameraHud] should be suppressed inside `worldViewport` and rendered in
 * [DesktopFloatersHost]'s dedicated overlay slot above floating windows.
 */
internal fun shouldHoistDesktopCameraHud(
    hasOverlayBridge: Boolean,
    isDesktopFloatersActive: Boolean,
    hud2dEditLayoutMode: Boolean,
): Boolean = hasOverlayBridge && isDesktopFloatersActive && !hud2dEditLayoutMode

/**
 * Resolves the custom 2D cluster bounds for the hoisted [DesktopCameraHud], returning `null` when
 * no custom position is saved or custom positions are suspended (e.g. one-handed mode or
 * constrained foldable posture).
 */
internal fun resolveHoistedDesktopCameraHudBounds(
    resolvedBounds: HudRect?,
    hasCustomPosition: Boolean,
    suspendCustomPositions: Boolean,
): HudRect? = if (!suspendCustomPositions && hasCustomPosition) resolvedBounds else null

/**
 * Snapshot state bridge connecting [WorldScreen]'s live `CameraRig`, placement metrics, and focus
 * handlers to [DesktopFloatersHost]'s hoisted `desktopCameraHudOverlay` slot.
 */
@Stable
class DesktopCameraHudOverlayBridge {
    var visible by mutableStateOf(false)
    var camMode by mutableStateOf(CameraMode.ORBIT)
    var placement by mutableStateOf<DesktopCameraHudPlacement?>(null)
    var resolvedBounds by mutableStateOf<HudRect?>(null)
    var extraHudPadH by mutableStateOf(0.dp)
    var hudScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
    var onAction: (DesktopCameraHudAction) -> Unit = {}
    var onClose: () -> Unit = {}
    var onSizeMeasured: (widthPx: Int, heightPx: Int) -> Unit = { _, _ -> }

    fun clear() {
        visible = false
        placement = null
        resolvedBounds = null
        extraHudPadH = 0.dp
    }
}

/**
 * Publishes [WorldScreen]'s active camera HUD state into [bridge] when hoisting is active, and
 * clears the bridge when hoisting turns off or the world overlay leaves composition.
 */
@Composable
internal fun SyncHoistedDesktopCameraHudBridge(
    bridge: DesktopCameraHudOverlayBridge?,
    hoistActive: Boolean,
    visible: Boolean,
    camMode: CameraMode,
    placement: DesktopCameraHudPlacement?,
    resolvedBounds: HudRect? = null,
    extraHudPadH: Dp = 0.dp,
    hudScale: Float,
    onAction: (DesktopCameraHudAction) -> Unit,
    onClose: () -> Unit,
    onSizeMeasured: (widthPx: Int, heightPx: Int) -> Unit,
) {
    if (bridge == null) return
    SideEffect {
        if (hoistActive && visible && placement != null) {
            bridge.camMode = camMode
            bridge.placement = placement
            bridge.resolvedBounds = resolvedBounds
            bridge.extraHudPadH = extraHudPadH
            bridge.hudScale = hudScale
            bridge.onAction = onAction
            bridge.onClose = onClose
            bridge.onSizeMeasured = onSizeMeasured
            bridge.visible = true
        } else {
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
 * Renders the hoisted [DesktopCameraHud] inside [DesktopFloatersHost]'s dedicated overlay layer
 * above `desktop_floaters_safe_overlay` and below [DesktopModalOverlayDialog].
 */
@Composable
internal fun BoxScope.HoistedDesktopCameraHudOverlay(
    bridge: DesktopCameraHudOverlayBridge,
) {
    val placement = bridge.placement
    if (!bridge.visible || placement == null) return
    val density = LocalDensity.current
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        paneContentAlignment = Alignment.BottomEnd,
        paneTestTag = "world_${Hud2dClusterId.DESKTOP_CAMERA_HUD.key}_hinge_pane",
        modifier = Modifier.fillMaxSize(),
    ) { overlayMetrics ->
        val resolvedBounds = if (overlayMetrics.isConstrained) null else bridge.resolvedBounds
        val isBookConstrained = overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.BOOK
        val isTabletopConstrained = overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
        val effectiveStartPadding = if (isBookConstrained) {
            HUD_BOTTOM_CLUSTER_EDGE_PADDING + bridge.extraHudPadH
        } else {
            0.dp
        }
        val effectiveEndPadding = if (isBookConstrained) {
            HUD_BOTTOM_CLUSTER_EDGE_PADDING + bridge.extraHudPadH
        } else {
            placement.panelEndPaddingDp
        }
        val effectiveBottomPadding = if (isTabletopConstrained) {
            placement.panelBottomPaddingDp.coerceAtMost(
                (overlayMetrics.paneHeightDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(0.dp),
            )
        } else {
            placement.panelBottomPaddingDp
        }
        val effectiveMaxWidthDp = if (overlayMetrics.isConstrained) {
            minOf(
                placement.maxPanelWidthDp,
                (overlayMetrics.paneWidthDp - effectiveStartPadding - effectiveEndPadding).coerceAtLeast(0.dp),
            )
        } else {
            placement.maxPanelWidthDp
        }
        val hudModifier = if (resolvedBounds != null) {
            // Solver coordinates are physical viewport coordinates, matching Hud2dClusterSlotBox.
            Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset {
                    IntOffset(
                        x = (resolvedBounds.left * density.density).roundToInt(),
                        y = (resolvedBounds.top * density.density).roundToInt(),
                    )
                }
        } else {
            Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    start = effectiveStartPadding,
                    end = effectiveEndPadding,
                    bottom = effectiveBottomPadding,
                )
        }
        DesktopCameraHud(
            camMode = bridge.camMode,
            onAction = { action -> bridge.onAction(action) },
            onClose = { bridge.onClose() },
            modifier = hudModifier,
            maxWidthDp = effectiveMaxWidthDp,
            hudScale = bridge.hudScale,
            onSizeMeasured = { widthPx, heightPx ->
                bridge.onSizeMeasured(widthPx, heightPx)
            },
        )
    }
}
