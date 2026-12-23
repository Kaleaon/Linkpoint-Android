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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.shouldRouteOverlayEscapeToDismissHandler
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState

/**
 * Full-screen mixed-reality camera viewfinder HUD for Camera Passthrough (both ARCore 6DoF and
 * CameraX 2D fallback). Matches the approved minimal top-bar + bottom chip deck + shutter layout
 * while adapting shapes, surfaces, borders, spacing, and typography to [LocalLinkpointLook] and
 * [MaterialTheme.colorScheme] so the live camera feed and anchored avatar remain unobstructed.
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
    val look = LocalLinkpointLook.current
    val colorScheme = MaterialTheme.colorScheme
    val densityTokens = look.densityTokens
    val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
    val barSurfaceColor = colorScheme.surface.copy(alpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(0.85f))
    val barBorderColor = colorScheme.outline.copy(alpha = look.hudOverlayBorderAlpha)
    val containerSurfaceColor = colorScheme.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(0.85f))
    val paneTitle = stringResource(R.string.enum_studio_backdrop_mode_camera_passthrough)

    val statusTitle = formatArHudLabel(resolveArPassthroughStatusTitle(state), look)
    val lensLabel = if (state.lens == CameraPassthroughLens.FRONT) {
        stringResource(R.string.world_phototools_passthrough_switch_camera_front)
    } else {
        stringResource(R.string.world_phototools_passthrough_switch_camera_rear)
    }
    val resetActionLabel = formatArHudLabel(
        if (state.isArCoreActive) {
            stringResource(R.string.world_phototools_arcore_reset_anchor)
        } else {
            stringResource(R.string.world_phototools_passthrough_recenter)
        },
        look,
    )

    val topBarChromeModifier = if (isBrutalist) {
        Modifier
            .background(barSurfaceColor)
            .border(
                width = look.hudOverlayBorderWidth,
                color = barBorderColor,
                shape = look.cardShape,
            )
    } else {
        Modifier.background(barSurfaceColor)
    }

    val bottomBarChromeModifier = if (isBrutalist) {
        Modifier
            .background(barSurfaceColor)
            .border(
                width = look.hudOverlayBorderWidth,
                color = barBorderColor,
                shape = look.cardShape,
            )
    } else {
        Modifier.background(
            Brush.verticalGradient(
                colors = listOf(Color.Transparent, barSurfaceColor),
            ),
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .accessibleOverlayPane(paneTitle)
            .onPreviewKeyEvent { keyEvent ->
                if (
                    shouldRouteOverlayEscapeToDismissHandler(
                        key = keyEvent.key,
                        type = keyEvent.type,
                        dismissOnBackPress = true,
                        canDismiss = true,
                    )
                ) {
                    onExitPassthrough()
                    true
                } else {
                    false
                }
            }
            .testTag("world_ar_passthrough_overlay"),
    ) {
        // Top bar: navigation / tracking status / reset anchor
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .then(topBarChromeModifier)
                .padding(
                    horizontal = densityTokens.screenPadding,
                    vertical = densityTokens.controlVerticalPadding,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = onExitPassthrough,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .size(densityTokens.minTouchTarget)
                        .testTag("ar_passthrough_exit"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(R.string.world_phototools_arcore_exit_cd),
                        tint = colorScheme.onSurface,
                    )
                }

                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = look.hudChipLabelFontFamily,
                        letterSpacing = look.hudChipLabelLetterSpacing,
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = densityTokens.listSpacing)
                        .linkpointPoliteStatus()
                        .testTag("ar_passthrough_status_title"),
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = densityTokens.minTouchTarget,
                            minHeight = densityTokens.minTouchTarget,
                        )
                        .clip(look.buttonShape)
                        .background(containerSurfaceColor)
                        .border(
                            width = look.hudOverlayBorderWidth,
                            color = barBorderColor,
                            shape = look.buttonShape,
                        )
                        .audioClickable(
                            role = Role.Button,
                            onClick = if (state.isArCoreActive) onResetAnchor else onRecenter,
                        )
                        .padding(horizontal = densityTokens.controlHorizontalPadding)
                        .testTag("ar_passthrough_reset_anchor"),
                ) {
                    Text(
                        text = resetActionLabel,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = look.hudChipLabelFontFamily,
                            letterSpacing = look.hudChipLabelLetterSpacing,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!notice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(densityTokens.listSpacing))
                Surface(
                    shape = look.chipShape,
                    color = containerSurfaceColor,
                    border = BorderStroke(look.hudOverlayBorderWidth, barBorderColor),
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("ar_passthrough_notice"),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = look.hudChipLabelFontFamily,
                            letterSpacing = look.hudChipLabelLetterSpacing,
                        ),
                        color = colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densityTokens.controlHorizontalPadding,
                            vertical = densityTokens.controlVerticalPadding,
                        ),
                    )
                }
            }
        }

        // Bottom bar: viewfinder chips + Photo/Video switch + shutter
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(bottomBarChromeModifier)
                .padding(
                    horizontal = densityTokens.screenPadding,
                    vertical = densityTokens.screenPadding,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .testTag("ar_passthrough_chip_row"),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isArCoreActive) {
                    ArViewfinderPillButton(
                        label = stringResource(R.string.world_phototools_arcore_live_light_match),
                        active = state.liveLightMatchEnabled,
                        toggleable = true,
                        showActiveDot = true,
                        icon = null,
                        look = look,
                        colorScheme = colorScheme,
                        onClick = onToggleLiveLightMatch,
                        modifier = Modifier.testTag("ar_passthrough_live_light_match"),
                    )
                }
                ArViewfinderPillButton(
                    label = lensLabel,
                    active = false,
                    showActiveDot = false,
                    icon = LinkpointIcons.Media.Camera,
                    look = look,
                    colorScheme = colorScheme,
                    onClick = onToggleLens,
                    modifier = Modifier.testTag("ar_passthrough_switch_camera"),
                )
                ArViewfinderPillButton(
                    label = stringResource(R.string.world_phototools_arcore_phototools),
                    active = false,
                    showActiveDot = false,
                    icon = LinkpointIcons.System.Sliders,
                    look = look,
                    colorScheme = colorScheme,
                    onClick = onOpenPhototools,
                    modifier = Modifier.testTag("ar_passthrough_phototools"),
                )
            }

            if (videoRecordingSupported) {
                ArCaptureModeToggle(
                    captureMode = captureMode,
                    look = look,
                    colorScheme = colorScheme,
                    onSelectCaptureMode = onSelectCaptureMode,
                )
            }

            ArShutterButton(
                captureMode = if (videoRecordingSupported) captureMode else PhototoolsCaptureMode.PHOTO,
                isVideoRecording = isVideoRecording,
                isCapturingPhoto = isCapturingPhoto,
                look = look,
                colorScheme = colorScheme,
                onClick = onShutterClick,
            )
        }
    }
}

private fun formatArHudLabel(
    label: String,
    look: ResolvedLook,
): String = if (look.uppercaseLabels) label.uppercase() else label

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
    look: ResolvedLook,
    colorScheme: ColorScheme,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    toggleable: Boolean = false,
) {
    val densityTokens = look.densityTokens
    val containerColor = if (active) {
        colorScheme.primary
    } else {
        colorScheme.surfaceContainerHigh.copy(alpha = look.hudChipInactiveAlpha.coerceAtLeast(0.85f))
    }
    val contentColor = if (active) colorScheme.onPrimary else colorScheme.onSurface
    val borderColor = if (active) {
        colorScheme.primary.copy(alpha = look.hudOverlayBorderAlpha)
    } else {
        colorScheme.outline.copy(alpha = look.hudOverlayBorderAlpha)
    }
    val interactionModifier = if (toggleable) {
        Modifier.audioToggleable(
            value = active,
            role = Role.Switch,
            onValueChange = { onClick() },
        )
    } else {
        Modifier.audioClickable(
            role = Role.Button,
            onClick = onClick,
        )
    }

    Surface(
        shape = look.chipShape,
        color = containerColor,
        border = BorderStroke(look.hudOverlayBorderWidth, borderColor),
        modifier = modifier
            .defaultMinSize(
                minWidth = densityTokens.minTouchTarget,
                minHeight = densityTokens.minTouchTarget,
            )
            .clip(look.chipShape)
            .then(interactionModifier),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = densityTokens.controlHorizontalPadding,
                vertical = densityTokens.controlVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            if (showActiveDot) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(if (active) colorScheme.onPrimary else colorScheme.primary),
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
                text = formatArHudLabel(label, look),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = look.hudChipLabelFontFamily,
                    letterSpacing = look.hudChipLabelLetterSpacing,
                ),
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
    look: ResolvedLook,
    colorScheme: ColorScheme,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
) {
    val segmentGap = look.densityTokens.listSpacing.coerceAtMost(6.dp)
    Surface(
        shape = look.segShape,
        color = colorScheme.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha),
        border = BorderStroke(
            look.hudOverlayBorderWidth,
            colorScheme.outline.copy(alpha = look.hudOverlayBorderAlpha),
        ),
        modifier = Modifier.testTag("ar_passthrough_mode_switch"),
    ) {
        Row(
            modifier = Modifier
                .selectableGroup()
                .padding(segmentGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_photo),
                selected = captureMode == PhototoolsCaptureMode.PHOTO,
                look = look,
                colorScheme = colorScheme,
                onClick = { onSelectCaptureMode(PhototoolsCaptureMode.PHOTO) },
                modifier = Modifier.testTag("ar_passthrough_mode_photo"),
            )
            Spacer(modifier = Modifier.width(segmentGap))
            ArCaptureModeSegment(
                label = stringResource(R.string.world_phototools_arcore_mode_video),
                selected = captureMode == PhototoolsCaptureMode.VIDEO,
                look = look,
                colorScheme = colorScheme,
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
    look: ResolvedLook,
    colorScheme: ColorScheme,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = look.densityTokens
    val containerColor = if (selected) {
        colorScheme.primary
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) colorScheme.onPrimary else colorScheme.onSurface

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 76.dp, minHeight = densityTokens.minTouchTarget)
            .clip(look.segShape)
            .background(containerColor)
            .audioSelectable(
                selected = selected,
                role = Role.Tab,
                sound = UiInteractionSound.SELECTION_TICK,
                onClick = onClick,
            )
            .padding(horizontal = densityTokens.controlHorizontalPadding),
    ) {
        Text(
            text = formatArHudLabel(label, look),
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = look.hudChipLabelFontFamily,
                letterSpacing = look.hudChipLabelLetterSpacing,
            ),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = contentColor,
        )
    }
}

@Composable
private fun ArShutterButton(
    captureMode: PhototoolsCaptureMode,
    isVideoRecording: Boolean,
    isCapturingPhoto: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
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
            .clip(look.buttonShape)
            .background(colorScheme.surfaceContainerHigh.copy(alpha = look.hudOverlaySurfaceAlpha))
            .border(
                width = look.hudOverlayBorderWidth,
                color = colorScheme.outline.copy(alpha = look.hudOverlayBorderAlpha),
                shape = look.buttonShape,
            )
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
                        .clip(look.badgeShape)
                        .background(colorScheme.error),
                )
            }

            captureMode == PhototoolsCaptureMode.VIDEO -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(look.buttonShape)
                        .background(colorScheme.error),
                )
            }

            else -> {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(look.buttonShape)
                        .background(
                            if (isCapturingPhoto) {
                                colorScheme.primary.copy(alpha = 0.6f)
                            } else {
                                colorScheme.primary
                            },
                        ),
                )
            }
        }
    }
}
