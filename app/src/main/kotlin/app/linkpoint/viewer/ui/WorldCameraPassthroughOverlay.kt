package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.ViewportVideoMediaStore

private val ArViewfinderAccentCyan = Color(0xFF8CEAFF)
private val ArViewfinderOnAccent = Color(0xFF002430)
private val ArViewfinderGlassFill = Color(0xA6141922)
private val ArViewfinderGlassBorder = Color(0x33FFFFFF)
private val ArViewfinderRecordRed = Color(0xFFFF4B4B)

internal enum class ArPassthroughShutterAction {
    STOP_RECORDING,
    IGNORE,
    START_RECORDING,
    CAPTURE_PHOTO,
}

internal fun resolveArPassthroughTopNotice(
    captureStatus: String?,
    fallbackNotice: String?,
): String? = captureStatus?.takeIf { it.isNotBlank() }
    ?: fallbackNotice?.takeIf { it.isNotBlank() }

internal fun resolveArPassthroughCaptureMode(
    currentMode: PhototoolsCaptureMode,
    requestedMode: PhototoolsCaptureMode,
    videoState: VideoRecordingSnapshot,
): PhototoolsCaptureMode = if (videoState.isRecording || videoState.isBusy) {
    currentMode
} else {
    requestedMode
}

internal fun resolveArPassthroughShutterAction(
    supportsViewportVideoRecording: Boolean,
    captureMode: PhototoolsCaptureMode,
    videoState: VideoRecordingSnapshot,
): ArPassthroughShutterAction = when {
    videoState.isRecording -> ArPassthroughShutterAction.STOP_RECORDING

    videoState.isBusy -> ArPassthroughShutterAction.IGNORE

    supportsViewportVideoRecording && captureMode == PhototoolsCaptureMode.VIDEO ->
        ArPassthroughShutterAction.START_RECORDING

    else -> ArPassthroughShutterAction.CAPTURE_PHOTO
}

/**
 * Full-screen mixed-reality camera viewfinder HUD for Camera Passthrough (both ARCore 6DoF and
 * CameraX 2D fallback). Matches the approved minimal top-bar + bottom pill deck + circular shutter
 * layout so the live camera feed and anchored avatar remain unobstructed.
 */
@Composable
internal fun WorldCameraPassthroughOverlay(
    state: CameraPassthroughState,
    notice: String?,
    captureMode: PhototoolsCaptureMode,
    videoRecordingSupported: Boolean,
    isVideoRecording: Boolean,
    isCapturingPhoto: Boolean,
    onExitPassthrough: () -> Unit,
    onResetAnchor: () -> Unit,
    onRecenter: () -> Unit,
    onToggleLiveLightMatch: () -> Unit,
    onToggleLens: () -> Unit,
    onOpenPhototools: () -> Unit,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
    onShutterClick: () -> Unit,
    modifier: Modifier = Modifier,
    captureStatus: String? = null,
    isVideoBusy: Boolean = false,
    videoElapsedMs: Long = 0L,
) {
    val statusTitle = resolveArPassthroughStatusTitle(state)
    val lensLabel = if (state.lens == CameraPassthroughLens.FRONT) {
        stringResource(R.string.world_phototools_passthrough_switch_camera_front)
    } else {
        stringResource(R.string.world_phototools_passthrough_switch_camera_rear)
    }
    val resetActionLabel = if (state.isArCoreActive) {
        stringResource(R.string.world_phototools_arcore_reset_anchor)
    } else {
        stringResource(R.string.world_phototools_passthrough_recenter)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_ar_passthrough_overlay"),
    ) {
        // Top scrim + navigation / tracking status / reset anchor bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x99000000), Color.Transparent),
                    ),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = onExitPassthrough,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("ar_passthrough_exit"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(R.string.world_phototools_arcore_exit_cd),
                        tint = Color.White,
                    )
                }

                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .testTag("ar_passthrough_status_title"),
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .audioClickable(
                            role = Role.Button,
                            onClick = if (state.isArCoreActive) onResetAnchor else onRecenter,
                        )
                        .padding(horizontal = 12.dp)
                        .testTag("ar_passthrough_reset_anchor"),
                ) {
                    Text(
                        text = resetActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = ArViewfinderAccentCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isVideoRecording) {
                Spacer(modifier = Modifier.height(6.dp))
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = ArViewfinderGlassFill,
                    border = LocalLinkpointLook.current.borderStroke(ArViewfinderRecordRed),
                    modifier = Modifier.testTag("ar_passthrough_recording_badge"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(ArViewfinderRecordRed),
                        )
                        Text(
                            text = ViewportVideoMediaStore.formatDurationLabel(videoElapsedMs),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = LocalLinkpoint.current.onOverlayScrim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("ar_passthrough_recording_duration"),
                        )
                    }
                }
            }

            val topNotice = resolveArPassthroughTopNotice(
                captureStatus = captureStatus,
                fallbackNotice = notice,
            )
            if (topNotice != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = CircleShape,
                    color = ArViewfinderGlassFill,
                    border = BorderStroke(1.dp, ArViewfinderGlassBorder),
                    modifier = Modifier.testTag("ar_passthrough_notice"),
                ) {
                    Text(
                        text = topNotice,
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalLinkpoint.current.onOverlayScrim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .linkpointPoliteStatus(),
                    )
                }
            }
        }

        // Bottom scrim + pill chips + Photo/Video switch + 72dp circular shutter
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xB8000000)),
                    ),
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .testTag("ar_passthrough_chip_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isArCoreActive) {
                    ArViewfinderPillButton(
                        label = stringResource(R.string.world_phototools_arcore_live_light_match),
                        active = state.liveLightMatchEnabled,
                        showActiveDot = true,
                        icon = null,
                        onClick = onToggleLiveLightMatch,
                        modifier = Modifier.testTag("ar_passthrough_live_light_match"),
                    )
                }
                ArViewfinderPillButton(
                    label = lensLabel,
                    active = false,
                    showActiveDot = false,
                    icon = LinkpointIcons.Media.Camera,
                    onClick = onToggleLens,
                    modifier = Modifier.testTag("ar_passthrough_switch_camera"),
                )
                ArViewfinderPillButton(
                    label = stringResource(R.string.world_phototools_arcore_phototools),
                    active = false,
                    showActiveDot = false,
                    icon = LinkpointIcons.System.Sliders,
                    onClick = onOpenPhototools,
                    modifier = Modifier.testTag("ar_passthrough_phototools"),
                )
            }

            if (videoRecordingSupported) {
                ArCaptureModeToggle(
                    captureMode = captureMode,
                    enabled = !isVideoRecording && !isVideoBusy,
                    onSelectCaptureMode = onSelectCaptureMode,
                )
            }

            ArShutterButton(
                captureMode = if (videoRecordingSupported) captureMode else PhototoolsCaptureMode.PHOTO,
                isVideoRecording = isVideoRecording,
                isVideoBusy = isVideoBusy,
                isCapturingPhoto = isCapturingPhoto,
                onClick = onShutterClick,
            )
        }
    }
}

