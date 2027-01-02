package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.SkyArcEndpoints
import app.linkpoint.core.env.SkyArcInterpolator
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PoseStandControlCard
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

@Composable
internal fun PhototoolsCaptureTabContent(
    host: ViewerHost,
    deviceTier: DeviceTier,
    backendCapability: PhototoolsBackendCapability,
    offscreenPostEnabled: Boolean,
    capturing: Boolean,
    captureStatus: String?,
    captureMode: PhototoolsCaptureMode,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
    allowedSnapshotFormats: List<SnapshotFormat>,
    effectiveSnapshotFormat: SnapshotFormat,
    onSelectFormat: (SnapshotFormat) -> Unit,
    allowedSnapshotResolutions: List<SnapshotResolution>,
    effectiveSnapshotResolution: SnapshotResolution,
    onSelectResolution: (SnapshotResolution) -> Unit,
    compositionGuideMode: CompositionGuideMode,
    onSelectCompositionGuideMode: (CompositionGuideMode) -> Unit,
    showAspectFrameMask: Boolean,
    onToggleAspectFrameMask: (Boolean) -> Unit,
    customSnapshotSize: CustomSnapshotSize,
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit,
    showHudInSnapshot: Boolean = false,
    onShowHudInSnapshotChange: (Boolean) -> Unit = {},
    showUiInSnapshot: Boolean = false,
    onShowUiInSnapshotChange: (Boolean) -> Unit = {},
    videoRecordingSupported: Boolean,
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    allowedVideoResolutions: List<VideoResolution>,
    effectiveVideoResolution: VideoResolution,
    onSelectVideoResolution: (VideoResolution) -> Unit,
    selectedVideoAudioMode: VideoAudioMode,
    onSelectVideoAudioMode: (VideoAudioMode) -> Unit,
    selectedReplayWindowSeconds: Int,
    onSelectReplayWindowSeconds: (Int) -> Unit,
    onShareVideoClip: (SavedVideoClip) -> Unit,
    effectiveTurnaroundPreset: TurnaroundPreset = TurnaroundPreset.LOOKBOOK_4,
    onSelectTurnaroundPreset: (TurnaroundPreset) -> Unit = {},
    turnaroundRlvaBlocked: Boolean = false,
    turnaroundThermalFallback: Boolean = false,
    envLockedByRlva: Boolean = false,
    selectedStudioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD,
    onSelectStudioBackdrop: (StudioBackdropMode) -> Unit = {},
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
    videoCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    selectedTimelapseIntervalMs: Long = TimelapseConfig.DEFAULT_INTERVAL_MS,
    onSelectTimelapseIntervalMs: (Long) -> Unit = {},
    selectedTimelapseOutputFps: Int = TimelapseConfig.DEFAULT_OUTPUT_FPS,
    onSelectTimelapseOutputFps: (Int) -> Unit = {},
    dimScreenDuringTimelapse: Boolean = false,
    onToggleDimScreenDuringTimelapse: (Boolean) -> Unit = {},
    skyHyperlapseStartPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.SUNSET,
    onSelectSkyHyperlapseStartPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseEndPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.MIDNIGHT,
    onSelectSkyHyperlapseEndPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseDurationSeconds: Int = 10,
    onSelectSkyHyperlapseDurationSeconds: (Int) -> Unit = {},
    skyHyperlapseCustomStartAzimuthDeg: Float = SkyHyperlapsePreset.SUNSET.azimuthDeg,
    onSkyHyperlapseCustomStartAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomStartElevationDeg: Float = SkyHyperlapsePreset.SUNSET.elevationDeg,
    onSkyHyperlapseCustomStartElevationChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndAzimuthDeg: Float = SkyHyperlapsePreset.MIDNIGHT.azimuthDeg,
    onSkyHyperlapseCustomEndAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndElevationDeg: Float = SkyHyperlapsePreset.MIDNIGHT.elevationDeg,
    onSkyHyperlapseCustomEndElevationChange: (Float) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val capabilityLabel =
        when (backendCapability.mode) {
            PhototoolsCapabilityMode.FILAMENT_FULL -> {
                stringResource(R.string.phototools_backend_filament_full)
            }

            PhototoolsCapabilityMode.GLES3_FULL -> {
                stringResource(
                    R.string.phototools_backend_gles_full,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.GLES2_DIRECT -> {
                stringResource(
                    R.string.phototools_backend_gles2_direct,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.BATTERY_SAVER -> {
                stringResource(
                    R.string.phototools_backend_battery_saver,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.THERMAL_THROTTLING -> {
                stringResource(
                    R.string.phototools_backend_thermal_limit,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE -> {
                stringResource(
                    R.string.phototools_backend_thermal_pre_throttle,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.CONSTRAINED_TIER -> {
                stringResource(
                    R.string.phototools_backend_constrained_tier,
                    backendCapability.backendLabel,
                )
            }

            PhototoolsCapabilityMode.GOVERNOR_CONSERVE -> {
                stringResource(
                    R.string.phototools_backend_governor_conserve,
                    backendCapability.backendLabel,
                )
            }
        }
    // Snapshot & video capture settings
    AdaptiveCompactEntityHeader(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
        title = {
            ThemedSectionTitle(
                title = stringResource(R.string.world_phototools_section_capture_export),
            )
        },
        trailing = {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = LocalLinkpointLook.current.badgeShape,
                containerColor =
                if (offscreenPostEnabled) {
                    cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f)
                } else {
                    cs.themedSurfaceTint(cs.surfaceVariant, alpha = 0.7f)
                },
                borderColor = if (offscreenPostEnabled) {
                    cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                } else {
                    null
                },
                modifier = Modifier.testTag("phototools_backend_capability_chip"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = capabilityLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (offscreenPostEnabled) contentCs.primary else contentCs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                )
            }
        },
    )
    if (!captureStatus.isNullOrBlank()) {
        Text(
            text = captureStatus,
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
    PoseStandControlCard(host = host, tagPrefix = "phototools", showAutoStandToggle = false)
    PhototoolsAvatarQuickPrepCard(host = host)
    PhototoolsCaptureModeSection(
        host = host,
        deviceTier = deviceTier,
        captureMode = captureMode,
        capturing = capturing,
        onSelectCaptureMode = onSelectCaptureMode,
        allowedSnapshotFormats = allowedSnapshotFormats,
        effectiveSnapshotFormat = effectiveSnapshotFormat,
        onSelectFormat = onSelectFormat,
        allowedSnapshotResolutions = allowedSnapshotResolutions,
        effectiveSnapshotResolution = effectiveSnapshotResolution,
        onSelectResolution = onSelectResolution,
        compositionGuideMode = compositionGuideMode,
        onSelectCompositionGuideMode = onSelectCompositionGuideMode,
        showAspectFrameMask = showAspectFrameMask,
        onToggleAspectFrameMask = onToggleAspectFrameMask,
        customSnapshotSize = customSnapshotSize,
        onCustomSnapshotSizeChange = onCustomSnapshotSizeChange,
        showHudInSnapshot = showHudInSnapshot,
        onShowHudInSnapshotChange = onShowHudInSnapshotChange,
        showUiInSnapshot = showUiInSnapshot,
        onShowUiInSnapshotChange = onShowUiInSnapshotChange,
        videoRecordingSupported = videoRecordingSupported,
        videoRecordingState = videoRecordingState,
        videoRecordingStateFlow = videoRecordingStateFlow,
        allowedVideoResolutions = allowedVideoResolutions,
        effectiveVideoResolution = effectiveVideoResolution,
        onSelectVideoResolution = onSelectVideoResolution,
        selectedVideoAudioMode = selectedVideoAudioMode,
        onSelectVideoAudioMode = onSelectVideoAudioMode,
        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
        onSelectReplayWindowSeconds = onSelectReplayWindowSeconds,
        onShareVideoClip = onShareVideoClip,
        effectiveTurnaroundPreset = effectiveTurnaroundPreset,
        onSelectTurnaroundPreset = onSelectTurnaroundPreset,
        turnaroundRlvaBlocked = turnaroundRlvaBlocked,
        turnaroundThermalFallback = turnaroundThermalFallback,
        envLockedByRlva = envLockedByRlva,
        selectedStudioBackdrop = selectedStudioBackdrop,
        onSelectStudioBackdrop = onSelectStudioBackdrop,
        expandedAccordions = expandedAccordions,
        onToggleAccordion = onToggleAccordion,
        videoCaptureMode = videoCaptureMode,
        selectedTimelapseIntervalMs = selectedTimelapseIntervalMs,
        onSelectTimelapseIntervalMs = onSelectTimelapseIntervalMs,
        selectedTimelapseOutputFps = selectedTimelapseOutputFps,
        onSelectTimelapseOutputFps = onSelectTimelapseOutputFps,
        dimScreenDuringTimelapse = dimScreenDuringTimelapse,
        onToggleDimScreenDuringTimelapse = onToggleDimScreenDuringTimelapse,
        skyHyperlapseStartPreset = skyHyperlapseStartPreset,
        onSelectSkyHyperlapseStartPreset = onSelectSkyHyperlapseStartPreset,
        skyHyperlapseEndPreset = skyHyperlapseEndPreset,
        onSelectSkyHyperlapseEndPreset = onSelectSkyHyperlapseEndPreset,
        skyHyperlapseDurationSeconds = skyHyperlapseDurationSeconds,
        onSelectSkyHyperlapseDurationSeconds = onSelectSkyHyperlapseDurationSeconds,
        skyHyperlapseCustomStartAzimuthDeg = skyHyperlapseCustomStartAzimuthDeg,
        onSkyHyperlapseCustomStartAzimuthChange = onSkyHyperlapseCustomStartAzimuthChange,
        skyHyperlapseCustomStartElevationDeg = skyHyperlapseCustomStartElevationDeg,
        onSkyHyperlapseCustomStartElevationChange = onSkyHyperlapseCustomStartElevationChange,
        skyHyperlapseCustomEndAzimuthDeg = skyHyperlapseCustomEndAzimuthDeg,
        onSkyHyperlapseCustomEndAzimuthChange = onSkyHyperlapseCustomEndAzimuthChange,
        skyHyperlapseCustomEndElevationDeg = skyHyperlapseCustomEndElevationDeg,
        onSkyHyperlapseCustomEndElevationChange = onSkyHyperlapseCustomEndElevationChange,
    )
}

@Composable
internal fun PhototoolsCaptureModeSection(
    host: ViewerHost,
    deviceTier: DeviceTier,
    captureMode: PhototoolsCaptureMode,
    capturing: Boolean,
    onSelectCaptureMode: (PhototoolsCaptureMode) -> Unit,
    allowedSnapshotFormats: List<SnapshotFormat>,
    effectiveSnapshotFormat: SnapshotFormat,
    onSelectFormat: (SnapshotFormat) -> Unit,
    allowedSnapshotResolutions: List<SnapshotResolution>,
    effectiveSnapshotResolution: SnapshotResolution,
    onSelectResolution: (SnapshotResolution) -> Unit,
    compositionGuideMode: CompositionGuideMode,
    onSelectCompositionGuideMode: (CompositionGuideMode) -> Unit,
    showAspectFrameMask: Boolean,
    onToggleAspectFrameMask: (Boolean) -> Unit,
    customSnapshotSize: CustomSnapshotSize,
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit,
    showHudInSnapshot: Boolean = false,
    onShowHudInSnapshotChange: (Boolean) -> Unit = {},
    showUiInSnapshot: Boolean = false,
    onShowUiInSnapshotChange: (Boolean) -> Unit = {},
    videoRecordingSupported: Boolean,
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    allowedVideoResolutions: List<VideoResolution>,
    effectiveVideoResolution: VideoResolution,
    onSelectVideoResolution: (VideoResolution) -> Unit,
    selectedVideoAudioMode: VideoAudioMode,
    onSelectVideoAudioMode: (VideoAudioMode) -> Unit,
    selectedReplayWindowSeconds: Int,
    onSelectReplayWindowSeconds: (Int) -> Unit,
    onShareVideoClip: (SavedVideoClip) -> Unit,
    effectiveTurnaroundPreset: TurnaroundPreset = TurnaroundPreset.LOOKBOOK_4,
    onSelectTurnaroundPreset: (TurnaroundPreset) -> Unit = {},
    turnaroundRlvaBlocked: Boolean = false,
    turnaroundThermalFallback: Boolean = false,
    envLockedByRlva: Boolean = false,
    selectedStudioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD,
    onSelectStudioBackdrop: (StudioBackdropMode) -> Unit = {},
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
    videoCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    selectedTimelapseIntervalMs: Long = TimelapseConfig.DEFAULT_INTERVAL_MS,
    onSelectTimelapseIntervalMs: (Long) -> Unit = {},
    selectedTimelapseOutputFps: Int = TimelapseConfig.DEFAULT_OUTPUT_FPS,
    onSelectTimelapseOutputFps: (Int) -> Unit = {},
    dimScreenDuringTimelapse: Boolean = false,
    onToggleDimScreenDuringTimelapse: (Boolean) -> Unit = {},
    skyHyperlapseStartPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.SUNSET,
    onSelectSkyHyperlapseStartPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseEndPreset: SkyHyperlapsePreset = SkyHyperlapsePreset.MIDNIGHT,
    onSelectSkyHyperlapseEndPreset: (SkyHyperlapsePreset) -> Unit = {},
    skyHyperlapseDurationSeconds: Int = 10,
    onSelectSkyHyperlapseDurationSeconds: (Int) -> Unit = {},
    skyHyperlapseCustomStartAzimuthDeg: Float = SkyHyperlapsePreset.SUNSET.azimuthDeg,
    onSkyHyperlapseCustomStartAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomStartElevationDeg: Float = SkyHyperlapsePreset.SUNSET.elevationDeg,
    onSkyHyperlapseCustomStartElevationChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndAzimuthDeg: Float = SkyHyperlapsePreset.MIDNIGHT.azimuthDeg,
    onSkyHyperlapseCustomEndAzimuthChange: (Float) -> Unit = {},
    skyHyperlapseCustomEndElevationDeg: Float = SkyHyperlapsePreset.MIDNIGHT.elevationDeg,
    onSkyHyperlapseCustomEndElevationChange: (Float) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val recordingOrBusy = rememberVideoRecordingBusyState(
        videoRecordingState = videoRecordingState,
        videoRecordingStateFlow = videoRecordingStateFlow,
        includeReplayArmed = false,
    )
    ThemedRadioChipGroup(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        RadioChip(
            selected = captureMode == PhototoolsCaptureMode.PHOTO,
            enabled = !recordingOrBusy,
            onClick = { onSelectCaptureMode(PhototoolsCaptureMode.PHOTO) },
            label = { Text(stringResource(R.string.phototools_mode_photo)) },
            modifier = Modifier.testTag("phototools_mode_photo"),
        )
        RadioChip(
            selected = captureMode == PhototoolsCaptureMode.VIDEO,
            enabled = !capturing,
            onClick = { onSelectCaptureMode(PhototoolsCaptureMode.VIDEO) },
            label = { Text(stringResource(R.string.phototools_mode_video)) },
            modifier = Modifier.testTag("phototools_mode_video"),
        )
        RadioChip(
            selected = captureMode == PhototoolsCaptureMode.LENS,
            enabled = !capturing && !recordingOrBusy,
            onClick = { onSelectCaptureMode(PhototoolsCaptureMode.LENS) },
            label = { Text(stringResource(R.string.phototools_mode_lens)) },
            modifier = Modifier.testTag("phototools_mode_lens"),
        )
        RadioChip(
            selected = captureMode == PhototoolsCaptureMode.TURNAROUND,
            enabled = !capturing && !recordingOrBusy,
            onClick = { onSelectCaptureMode(PhototoolsCaptureMode.TURNAROUND) },
            label = { Text(stringResource(R.string.phototools_mode_turnaround)) },
            modifier = Modifier.testTag("phototools_mode_turnaround"),
        )
    }
    when (captureMode) {
        PhototoolsCaptureMode.PHOTO -> {
            val formatHasOverride = effectiveSnapshotFormat != SnapshotFormat.JPEG ||
                effectiveSnapshotResolution != SnapshotResolution.NATIVE ||
                showHudInSnapshot ||
                showUiInSnapshot
            ThemedAccordionSection(
                title = stringResource(R.string.world_phototools_accordion_format_resolution),
                icon = LinkpointIcons.Media.CameraSnapshot,
                expanded = "capture_format" in expandedAccordions,
                onToggle = { onToggleAccordion("capture_format") },
                hasActiveOverride = formatHasOverride,
                activeBadgeTestTag = "phototools_accordion_active_capture_format",
                modifier = Modifier.testTag("phototools_accordion_capture_format"),
            ) {
                PhototoolsSnapshotFormatAndResolutionRow(
                    allowedSnapshotFormats = allowedSnapshotFormats,
                    effectiveSnapshotFormat = effectiveSnapshotFormat,
                    onSelectFormat = onSelectFormat,
                    allowedSnapshotResolutions = allowedSnapshotResolutions,
                    effectiveSnapshotResolution = effectiveSnapshotResolution,
                    onSelectResolution = onSelectResolution,
                )
                if (effectiveSnapshotResolution == SnapshotResolution.CUSTOM) {
                    CustomSnapshotDimensionsRow(
                        customSize = customSnapshotSize,
                        deviceTier = deviceTier,
                        enabled = !capturing,
                        onCustomSizeChange = onCustomSnapshotSizeChange,
                        testTagPrefix = "phototools",
                        host = host,
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.phototools_show_hud_label),
                        checked = showHudInSnapshot,
                        onCheckedChange = onShowHudInSnapshotChange,
                        modifier = Modifier.testTag("phototools_show_hud_switch"),
                        summary = stringResource(R.string.phototools_show_hud_summary),
                        enabled = !capturing,
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.phototools_show_ui_label),
                        checked = showUiInSnapshot,
                        onCheckedChange = onShowUiInSnapshotChange,
                        modifier = Modifier.testTag("phototools_show_ui_switch"),
                        summary = stringResource(R.string.phototools_show_ui_summary),
                        enabled = !capturing,
                    )
                }
            }
            val guidesHasOverride = compositionGuideMode != CompositionGuideMode.OFF || showAspectFrameMask
            ThemedAccordionSection(
                title = stringResource(R.string.world_phototools_accordion_composition_guides),
                icon = LinkpointIcons.World.TargetCrosshair,
                expanded = "capture_guides" in expandedAccordions,
                onToggle = { onToggleAccordion("capture_guides") },
                hasActiveOverride = guidesHasOverride,
                activeBadgeTestTag = "phototools_accordion_active_capture_guides",
                modifier = Modifier.testTag("phototools_accordion_capture_guides"),
            ) {
                PhototoolsCompositionGuidesRow(
                    guideMode = compositionGuideMode,
                    onSelectGuideMode = onSelectCompositionGuideMode,
                    showAspectFrameMask = showAspectFrameMask,
                    onToggleAspectFrameMask = onToggleAspectFrameMask,
                )
            }
        }

        PhototoolsCaptureMode.LENS -> {
            Text(
                text = stringResource(R.string.phototools_lens_caption),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_lens_caption"),
            )
        }

        PhototoolsCaptureMode.VIDEO -> {
            val videoHasOverride = effectiveVideoResolution != VideoResolution.HD_720P ||
                selectedVideoAudioMode != VideoAudioMode.WORLD_AUDIO ||
                selectedReplayWindowSeconds != VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS ||
                videoCaptureMode != VideoCaptureMode.VIDEO
            ThemedAccordionSection(
                title = stringResource(R.string.world_phototools_accordion_video_replay),
                icon = LinkpointIcons.Media.Video,
                expanded = "capture_video" in expandedAccordions,
                onToggle = { onToggleAccordion("capture_video") },
                hasActiveOverride = videoHasOverride,
                activeBadgeTestTag = "phototools_accordion_active_capture_video",
                modifier = Modifier.testTag("phototools_accordion_capture_video"),
            ) {
                PhototoolsVideoSettingsSection(
                    videoRecordingSupported = videoRecordingSupported,
                    videoRecordingState = videoRecordingState,
                    videoRecordingStateFlow = videoRecordingStateFlow,
                    allowedVideoResolutions = allowedVideoResolutions,
                    effectiveVideoResolution = effectiveVideoResolution,
                    onSelectVideoResolution = onSelectVideoResolution,
                    selectedVideoAudioMode = selectedVideoAudioMode,
                    onSelectVideoAudioMode = onSelectVideoAudioMode,
                    selectedReplayWindowSeconds = selectedReplayWindowSeconds,
                    onSelectReplayWindowSeconds = onSelectReplayWindowSeconds,
                    onShareVideoClip = onShareVideoClip,
                    videoCaptureMode = videoCaptureMode,
                    envLockedByRlva = envLockedByRlva,
                    selectedTimelapseIntervalMs = selectedTimelapseIntervalMs,
                    onSelectTimelapseIntervalMs = onSelectTimelapseIntervalMs,
                    selectedTimelapseOutputFps = selectedTimelapseOutputFps,
                    onSelectTimelapseOutputFps = onSelectTimelapseOutputFps,
                    dimScreenDuringTimelapse = dimScreenDuringTimelapse,
                    onToggleDimScreenDuringTimelapse = onToggleDimScreenDuringTimelapse,
                    skyHyperlapseStartPreset = skyHyperlapseStartPreset,
                    onSelectSkyHyperlapseStartPreset = onSelectSkyHyperlapseStartPreset,
                    skyHyperlapseEndPreset = skyHyperlapseEndPreset,
                    onSelectSkyHyperlapseEndPreset = onSelectSkyHyperlapseEndPreset,
                    skyHyperlapseDurationSeconds = skyHyperlapseDurationSeconds,
                    onSelectSkyHyperlapseDurationSeconds = onSelectSkyHyperlapseDurationSeconds,
                    skyHyperlapseCustomStartAzimuthDeg = skyHyperlapseCustomStartAzimuthDeg,
                    onSkyHyperlapseCustomStartAzimuthChange = onSkyHyperlapseCustomStartAzimuthChange,
                    skyHyperlapseCustomStartElevationDeg = skyHyperlapseCustomStartElevationDeg,
                    onSkyHyperlapseCustomStartElevationChange = onSkyHyperlapseCustomStartElevationChange,
                    skyHyperlapseCustomEndAzimuthDeg = skyHyperlapseCustomEndAzimuthDeg,
                    onSkyHyperlapseCustomEndAzimuthChange = onSkyHyperlapseCustomEndAzimuthChange,
                    skyHyperlapseCustomEndElevationDeg = skyHyperlapseCustomEndElevationDeg,
                    onSkyHyperlapseCustomEndElevationChange = onSkyHyperlapseCustomEndElevationChange,
                )
            }
            val guidesHasOverride = compositionGuideMode != CompositionGuideMode.OFF || showAspectFrameMask
            ThemedAccordionSection(
                title = stringResource(R.string.world_phototools_accordion_composition_guides),
                icon = LinkpointIcons.World.TargetCrosshair,
                expanded = "capture_guides" in expandedAccordions,
                onToggle = { onToggleAccordion("capture_guides") },
                hasActiveOverride = guidesHasOverride,
                activeBadgeTestTag = "phototools_accordion_active_capture_guides",
                modifier = Modifier.testTag("phototools_accordion_capture_guides"),
            ) {
                PhototoolsCompositionGuidesRow(
                    guideMode = compositionGuideMode,
                    onSelectGuideMode = onSelectCompositionGuideMode,
                    showAspectFrameMask = showAspectFrameMask,
                    onToggleAspectFrameMask = onToggleAspectFrameMask,
                )
            }
        }

        PhototoolsCaptureMode.TURNAROUND -> {
            PhototoolsTurnaroundSection(
                effectivePreset = effectiveTurnaroundPreset,
                onSelectPreset = onSelectTurnaroundPreset,
                rlvaBlocked = turnaroundRlvaBlocked,
                thermalFallbackActive = turnaroundThermalFallback,
                constrainedDeviceCapActive = deviceTier == DeviceTier.CONSTRAINED,
                envLockedByRlva = envLockedByRlva,
                selectedBackdrop = selectedStudioBackdrop,
                onSelectBackdrop = onSelectStudioBackdrop,
                allowedSnapshotFormats = allowedSnapshotFormats,
                effectiveSnapshotFormat = effectiveSnapshotFormat,
                onSelectFormat = onSelectFormat,
                capturing = capturing,
            )
        }
    }
}

@Composable
private fun PhototoolsTurnaroundSection(
    effectivePreset: TurnaroundPreset,
    onSelectPreset: (TurnaroundPreset) -> Unit,
    rlvaBlocked: Boolean,
    thermalFallbackActive: Boolean,
    constrainedDeviceCapActive: Boolean = false,
    envLockedByRlva: Boolean = false,
    selectedBackdrop: StudioBackdropMode,
    onSelectBackdrop: (StudioBackdropMode) -> Unit,
    allowedSnapshotFormats: List<SnapshotFormat>,
    effectiveSnapshotFormat: SnapshotFormat,
    onSelectFormat: (SnapshotFormat) -> Unit,
    capturing: Boolean,
) {
    val cs = MaterialTheme.colorScheme

    if (rlvaBlocked) {
        Text(
            text = stringResource(R.string.phototools_turnaround_rlva_blocked),
            style = MaterialTheme.typography.labelSmall,
            color = cs.error,
            modifier = Modifier
                .testTag("phototools_turnaround_rlva_blocked")
                .linkpointPoliteStatus(),
        )
    }

    if (constrainedDeviceCapActive) {
        Text(
            text = stringResource(R.string.phototools_turnaround_constrained_cap),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier
                .testTag("phototools_turnaround_constrained_cap")
                .linkpointPoliteStatus(),
        )
    }

    if (thermalFallbackActive) {
        Text(
            text = stringResource(R.string.phototools_turnaround_thermal_fallback),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier
                .testTag("phototools_turnaround_thermal_fallback")
                .linkpointPoliteStatus(),
        )
    }

    ThemedSectionTitle(title = stringResource(R.string.phototools_turnaround_preset_title))
    val presetCapped = thermalFallbackActive || constrainedDeviceCapActive
    val cappedPresetStateDescription = when {
        thermalFallbackActive -> stringResource(R.string.phototools_turnaround_thermal_fallback)
        constrainedDeviceCapActive -> stringResource(R.string.phototools_turnaround_constrained_cap)
        else -> null
    }
    ThemedSingleSelectChipGroup(
        options = TurnaroundPreset.entries,
        isSelected = { effectivePreset == it },
        onSelect = onSelectPreset,
        optionLabel = { preset ->
            val labelRes = when (preset) {
                TurnaroundPreset.LOOKBOOK_4 -> R.string.phototools_turnaround_preset_4
                TurnaroundPreset.VENDOR_6 -> R.string.phototools_turnaround_preset_6
                TurnaroundPreset.ORBIT_360_8 -> R.string.phototools_turnaround_preset_8
            }
            Text(stringResource(labelRes))
        },
        enabled = !capturing,
        optionEnabled = { preset -> !presetCapped || preset == TurnaroundPreset.LOOKBOOK_4 },
        optionModifier = { preset ->
            Modifier.testTag("phototools_turnaround_preset_${preset.name.lowercase()}")
        },
        optionStateDescription = { preset ->
            if (presetCapped && preset != TurnaroundPreset.LOOKBOOK_4) {
                cappedPresetStateDescription
            } else {
                null
            }
        },
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    )

    ThemedSectionTitle(title = stringResource(R.string.phototools_turnaround_backdrop_title))
    val quickBackdrops = listOf(
        StudioBackdropMode.WORLD,
        StudioBackdropMode.STUDIO_WHITE,
        StudioBackdropMode.STUDIO_BLACK,
        StudioBackdropMode.CHROMA_GREEN,
        StudioBackdropMode.SOFT_SLATE,
    )
    ThemedSingleSelectChipGroup(
        options = quickBackdrops,
        isSelected = { selectedBackdrop == it },
        onSelect = { backdrop ->
            if (!envLockedByRlva) {
                onSelectBackdrop(backdrop)
            }
        },
        optionLabel = { backdrop -> Text(backdrop.label) },
        enabled = !capturing && !envLockedByRlva,
        optionModifier = { backdrop ->
            Modifier.testTag("phototools_turnaround_backdrop_${backdrop.name.lowercase()}")
        },
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    )

    val turnaroundFormats = allowedSnapshotFormats.filter {
        it == SnapshotFormat.PNG || it == SnapshotFormat.JPEG
    }.ifEmpty { listOf(SnapshotFormat.PNG, SnapshotFormat.JPEG) }
    ThemedSingleSelectChipGroup(
        options = turnaroundFormats,
        isSelected = { effectiveSnapshotFormat == it },
        onSelect = onSelectFormat,
        optionLabel = { fmt -> Text(fmt.label) },
        enabled = !capturing,
        optionModifier = { fmt ->
            Modifier.testTag("phototools_turnaround_format_${fmt.name.lowercase()}")
        },
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    )
}

@Composable
internal fun WorldScreenState.WorldPhototoolsDrawer(
    onOpenVisualLens: () -> Unit,
    onHideHud: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val showHudInSnapshot by host.showHudInSnapshot.collectAsStateWithLifecycle()
    val showUiInSnapshot by host.showUiInSnapshot.collectAsStateWithLifecycle()
    PhototoolsDrawer(
        host = host,
        cameraRig = renderer.cameraRig,
        capturing = capturingPhoto,
        captureStatus = captureStatus,
        selectedFormat = selectedSnapshotFormat,
        selectedResolution = selectedSnapshotResolution,
        onSelectFormat = { selectedSnapshotFormat = it },
        onSelectResolution = { selectedSnapshotResolution = it },
        compositionGuideMode = compositionGuideMode,
        onSelectCompositionGuideMode = { compositionGuideMode = it },
        showAspectFrameMask = showAspectFrameMask,
        onToggleAspectFrameMask = { showAspectFrameMask = it },
        customSnapshotSize = customSnapshotSize,
        onCustomSnapshotSizeChange = { customSnapshotSize = it },
        showHudInSnapshot = showHudInSnapshot,
        onShowHudInSnapshotChange = host::setShowHudInSnapshot,
        showUiInSnapshot = showUiInSnapshot,
        onShowUiInSnapshotChange = host::setShowUiInSnapshot,
        onCapture2d = { trigger2dSnapshot() },
        onUploadSnapshotToSl = { triggerUploadSnapshotToSl() },
        onCapture360 = { trigger360Panorama() },
        onOpenEepEditor = {
            if (canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
                activeTool = ActiveWorldTool.EEP_EDITOR
            }
        },
        onOpenVisualLens = onOpenVisualLens,
        onHideHud = onHideHud,
        onCameraChanged = {},
        onClose = onClose,
        embeddedInSheet = true,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        gyroViewfinderState = gyroViewfinderState,
        onToggleGyroViewfinder = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.setEnabled(enabled)
            if (enabled) {
                renderer.cameraRig.beginGyroViewfinder()
            } else {
                renderer.cameraRig.endGyroViewfinder()
            }
        },
        onRecenterGyroViewfinder = {
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.recenter()
        },
        onToggleGyroLock = {
            performHaptic(HapticEffect.CHIP_TAP)
            val nextLocked = !gyroViewfinderState.locked
            if (!nextLocked) {
                renderer.cameraRig.beginGyroViewfinder()
            }
            gyroViewfinder.setLocked(nextLocked)
        },
        onGyroSensitivityChange = { gyroViewfinder.setSensitivity(it) },
        onGyroDutchRollChange = { gyroViewfinder.setDutchRollEnabled(it) },
        captureMode = phototoolsCaptureMode,
        onSelectCaptureMode = { phototoolsCaptureMode = it },
        videoRecordingSupported = renderer.supportsViewportVideoRecording,
        videoRecordingStateFlow = renderer.videoRecordingState,
        studioLightThermalCapActive = studioLightThermalCapActive,
        liveDofFocusDistanceMetersFlow = renderer.liveDofFocusDistanceMeters,
        tapFocusPickMode = dofTapFocusPickMode,
        onToggleTapFocusPickMode = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            dofTapFocusPickMode = enabled
            if (!enabled) {
                dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
            }
        },
        onSelectTapFocusCaptureSlot = { slot ->
            dofTapFocusCaptureSlot = slot
        },
        freezeFrameEnabled = freezeFrameEnabled,
        onToggleFreezeFrame = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            setFreezeFrameEnabled(enabled)
        },
        cameraPassthroughState = cameraPassthroughState,
        cameraPassthroughNotice = cameraPassthroughNotice,
        onSelectStudioBackdrop = ::selectStudioBackdrop,
        onToggleCameraPassthroughLens = ::toggleCameraPassthroughLens,
        onRecenterCameraPassthrough = ::recenterCameraPassthrough,
        onToggleLiveLightMatch = ::toggleLiveLightMatch,
        onResetArCoreAnchor = ::resetArCoreAnchor,
        selectedVideoResolution = selectedVideoResolution,
        onSelectVideoResolution = { selectedVideoResolution = it },
        selectedVideoAudioMode = selectedVideoAudioMode,
        onSelectVideoAudioMode = { selectedVideoAudioMode = it },
        onStartVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            val envLocked = rlvaEnabled && !host.session.rlva.canSetEnvironment()
            val started = when (selectedVideoCaptureMode) {
                VideoCaptureMode.VIDEO -> {
                    renderer.startVideoRecording(
                        resolution = selectedVideoResolution,
                        metadata = currentSnapshotMetadata(),
                        audioMode = selectedVideoAudioMode,
                    )
                }

                VideoCaptureMode.TIMELAPSE -> {
                    timelapseDimScreenDismissed = false
                    renderer.startVideoRecording(
                        resolution = selectedVideoResolution,
                        metadata = currentSnapshotMetadata(),
                        audioMode = VideoAudioMode.MUTE,
                        captureMode = VideoCaptureMode.TIMELAPSE,
                        timelapseConfig = TimelapseConfig(
                            intervalMs = selectedTimelapseIntervalMs,
                            outputFps = selectedTimelapseOutputFps,
                            targetFrameCount = 0,
                        ),
                    )
                }

                VideoCaptureMode.SKY_HYPERLAPSE -> {
                    if (envLocked) {
                        captureStatus = ctx.getString(R.string.phototools_sky_hyperlapse_rlva_locked)
                        false
                    } else {
                        timelapseDimScreenDismissed = false
                        val priorSky = host.phototoolsSkyState.value
                        val targetFrames = (skyHyperlapseDurationSeconds.coerceIn(5, 30) * selectedTimelapseOutputFps)
                            .coerceAtLeast(2)
                        val startAz = if (skyHyperlapseStartPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomStartAzimuthDeg
                        } else {
                            skyHyperlapseStartPreset.azimuthDeg
                        }
                        val startEl = if (skyHyperlapseStartPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomStartElevationDeg
                        } else {
                            skyHyperlapseStartPreset.elevationDeg
                        }
                        val endAz = if (skyHyperlapseEndPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomEndAzimuthDeg
                        } else {
                            skyHyperlapseEndPreset.azimuthDeg
                        }
                        val endEl = if (skyHyperlapseEndPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomEndElevationDeg
                        } else {
                            skyHyperlapseEndPreset.elevationDeg
                        }
                        val endpoints = SkyArcEndpoints(
                            startAzimuthDeg = startAz,
                            startElevationDeg = startEl,
                            endAzimuthDeg = endAz,
                            endElevationDeg = endEl,
                        )
                        val step0 = SkyArcInterpolator.sampleAt(
                            endpoints = endpoints,
                            stepIndex = 0,
                            totalSteps = targetFrames,
                        )
                        skyHyperlapseRestoreState = priorSky
                        host.session.setFixedEnvironment(
                            SkyArcInterpolator.buildSkyForSample(step0),
                            Env.DEFAULT_WATER,
                        )
                        val ok = renderer.startVideoRecording(
                            resolution = selectedVideoResolution,
                            metadata = currentSnapshotMetadata(),
                            audioMode = VideoAudioMode.MUTE,
                            captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
                            timelapseConfig = TimelapseConfig(
                                intervalMs = selectedTimelapseIntervalMs,
                                outputFps = selectedTimelapseOutputFps,
                                targetFrameCount = targetFrames,
                            ),
                            onTimelapseFrameEncoded = { encodedFrames ->
                                if (rlvaEnabled && !host.session.rlva.canSetEnvironment()) {
                                    renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
                                } else if (encodedFrames < targetFrames) {
                                    val nextSample = SkyArcInterpolator.sampleAt(
                                        endpoints = endpoints,
                                        stepIndex = encodedFrames,
                                        totalSteps = targetFrames,
                                    )
                                    host.session.setFixedEnvironment(
                                        SkyArcInterpolator.buildSkyForSample(nextSample),
                                        Env.DEFAULT_WATER,
                                    )
                                }
                            },
                        )
                        if (!ok) {
                            restoreSkyHyperlapseEnvironment()
                        }
                        ok
                    }
                }
            }
            if (started) {
                setFreezeFrameEnabled(false)
            } else {
                performHaptic(HapticEffect.REJECT)
            }
        },
        onStopVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        },
        onShareVideoClip = { clip ->
            performHaptic(HapticEffect.CHIP_TAP)
            val launched = ViewportVideoMediaStore.launchVideoShareIntent(
                context = ctx,
                clip = clip,
                chooserTitle = ctx.getString(R.string.phototools_video_share_chooser),
            )
            if (!launched) {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.phototools_video_share_failed)
            }
        },
        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
        onSelectReplayWindowSeconds = { selectedReplayWindowSeconds = it },
        onArmReplayBuffer = armReplayBufferAction,
        onDisarmReplayBuffer = disarmReplayBufferAction,
        onSaveReplayClip = saveReplayClipAction,
        onPreviewCameraRail = previewCameraRailAction,
        onRecordCameraRail = recordCameraRailAction,
        onStopCameraRail = stopCameraRailAction,
        onOpenPoser = { activeTool = ActiveWorldTool.POSER },
        selectedTurnaroundPreset = selectedTurnaroundPreset,
        onSelectTurnaroundPreset = { selectedTurnaroundPreset = it },
        capturingTurnaround = capturingTurnaround,
        onCaptureTurnaround = { triggerTurnaroundCapture() },
        onCancelTurnaround = { cancelTurnaroundCapture() },
        videoCaptureMode = selectedVideoCaptureMode,
        onSelectVideoCaptureMode = { selectedVideoCaptureMode = it },
        selectedTimelapseIntervalMs = selectedTimelapseIntervalMs,
        onSelectTimelapseIntervalMs = { selectedTimelapseIntervalMs = it },
        selectedTimelapseOutputFps = selectedTimelapseOutputFps,
        onSelectTimelapseOutputFps = { selectedTimelapseOutputFps = it },
        dimScreenDuringTimelapse = dimScreenDuringTimelapse,
        onToggleDimScreenDuringTimelapse = { enabled ->
            dimScreenDuringTimelapse = enabled
            if (enabled) {
                timelapseDimScreenDismissed = false
            }
        },
        skyHyperlapseStartPreset = skyHyperlapseStartPreset,
        onSelectSkyHyperlapseStartPreset = { skyHyperlapseStartPreset = it },
        skyHyperlapseEndPreset = skyHyperlapseEndPreset,
        onSelectSkyHyperlapseEndPreset = { skyHyperlapseEndPreset = it },
        skyHyperlapseDurationSeconds = skyHyperlapseDurationSeconds,
        onSelectSkyHyperlapseDurationSeconds = { skyHyperlapseDurationSeconds = it },
        skyHyperlapseCustomStartAzimuthDeg = skyHyperlapseCustomStartAzimuthDeg,
        onSkyHyperlapseCustomStartAzimuthChange = { skyHyperlapseCustomStartAzimuthDeg = it },
        skyHyperlapseCustomStartElevationDeg = skyHyperlapseCustomStartElevationDeg,
        onSkyHyperlapseCustomStartElevationChange = { skyHyperlapseCustomStartElevationDeg = it },
        skyHyperlapseCustomEndAzimuthDeg = skyHyperlapseCustomEndAzimuthDeg,
        onSkyHyperlapseCustomEndAzimuthChange = { skyHyperlapseCustomEndAzimuthDeg = it },
        skyHyperlapseCustomEndElevationDeg = skyHyperlapseCustomEndElevationDeg,
        onSkyHyperlapseCustomEndElevationChange = { skyHyperlapseCustomEndElevationDeg = it },
        modifier = modifier,
    )
}

@Composable
internal fun PhototoolsAvatarQuickPrepCard(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onForceRebake: () -> Unit = { host.session.rebakeAvatarTextures() },
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val localHoverHeight by host.localHoverHeight.collectAsStateWithLifecycle()
    val actionDispatcher = rememberWorldActionResultDispatcher()
    var rebakeSent by remember { mutableStateOf(false) }
    var rebakeError by remember { mutableStateOf<String?>(null) }

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("phototools_avatar_controls_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.phototools_avatar_controls_title),
                fillMaxWidth = true,
            )
            AdaptiveContentActionRow(
                content = {
                    Text(
                        text = "${stringResource(R.string.world_cam_section_hover)} · ${LocaleFormatters.formatSignedMeters(localHoverHeight)}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        modifier = Modifier.testTag("phototools_hover_height_value"),
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                        enabled = abs(localHoverHeight) > 0.004f,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phototools_hover_height_reset"),
                    ) {
                        Text(stringResource(R.string.hover_height_reset))
                    }
                },
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_cam_section_hover),
                value = localHoverHeight.coerceIn(-2.0f, 2.0f),
                onValueChange = { next ->
                    val snapped = if (abs(next) < 0.015f) 0f else next
                    host.setLocalHoverHeight(snapped)
                },
                valueRange = -2.0f..2.0f,
                valueFormatter = AccessibleControlsDefaults::formatSignedMeters,
                showHeader = false,
                sliderModifier = Modifier.testTag("phototools_hover_height_slider"),
            )
            ThemedButton(
                onClick = {
                    rebakeSent = false
                    rebakeError = null
                    actionDispatcher.dispatchAction(
                        fallbackResId = ViewerResourceBridge.stringResByName(
                            "bom_layer_error_rebake_unavailable",
                            "Unable to rebake avatar textures right now.",
                        ),
                        onSuccess = {
                            rebakeSent = true
                            rebakeError = null
                        },
                        onError = { message ->
                            rebakeSent = false
                            rebakeError = message
                        },
                        block = onForceRebake,
                    )
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_force_rebake"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(look.densityTokens.listSpacing))
                Text(stringResource(R.string.phototools_avatar_force_rebake))
            }
            val rebakeStatusText = when {
                rebakeError != null -> rebakeError
                rebakeSent -> stringResource(R.string.phototools_avatar_rebake_sent)
                else -> null
            }
            if (rebakeStatusText != null) {
                Text(
                    text = rebakeStatusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rebakeError != null) contentCs.error else contentCs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("phototools_rebake_status"),
                )
            }
        }
    }
}
