package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.ui.unit.IntOffset
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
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
    var hudScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
    var onAction: (DesktopCameraHudAction) -> Unit = {}
    var onClose: () -> Unit = {}
    var onSizeMeasured: (widthPx: Int, heightPx: Int) -> Unit = { _, _ -> }

    fun clear() {
        visible = false
        placement = null
        resolvedBounds = null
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
    val resolvedBounds = bridge.resolvedBounds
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
                end = placement.panelEndPaddingDp,
                bottom = placement.panelBottomPaddingDp,
            )
    }
    DesktopCameraHud(
        camMode = bridge.camMode,
        onAction = { action -> bridge.onAction(action) },
        onClose = { bridge.onClose() },
        modifier = hudModifier,
        maxWidthDp = placement.maxPanelWidthDp,
        hudScale = bridge.hudScale,
        onSizeMeasured = { widthPx, heightPx ->
            bridge.onSizeMeasured(widthPx, heightPx)
        },
    )
}