@Composable
private fun resolveArPassthroughStatusTitle(state: CameraPassthroughState): String = when {
    state.isArCoreActive -> when (state.arCoreTrackingStatus) {
        ArCoreTrackingStatus.ANCHORED -> stringResource(R.string.world_phototools_arcore_status_anchored)

        ArCoreTrackingStatus.SURFACE_READY -> stringResource(R.string.world_phototools_arcore_status_ready)

        ArCoreTrackingStatus.SCANNING_SURFACES,
        ArCoreTrackingStatus.INITIALIZING,
        ArCoreTrackingStatus.INACTIVE,
        -> stringResource(R.string.world_phototools_arcore_status_scanning)

        ArCoreTrackingStatus.TRACKING_LOST -> stringResource(R.string.world_phototools_arcore_status_tracking_lost)
    }

    else -> stringResource(R.string.world_phototools_arcore_status_fallback_2d)
}

@Composable
private fun ArViewfinderPillButton(
    label: String,
    active: Boolean,
    showActiveDot: Boolean,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (active) ArViewfinderAccentCyan else ArViewfinderGlassFill
    val contentColor = if (active) ArViewfinderOnAccent else Color.White
    val borderColor = if (active) ArViewfinderAccentCyan else ArViewfinderGlassBorder

    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .semantics { selected = active }
            .audioClickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showActiveDot) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (active) ArViewfinderOnAccent else ArViewfinderAccentCyan),
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ArCaptureModeToggle(
    captureMode: PhototoolsCaptureMode,
    enabled: Boolean,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = ArViewfinderGlassFill,
        border = BorderStroke(1.dp, ArViewfinderGlassBorder),
        modifier = Modifier.testTag("ar_passthrough_mode_switch"),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_photo),
                selected = captureMode == PhototoolsCaptureMode.PHOTO,
                enabled = enabled,
                onClick = { onSelectCaptureMode(PhototoolsCaptureMode.PHOTO) },
                modifier = Modifier.testTag("ar_passthrough_mode_photo"),
            )
            Spacer(modifier = Modifier.width(4.dp))
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_video),
                selected = captureMode == PhototoolsCaptureMode.VIDEO,
                enabled = enabled,
                onClick = { onSelectCaptureMode(PhototoolsCaptureMode.VIDEO) },
                modifier = Modifier.testTag("ar_passthrough_mode_video"),
            )
        }
    }
}

@Composable
private fun ArCaptureModeSegment(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val baseColor = if (selected) Color.White else Color(0xB3FFFFFF)
    val labelColor = if (enabled) baseColor else baseColor.copy(alpha = baseColor.alpha * 0.5f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 76.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .background(if (selected) Color(0x3DFFFFFF) else Color.Transparent)
            .audioSelectable(
                selected = selected,
                enabled = enabled,
                role = Role.Tab,
                sound = UiInteractionSound.SELECTION_TICK,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
        )
    }
}

@Composable
private fun ArShutterButton(
    captureMode: PhototoolsCaptureMode,
    isVideoRecording: Boolean,
    isVideoBusy: Boolean,
    isCapturingPhoto: Boolean,
    onClick: () -> Unit,
) {
    val cd = when {
        isVideoRecording ->
            stringResource(R.string.world_phototools_arcore_shutter_video_stop_cd)

        captureMode == PhototoolsCaptureMode.VIDEO ->
            stringResource(R.string.world_phototools_arcore_shutter_video_start_cd)

        else ->
            stringResource(R.string.world_phototools_arcore_shutter_photo_cd)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .border(width = 4.dp, color = Color.White, shape = CircleShape)
            .semantics { contentDescription = cd }
            .audioClickable(
                enabled = !isCapturingPhoto && !isVideoBusy,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("ar_passthrough_shutter"),
    ) {
        when {
            isVideoRecording -> {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(ArViewfinderRecordRed)
                        .testTag("ar_passthrough_shutter_stop_indicator"),
                )
            }

            captureMode == PhototoolsCaptureMode.VIDEO -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            if (isVideoBusy) ArViewfinderRecordRed.copy(alpha = 0.6f) else ArViewfinderRecordRed,
                        ),
                )
            }

            else -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(if (isCapturingPhoto) Color(0x99FFFFFF) else Color.White),
                )
            }
        }
    }
}
