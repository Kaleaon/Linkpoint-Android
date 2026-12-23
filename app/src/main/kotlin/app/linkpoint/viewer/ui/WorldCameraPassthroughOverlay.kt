package app.linkpoint.viewer.ui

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
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState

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
) {
    val scrimColors = rememberViewportOverlayScrimColors()
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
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
        // Full-bleed top scrim + safe-area-padded navigation / tracking status / reset anchor bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(scrimColors.topScrimStrong, scrimColors.topScrimControl),
                        ),
                    )
                    .viewportOverlayTopSafeAreaPadding()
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
                            tint = scrimColors.onScrimIcon,
                        )
                    }

                    Text(
                        text = statusTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scrimColors.onScrimText,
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
                            .clip(look.buttonShape)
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
                            color = scrimColors.onScrimAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (!notice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = scrimColors.glassPillContainer,
                        contentColor = scrimColors.glassPillContent,
                        borderColor = scrimColors.glassPillBorder,
                        modifier = Modifier.testTag("ar_passthrough_notice"),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelMedium,
                            color = scrimColors.glassPillContent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(scrimColors.topScrimControl, scrimColors.scrimFeather),
                        ),
                    ),
            )
        }

        // Full-bleed bottom scrim + safe-area-padded pill chips + Photo/Video switch + 72dp circular shutter
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(scrimColors.scrimFeather, scrimColors.bottomScrimControl),
                        ),
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(scrimColors.bottomScrimControl, scrimColors.bottomScrimStrong),
                        ),
                    )
                    .viewportOverlayBottomSafeAreaPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .testTag("ar_passthrough_chip_row"),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.isArCoreActive) {
                        ArViewfinderPillButton(
                            label = stringResource(R.string.world_phototools_arcore_live_light_match),
                            active = state.liveLightMatchEnabled,
                            showActiveDot = true,
                            icon = null,
                            scrimColors = scrimColors,
                            onClick = onToggleLiveLightMatch,
                            modifier = Modifier.testTag("ar_passthrough_live_light_match"),
                        )
                    }
                    ArViewfinderPillButton(
                        label = lensLabel,
                        active = false,
                        showActiveDot = false,
                        icon = LinkpointIcons.Media.Camera,
                        scrimColors = scrimColors,
                        onClick = onToggleLens,
                        modifier = Modifier.testTag("ar_passthrough_switch_camera"),
                    )
                    ArViewfinderPillButton(
                        label = stringResource(R.string.world_phototools_arcore_phototools),
                        active = false,
                        showActiveDot = false,
                        icon = LinkpointIcons.System.Sliders,
                        scrimColors = scrimColors,
                        onClick = onOpenPhototools,
                        modifier = Modifier.testTag("ar_passthrough_phototools"),
                    )
                }

                if (videoRecordingSupported) {
                    ArCaptureModeToggle(
                        captureMode = captureMode,
                        scrimColors = scrimColors,
                        onSelectCaptureMode = onSelectCaptureMode,
                    )
                }

                ArShutterButton(
                    captureMode = if (videoRecordingSupported) captureMode else PhototoolsCaptureMode.PHOTO,
                    isVideoRecording = isVideoRecording,
                    isCapturingPhoto = isCapturingPhoto,
                    scrimColors = scrimColors,
                    onClick = onShutterClick,
                )
            }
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
    scrimColors: ViewportOverlayScrimColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val containerColor = if (active) scrimColors.activeAccentContainer else scrimColors.glassPillContainer
    val contentColor = if (active) scrimColors.activeAccentContent else scrimColors.glassPillContent
    val borderColor = if (active) scrimColors.activeAccentBorder else scrimColors.glassPillBorder

    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.buttonShape,
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.buttonShape)
            .semantics { selected = active }
            .audioClickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (showActiveDot) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) scrimColors.activeAccentContent else scrimColors.glassPillInactiveDot,
                        ),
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
    scrimColors: ViewportOverlayScrimColors,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
) {
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.buttonShape,
        containerColor = scrimColors.glassPillContainer,
        contentColor = scrimColors.glassPillContent,
        borderColor = scrimColors.glassPillBorder,
        modifier = Modifier.testTag("ar_passthrough_mode_switch"),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_photo),
                selected = captureMode == PhototoolsCaptureMode.PHOTO,
                scrimColors = scrimColors,
                onClick = { onSelectCaptureMode(PhototoolsCaptureMode.PHOTO) },
                modifier = Modifier.testTag("ar_passthrough_mode_photo"),
            )
            Spacer(modifier = Modifier.width(4.dp))
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_video),
                selected = captureMode == PhototoolsCaptureMode.VIDEO,
                scrimColors = scrimColors,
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
    scrimColors: ViewportOverlayScrimColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 76.dp, minHeight = 48.dp)
            .clip(look.buttonShape)
            .background(if (selected) scrimColors.modeSelectedContainer else Color.Transparent)
            .audioSelectable(
                selected = selected,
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
            color = if (selected) scrimColors.modeSelectedContent else scrimColors.modeUnselectedContent,
        )
    }
}

@Composable
private fun ArShutterButton(
    captureMode: PhototoolsCaptureMode,
    isVideoRecording: Boolean,
    isCapturingPhoto: Boolean,
    scrimColors: ViewportOverlayScrimColors,
    onClick: () -> Unit,
) {
    val cd = when {
        captureMode == PhototoolsCaptureMode.VIDEO && isVideoRecording ->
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
            .border(width = 4.dp, color = scrimColors.shutterRingColor, shape = CircleShape)
            .semantics { contentDescription = cd }
            .audioClickable(
                enabled = !isCapturingPhoto,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("ar_passthrough_shutter"),
    ) {
        when {
            captureMode == PhototoolsCaptureMode.VIDEO && isVideoRecording -> {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(scrimColors.recordIndicatorColor),
                )
            }

            captureMode == PhototoolsCaptureMode.VIDEO -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(scrimColors.recordIndicatorColor),
                )
            }

            else -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(
                            if (isCapturingPhoto) {
                                scrimColors.shutterPhotoCapturingFill
                            } else {
                                scrimColors.shutterPhotoFill
                            },
                        ),
                )
            }
        }
    }
}
