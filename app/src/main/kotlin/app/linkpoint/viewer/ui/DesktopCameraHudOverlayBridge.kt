package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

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
 * Snapshot state bridge connecting [WorldScreen]'s live `CameraRig`, placement metrics, and focus
 * handlers to [DesktopFloatersHost]'s hoisted `desktopCameraHudOverlay` slot.
 */
@Stable
class DesktopCameraHudOverlayBridge {
    var visible by mutableStateOf(false)
    var camMode by mutableStateOf(CameraMode.ORBIT)
    var placement by mutableStateOf<DesktopCameraHudPlacement?>(null)
    var hudScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
    var onAction: (DesktopCameraHudAction) -> Unit = {}
    var onClose: () -> Unit = {}
    var onSizeMeasured: (widthPx: Int, heightPx: Int) -> Unit = { _, _ -> }

    fun clear() {
        visible = false
        placement = null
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
    DesktopCameraHud(
        camMode = bridge.camMode,
        onAction = { action -> bridge.onAction(action) },
        onClose = { bridge.onClose() },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(
                end = placement.panelEndPaddingDp,
                bottom = placement.panelBottomPaddingDp,
            ),
        maxWidthDp = placement.maxPanelWidthDp,
        hudScale = bridge.hudScale,
        onSizeMeasured = { widthPx, heightPx ->
            bridge.onSizeMeasured(widthPx, heightPx)
        },
    )
}
