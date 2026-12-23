package app.linkpoint.viewer.ui.poser

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.LiveFacialOverride
import app.linkpoint.core.scene.VoiceLipSyncMapper
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.CameraPermissionReason
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.rememberCameraPermissionRequester
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.flow.drop

/**
 * Resolves a brief localized status notice resource when live camera puppeteering is paused or
 * blocked by mobile guardrails, or `null` when no user-facing notice is needed.
 */
@StringRes
fun resolveLiveFacePauseNoticeRes(reason: LiveFacePauseReason): Int? = when (reason) {
    LiveFacePauseReason.SEVERE_THERMAL -> R.string.world_live_face_paused_thermal

    LiveFacePauseReason.BATTERY_SAVER -> R.string.world_live_face_paused_battery

    LiveFacePauseReason.PRIVACY_SHIELD -> R.string.world_live_face_paused_privacy

    LiveFacePauseReason.CAMERA_PERMISSION_DENIED -> R.string.world_live_face_camera_denied

    LiveFacePauseReason.CAMERA_ERROR -> R.string.world_live_face_camera_error

    LiveFacePauseReason.LOW_MEMORY -> R.string.world_live_face_paused_low_memory

    LiveFacePauseReason.NONE,
    LiveFacePauseReason.FREEZE_FRAME,
    LiveFacePauseReason.BACKGROUNDED,
    LiveFacePauseReason.DISCONNECTED,
    -> null
}

/**
 * Bridges [LiveFacePuppeteerController], [VoiceLipSyncMapper], thermal/battery/Privacy Shield
 * guardrails, and [WorldRenderEngine] ephemeral facial overrides during live world play.
 *
 * Returns the live [LiveFacePuppeteerState] and a ready-to-bind HUD toggle callback that requests
 * `CAMERA` permission on demand.
 */
@Composable
fun rememberWorldLiveFacePuppeteerBinding(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    freezeFrameEnabled: Boolean,
    isLifecycleResumed: Boolean,
    connectionState: ConnectionState,
    snackbarHost: SnackbarHostState?,
): Pair<LiveFacePuppeteerState, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(context, lifecycleOwner, host) {
        LiveFacePuppeteerController(
            sessionFactory = CameraXLiveFaceSessionFactory(
                context = context,
                lifecycleOwner = lifecycleOwner,
                deviceTierProvider = { host.deviceTierState.value },
            ),
        )
    }
    val liveFaceState by controller.state.collectAsStateWithLifecycle()
    val liveFaceOverrides by controller.liveFaceOverrides.collectAsStateWithLifecycle()
    val voiceParticipants by host.session.voice.participants.collectAsStateWithLifecycle()
    val powerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.LIVE_FACE_PUPPETEERING,
    )

    LaunchedEffect(
        controller,
        powerTelemetry.powerState,
        privacyShield,
        freezeFrameEnabled,
        isLifecycleResumed,
        connectionState,
        deviceTier,
    ) {
        controller.updateConditions(
            LiveFaceGuardrailConditions(
                powerState = powerTelemetry.powerState,
                privacyShield = privacyShield,
                freezeFrameEnabled = freezeFrameEnabled,
                inForeground = isLifecycleResumed,
                sessionConnected = connectionState == ConnectionState.CONNECTED,
                deviceTier = deviceTier,
            ),
        )
    }

    LaunchedEffect(host, controller) {
        host.poserCaptureTrimEvent.drop(1).collect { event ->
            controller.onMemoryTrim(event.tier)
        }
    }

    LaunchedEffect(renderer, liveFaceOverrides, freezeFrameEnabled) {
        if (!freezeFrameEnabled) {
            renderer.selfLiveFaceOverrides = liveFaceOverrides
        }
    }

    LaunchedEffect(renderer, voiceParticipants, freezeFrameEnabled) {
        if (!freezeFrameEnabled) {
            renderer.voiceLipSyncOverrides = VoiceLipSyncMapper.mapParticipants(voiceParticipants)
        }
    }

    val pauseNoticeRes = resolveLiveFacePauseNoticeRes(liveFaceState.pauseReason)
    LaunchedEffect(pauseNoticeRes, snackbarHost) {
        val resId = pauseNoticeRes ?: return@LaunchedEffect
        val message = context.getString(resId)
        controller.clearPauseNotice()
        if (snackbarHost != null) {
            val _ = snackbarHost.showSnackbar(message)
        }
    }

    DisposableEffect(controller, renderer) {
        onDispose {
            controller.release()
            renderer.selfLiveFaceOverrides = LiveFacialOverride.EMPTY
            renderer.voiceLipSyncOverrides = emptyMap()
        }
    }

    val onToggle: () -> Unit = remember(controller, cameraPermissionRequester, liveFaceState.isStreaming) {
        {
            if (liveFaceState.isStreaming) {
                controller.setEnabled(false)
            } else {
                cameraPermissionRequester.request(
                    onGranted = { controller.setEnabled(true) },
                    onDenied = { controller.onCameraPermissionDenied() },
                )
            }
        }
    }

    return liveFaceState to onToggle
}

/**
 * World HUD toggle chip and active camera indicator for on-device live facial puppeteering.
 */
@Composable
fun LiveFaceHudChip(
    state: LiveFacePuppeteerState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 48.dp,
) {
    val cs = MaterialTheme.colorScheme
    val streaming = state.isStreaming
    val label = stringResource(
        if (streaming) {
            R.string.world_hud_live_face_on
        } else {
            R.string.world_hud_live_face
        },
    )
    val accessibilityLabel = stringResource(
        if (streaming) {
            R.string.world_hud_live_face_active_cd
        } else {
            R.string.world_hud_live_face_inactive_cd
        },
    )
    ThemedHudChip(
        label = label,
        icon = if (streaming) Icons.Filled.Videocam else Icons.Filled.Face,
        checked = streaming,
        active = streaming,
        accent = if (streaming) cs.error else cs.primary,
        playInteractionSound = false,
        onClick = onToggle,
        modifier = modifier
            .defaultMinSize(minHeight = minHeight.coerceAtLeast(48.dp))
            .semantics { contentDescription = accessibilityLabel }
            .testTag("world_live_face_chip"),
    )
}
