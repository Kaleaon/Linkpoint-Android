package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalInsideHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.shouldRouteOverlayEscapeToDismissHandler
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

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
 * CameraX 2D fallback). Matches the approved minimal top-bar + bottom chip deck + shutter layout
 * while adapting shapes, surfaces, borders, spacing, typography, and safe-area scrim contrast to
 * [LocalLinkpointLook] and [ViewportOverlayScrimColors] so the live camera feed and anchored
 * avatar remain unobstructed.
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
    val scrimColors = rememberViewportOverlayScrimColors()
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val usesWireframeScrim = look.usesWireframeChromePolicy
    val performUiAudio = LocalUiAudioFeedback.current
    val modalTransitionCloseAudio = LocalModalTransitionCloseAudio.current
    val paneTitle = stringResource(R.string.enum_studio_backdrop_mode_camera_passthrough)
    val selectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val backSoftKeyLabel = stringResource(R.string.shell_soft_key_back)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = backSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = onExitPassthrough,
        ),
    )

    val statusTitle = formatArHudLabel(resolveArPassthroughStatusTitle(state), look)
    val lensLabel = if (state.lens == CameraPassthroughLens.FRONT) {
        stringResource(FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_front)
    } else {
        stringResource(FeatureWorldToolsR.string.world_phototools_passthrough_switch_camera_rear)
    }
    val resetActionLabel = formatArHudLabel(
        if (state.isArCoreActive) {
            stringResource(FeatureWorldToolsR.string.world_phototools_arcore_reset_anchor)
        } else {
            stringResource(FeatureWorldToolsR.string.world_phototools_passthrough_recenter)
        },
        look,
    )

    val topBarGradientModifier = if (usesWireframeScrim) {
        Modifier
    } else {
        Modifier.background(
            Brush.verticalGradient(
                colors = listOf(scrimColors.topScrimStrong, scrimColors.topScrimControl),
            ),
        )
    }

    val bottomBarGradientModifier = if (usesWireframeScrim) {
        Modifier
    } else {
        Modifier.background(
            Brush.verticalGradient(
                colors = listOf(scrimColors.bottomScrimControl, scrimColors.bottomScrimStrong),
            ),
        )
    }

    val density = LocalDensity.current
    var topControlsHeightPx by remember { mutableIntStateOf(0) }
    var bottomControlsHeightPx by remember { mutableIntStateOf(0) }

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
                    if (modalTransitionCloseAudio != null) {
                        modalTransitionCloseAudio()
                    } else {
                        performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                    }
                    onExitPassthrough()
                    true
                } else {
                    false
                }
            }
            .testTag("world_ar_passthrough_overlay"),
    ) {
        // Full-bleed top scrim spanning the viewport behind hinge-safe top controls
        if (topControlsHeightPx > 0) {
            val topScrimHeightDp = with(density) { topControlsHeightPx.toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .testTag("ar_passthrough_top_scrim"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.cardShape,
                    containerColor = if (usesWireframeScrim) scrimColors.topScrimStrong else Color.Transparent,
                    border = if (usesWireframeScrim) {
                        look.borderStroke(scrimColors.glassPillBorder, look.hudOverlayBorderWidth)
                    } else {
                        null
                    },
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topScrimHeightDp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(topBarGradientModifier),
                    )
                }
                if (!usesWireframeScrim) {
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
            }
        }

        // Full-bleed bottom scrim spanning the viewport behind hinge-safe bottom controls
        if (bottomControlsHeightPx > 0) {
            val bottomScrimHeightDp = with(density) { bottomControlsHeightPx.toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .testTag("ar_passthrough_bottom_scrim"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!usesWireframeScrim) {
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
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.cardShape,
                    containerColor = if (usesWireframeScrim) scrimColors.bottomScrimStrong else Color.Transparent,
                    border = if (usesWireframeScrim) {
                        look.borderStroke(scrimColors.glassPillBorder, look.hudOverlayBorderWidth)
                    } else {
                        null
                    },
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bottomScrimHeightDp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(bottomBarGradientModifier),
                    )
                }
            }
        }

        // Hinge-safe interactive top bar: navigation / tracking status / reset anchor / recording / notice
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            paneContentAlignment = Alignment.TopCenter,
            paneTestTag = "world_ar_passthrough_top_hinge_pane",
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (topControlsHeightPx != size.height) {
                            topControlsHeightPx = size.height
                        }
                    }
                    .viewportOverlayTopSafeAreaPadding()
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
                            contentColor = scrimColors.onScrimIcon,
                        ),
                        modifier = Modifier
                            .size(densityTokens.minTouchTarget)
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
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = look.hudChipLabelFontFamily,
                            letterSpacing = look.hudChipLabelLetterSpacing,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = scrimColors.onScrimText,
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
                            .themedAudioClickable(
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
                            color = scrimColors.onScrimAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (isVideoRecording) {
                    Spacer(modifier = Modifier.height(densityTokens.listSpacing))
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = scrimColors.glassPillContainer,
                        contentColor = scrimColors.glassPillContent,
                        borderColor = scrimColors.recordIndicatorColor,
                        modifier = Modifier.testTag("ar_passthrough_recording_badge"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = densityTokens.controlHorizontalPadding,
                                vertical = densityTokens.controlVerticalPadding,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(look.hudStatusIndicatorShape)
                                    .background(scrimColors.recordIndicatorColor),
                            )
                            Text(
                                text = ViewportVideoMediaStore.formatDurationLabel(videoElapsedMs),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = look.hudChipLabelFontFamily,
                                    letterSpacing = look.hudChipLabelLetterSpacing,
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = scrimColors.glassPillContent,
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
                    Spacer(modifier = Modifier.height(densityTokens.listSpacing))
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.chipShape,
                        containerColor = scrimColors.glassPillContainer,
                        contentColor = scrimColors.glassPillContent,
                        borderColor = scrimColors.glassPillBorder,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("ar_passthrough_notice"),
                    ) {
                        Text(
                            text = topNotice,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = look.hudChipLabelFontFamily,
                                letterSpacing = look.hudChipLabelLetterSpacing,
                            ),
                            color = scrimColors.glassPillContent,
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
        }

        // Hinge-safe interactive bottom bar: viewfinder chips + Photo/Video switch + shutter
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            paneContentAlignment = Alignment.BottomCenter,
            paneTestTag = "world_ar_passthrough_bottom_hinge_pane",
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .onSizeChanged { size ->
                        if (bottomControlsHeightPx != size.height) {
                            bottomControlsHeightPx = size.height
                        }
                    }
                    .viewportOverlayBottomSafeAreaPadding()
                    .padding(
                        horizontal = densityTokens.screenPadding,
                        vertical = densityTokens.screenPadding,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            ) {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier.testTag("ar_passthrough_chip_row"),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.isArCoreActive) {
                        ArViewfinderPillButton(
                            label = stringResource(FeatureWorldToolsR.string.world_phototools_arcore_live_light_match),
                            active = state.liveLightMatchEnabled,
                            toggleable = true,
                            showActiveDot = true,
                            icon = null,
                            scrimColors = scrimColors,
                            look = look,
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
                        look = look,
                        onClick = onToggleLens,
                        modifier = Modifier.testTag("ar_passthrough_switch_camera"),
                    )
                    ArViewfinderPillButton(
                        label = stringResource(R.string.world_phototools_arcore_phototools),
                        active = false,
                        showActiveDot = false,
                        icon = LinkpointIcons.System.Sliders,
                        scrimColors = scrimColors,
                        look = look,
                        onClick = onOpenPhototools,
                        modifier = Modifier.testTag("ar_passthrough_phototools"),
                    )
                }

                if (videoRecordingSupported) {
                    ArCaptureModeToggle(
                        captureMode = captureMode,
                        enabled = !isVideoRecording && !isVideoBusy,
                        look = look,
                        onSelectCaptureMode = onSelectCaptureMode,
                    )
                }

                ArShutterButton(
                    captureMode = if (videoRecordingSupported) captureMode else PhototoolsCaptureMode.PHOTO,
                    isVideoRecording = isVideoRecording,
                    isVideoBusy = isVideoBusy,
                    isCapturingPhoto = isCapturingPhoto,
                    scrimColors = scrimColors,
                    look = look,
                    onClick = onShutterClick,
                )
            }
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
    scrimColors: ViewportOverlayScrimColors,
    look: ResolvedLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    toggleable: Boolean = false,
) {
    val densityTokens = look.densityTokens
    val containerColor = if (active) scrimColors.activeAccentContainer else scrimColors.glassPillContainer
    val contentColor = if (active) scrimColors.activeAccentContent else scrimColors.glassPillContent
    val borderColor = if (active) scrimColors.activeAccentBorder else scrimColors.glassPillBorder
    val interactionModifier = if (toggleable) {
        Modifier.themedAudioToggleable(
            shape = look.chipShape,
            drawBorder = false,
            value = active,
            role = Role.Switch,
            onValueChange = { onClick() },
        )
    } else {
        Modifier.themedAudioClickable(
            shape = look.chipShape,
            drawBorder = false,
            role = Role.Button,
            onClick = onClick,
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.chipShape,
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        modifier = modifier
            .defaultMinSize(
                minWidth = densityTokens.minTouchTarget,
                minHeight = densityTokens.minTouchTarget,
            )
            .clip(look.chipShape)
            .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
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
    enabled: Boolean,
    look: ResolvedLook,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
) {
    ThemedSegmentedSelector(
        options = listOf(
            ThemedSegmentedOption(
                value = PhototoolsCaptureMode.PHOTO,
                label = formatArHudLabel(stringResource(R.string.world_phototools_arcore_mode_photo), look),
                enabled = enabled,
                testTag = "ar_passthrough_mode_photo",
            ),
            ThemedSegmentedOption(
                value = PhototoolsCaptureMode.VIDEO,
                label = formatArHudLabel(stringResource(R.string.world_phototools_arcore_mode_video), look),
                enabled = enabled,
                testTag = "ar_passthrough_mode_video",
            ),
        ),
        selectedValue = captureMode,
        onSelect = onSelectCaptureMode,
        role = Role.Tab,
        fillMaxWidth = false,
        compact = true,
        useHudScrim = true,
        containerTestTag = "ar_passthrough_mode_switch",
        sound = UiInteractionSound.SELECTION_TICK,
    )
}

@Composable
private fun ArShutterButton(
    captureMode: PhototoolsCaptureMode,
    isVideoRecording: Boolean,
    isVideoBusy: Boolean,
    isCapturingPhoto: Boolean,
    scrimColors: ViewportOverlayScrimColors,
    look: ResolvedLook,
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

    ThemedSurface(
        onClick = onClick,
        enabled = !isCapturingPhoto && !isVideoBusy,
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        containerColor = Color.Transparent,
        border = look.borderStroke(scrimColors.shutterRingColor, look.emphasisBorderWidth(4.dp)),
        useDefaultBorder = false,
        applySurfaceTreatment = false,
        modifier = Modifier
            .size(72.dp)
            .clip(look.buttonShape)
            .semantics {
                role = Role.Button
                contentDescription = cd
            }
            .testTag("ar_passthrough_shutter"),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isVideoRecording -> {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(look.badgeShape)
                            .background(scrimColors.recordIndicatorColor)
                            .testTag("ar_passthrough_shutter_stop_indicator"),
                    )
                }

                captureMode == PhototoolsCaptureMode.VIDEO -> {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(look.buttonShape)
                            .background(
                                if (isVideoBusy) {
                                    scrimColors.recordIndicatorColor.copy(alpha = 0.6f)
                                } else {
                                    scrimColors.recordIndicatorColor
                                },
                            ),
                    )
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(look.buttonShape)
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
}
