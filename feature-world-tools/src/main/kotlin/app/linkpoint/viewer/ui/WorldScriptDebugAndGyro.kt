package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.sendScriptConsoleCommand
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.addLslChannelMacro
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.lslChannelMacros
import app.linkpoint.viewer.removeLslChannelMacro
import app.linkpoint.viewer.scriptDebugMirrorObjectChat
import app.linkpoint.viewer.setScriptDebugMirrorObjectChat
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.xr.GyroViewfinderState
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun WorldScriptDebugHudChip(
    host: ViewerHost,
    active: Boolean,
    onClick: () -> Unit,
    minHeight: Dp = HUD_MIN_TOUCH_TARGET,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val state by host.session.scriptDebugState.collectAsStateWithLifecycle()
    if (!active && state.entries.isEmpty()) return
    val lp = LocalLinkpoint.current
    val badgeCount = if (state.unreadCount > 0) state.unreadCount else state.entries.size
    val chipCd = stringResource(FeatureWorldToolsR.string.world_script_debug_hud_chip_cd, badgeCount)
    ThemedHudChip(
        label = badgeCount.toString(),
        icon = LinkpointIcons.System.BugReport,
        checked = active,
        active = state.unreadCount > 0,
        accent = lp.warn,
        // ui-audio-quiet: script debug chip toggles tool drawer which emits transition audio
        playInteractionSound = false,
        scale = scale,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET))
            .semantics { contentDescription = chipCd }
            .testTag("world_script_debug_chip"),
    )
}

@Composable
fun WorldScriptDebugSheetHost(
    host: ViewerHost,
    selectedObjectId: UUID?,
    onSelectObjectTab: (UUID?) -> Unit,
    onInspectSceneObject: (SimObject) -> Unit,
    onClose: () -> Unit,
    collapsedOverride: Boolean,
    onToggleCollapsedOverride: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by host.session.scriptDebugState.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val mirrorToLocalChat by host.scriptDebugMirrorToLocalChat.collectAsStateWithLifecycle()
    val mirrorObjectChat by host.scriptDebugMirrorObjectChat.collectAsStateWithLifecycle()
    val clearOnClose by host.scriptDebugClearOnClose.collectAsStateWithLifecycle()
    val macros by host.lslChannelMacros.collectAsStateWithLifecycle()

    LaunchedEffect(selectedObjectId, state.unreadCount) {
        if (state.unreadCount > 0) {
            host.session.markScriptDebugRead(selectedObjectId)
        }
    }

    ScriptDebugConsoleSheet(
        state = state,
        selectedObjectId = selectedObjectId,
        onSelectObjectTab = onSelectObjectTab,
        canInspectObject = { objectId -> host.session.scene.findByFullId(objectId) != null },
        onInspectObject = { objectId ->
            host.session.scene.findByFullId(objectId)?.let { obj ->
                onInspectSceneObject(obj)
            }
        },
        onMuteObject = { objectId, objectName ->
            val _ = runConnectedSessionAction(host.session) {
                host.session.muteEntity(objectId, objectName, isObject = true)
            }
        },
        onClearObject = { objectId ->
            host.session.clearScriptDebugObject(objectId)
        },
        onClearAll = {
            host.session.clearAllScriptDebug()
        },
        mirrorToLocalChat = mirrorToLocalChat,
        onToggleMirrorToLocalChat = host::setScriptDebugMirrorToLocalChat,
        mirrorObjectChatToLocalChat = mirrorObjectChat,
        onToggleMirrorObjectChatToLocalChat = host::setScriptDebugMirrorObjectChat,
        clearOnClose = clearOnClose,
        onToggleClearOnClose = host::setScriptDebugClearOnClose,
        macros = macros,
        onAddMacro = { label, channel, payload, chatType ->
            val _ = host.addLslChannelMacro(label, channel, payload, chatType)
        },
        onRemoveMacro = host::removeLslChannelMacro,
        onSendCommand = { channel, payload, chatType ->
            host.session.sendScriptConsoleCommand(channel = channel, text = payload, chatType = chatType)
        },
        canSendCommands = connectionState == ConnectionState.CONNECTED,
        onClose = {
            if (clearOnClose) {
                host.session.clearAllScriptDebug()
            }
            onClose()
        },
        embeddedInSheet = true,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        modifier = modifier,
    )
}

@Composable
fun GyroViewfinderLifecycleEffect(
    gyroViewfinder: HandheldGyroViewfinderController,
    cameraRig: CameraRig,
    isWorldResumed: Boolean,
    activeTool: ActiveWorldTool,
    gyroViewfinderState: GyroViewfinderState,
    cameraPassthroughActive: Boolean = false,
) {
    DisposableEffect(gyroViewfinder, cameraRig) {
        gyroViewfinder.onCameraDelta = { delta, applyRoll ->
            cameraRig.applyGyroViewfinderDelta(
                deltaYawRad = delta.deltaYawRad,
                deltaPitchRad = delta.deltaPitchRad,
                deltaRollDeg = delta.deltaRollDeg,
                applyRoll = applyRoll,
            )
        }
        onDispose {
            gyroViewfinder.stopTracking()
            gyroViewfinder.onCameraDelta = null
            cameraRig.endGyroViewfinder()
        }
    }
    DisposableEffect(
        gyroViewfinder,
        cameraRig,
        isWorldResumed,
        activeTool,
        gyroViewfinderState.enabled,
        gyroViewfinderState.locked,
        cameraPassthroughActive,
    ) {
        val phototoolsOpen = activeTool == ActiveWorldTool.PHOTOTOOLS
        val wantsGyro = (phototoolsOpen && gyroViewfinderState.enabled) || cameraPassthroughActive
        val canTrack = isWorldResumed && wantsGyro
        val locked = !cameraPassthroughActive && gyroViewfinderState.locked
        if (wantsGyro) {
            if (!cameraRig.gyroViewfinderActive) {
                cameraRig.beginGyroViewfinder()
            }
            if (canTrack && !locked) {
                gyroViewfinder.syncTracking(true)
            } else {
                gyroViewfinder.syncTracking(false)
            }
        } else {
            gyroViewfinder.syncTracking(false)
            cameraRig.endGyroViewfinder()
        }
        onDispose {}
    }
}

fun syncCameraRigForCreatedEngine(
    cameraRig: CameraRig,
    previousCameraRig: CameraRig?,
    sessionBodyYawRadians: Float,
) {
    if (previousCameraRig != null && previousCameraRig !== cameraRig) {
        cameraRig.copyFrom(previousCameraRig)
    } else if (previousCameraRig == null) {
        cameraRig.applyForcedAvatarYaw(CameraRig.wrapAngle(sessionBodyYawRadians))
    }
}
