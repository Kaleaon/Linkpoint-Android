package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

@Composable
internal fun WorldScreenState.WorldHudMinimapClusterBox(
    showMinimap: Boolean,
    minimapTopClearance: Dp,
    extraHudPadH: Dp,
    compact: Boolean,
    widthOverride: Dp,
    canvasSizeOverride: Dp,
    collapsedToPill: Boolean,
    maxHeightDp: Dp,
    showHintLine: Boolean,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    Box {
        WorldMinimapHud(
            host = host,
            miniMapState = miniMapState,
            cameraYawFlow = renderer.cameraRig.yawFlow,
            rlvaEnabled = rlvaEnabled,
            showMinimap = showMinimap,
            topClearance = minimapTopClearance,
            endPadding = 10.dp + extraHudPadH,
            useExternalPlacement = true,
            compact = compact,
            widthOverride = widthOverride,
            canvasSizeOverride = canvasSizeOverride,
            collapsedToPill = collapsedToPill,
            maxHeightDp = maxHeightDp,
            showHintLine = showHintLine,
            minimapScale = minimapScale,
            minimapRestoreFocusRequester = toolsMenuTriggerFocusRequester,
            onOpenAboutLand = {
                host.setAboutLandTargetParcel(null)
                onOpenMoreDestination("PARCEL")
            },
            onOpenAboutLandForInspectedParcel = { inspectedParcel ->
                host.setAboutLandTargetParcel(inspectedParcel)
                onOpenMoreDestination("PARCEL")
            },
            onOpenWorldMap = onOpenWorldMap,
            onSelectPin = { pin -> openInspectSpatialPin(pin.id) },
            onLongPressDropPin = { x, y ->
                val liveZ = host.session.agentPosition.value?.z ?: 25f
                openDropSpatialPinAt(x = x, y = y, z = liveZ)
            },
        )
    }
}
