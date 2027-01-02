package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun PhototoolsVideoSettingsSection(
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
    videoCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    envLockedByRlva: Boolean = false,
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
    val activeVideoState = videoRecordingStateFlow?.collectAsStateWithLifecycle()?.value ?: videoRecordingState
    val cs = MaterialTheme.colorScheme
    val videoControlsEditable = videoRecordingSupported &&
        !activeVideoState.isRecording &&
        !activeVideoState.isReplayArmed &&
        !activeVideoState.isBusy
    val hyperlapseBlockedByRlva = videoCaptureMode == VideoCaptureMode.SKY_HYPERLAPSE && envLockedByRlva
    val hyperlapseControlsEditable = videoControlsEditable && !hyperlapseBlockedByRlva
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        allowedVideoResolutions.forEach { res ->
            ThemedChip(
                selected = effectiveVideoResolution == res,
                enabled = videoControlsEditable,
                onClick = { onSelectVideoResolution(res) },
                label = { Text(stringResource(res.labelRes)) },
                modifier = Modifier.testTag("phototools_video_res_${res.key}"),
            )
        }
    }
    if (videoCaptureMode == VideoCaptureMode.VIDEO) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                selected = selectedVideoAudioMode == VideoAudioMode.WORLD_AUDIO,
                enabled = videoControlsEditable,
                onClick = { onSelectVideoAudioMode(VideoAudioMode.WORLD_AUDIO) },
                label = { Text(stringResource(FeatureWorldToolsR.string.phototools_video_audio_world)) },
                modifier = Modifier.testTag("phototools_video_audio_world"),
            )
            ThemedChip(
                selected = selectedVideoAudioMode == VideoAudioMode.MUTE,
                enabled = videoControlsEditable,
                onClick = { onSelectVideoAudioMode(VideoAudioMode.MUTE) },
                label = { Text(stringResource(FeatureWorldToolsR.string.phototools_video_audio_mute)) },
                modifier = Modifier.testTag("phototools_video_audio_mute"),
            )
        }
        if (!videoRecordingSupported) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.phototools_video_unsupported),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_video_unsupported"),
            )
        } else {
            Text(
                text = stringResource(
                    if (selectedVideoAudioMode == VideoAudioMode.WORLD_AUDIO) {
                        FeatureWorldToolsR.string.phototools_video_fps_note
                    } else {
                        FeatureWorldToolsR.string.phototools_video_fps_note_muted
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_video_caption"),
            )
        }
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(10, 15, 30).forEach { secs ->
                ThemedChip(
                    selected = selectedReplayWindowSeconds == secs,
                    enabled = videoControlsEditable,
                    onClick = { onSelectReplayWindowSeconds(secs) },
                    label = { Text("${secs}s") },
                    modifier = Modifier.testTag("phototools_video_replay_window_${secs}s"),
                )
            }
        }
    } else {
        if (hyperlapseBlockedByRlva) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.phototools_sky_hyperlapse_rlva_locked),
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("phototools_sky_hyperlapse_rlva_locked"),
            )
        }
        Text(
            text = stringResource(FeatureWorldToolsR.string.phototools_timelapse_interval_label),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            TimelapseConfig.INTERVAL_PRESETS_MS.forEach { intervalMs ->
                val label = if (intervalMs < 1_000L) {
                    "0.${intervalMs / 100L}s"
                } else {
                    "${intervalMs / 1_000L}s"
                }
                ThemedChip(
                    selected = selectedTimelapseIntervalMs == intervalMs,
                    enabled = hyperlapseControlsEditable,
                    onClick = { onSelectTimelapseIntervalMs(intervalMs) },
                    label = { Text(label) },
                    modifier = Modifier.testTag("phototools_timelapse_interval_${intervalMs}ms"),
                )
            }
        }
        val hasTimelapseAdvancedOverride = selectedTimelapseOutputFps != TimelapseConfig.DEFAULT_OUTPUT_FPS ||
            dimScreenDuringTimelapse ||
            (
                videoCaptureMode == VideoCaptureMode.SKY_HYPERLAPSE &&
                    (
                        skyHyperlapseDurationSeconds != 10 ||
                            skyHyperlapseStartPreset != SkyHyperlapsePreset.SUNSET ||
                            skyHyperlapseEndPreset != SkyHyperlapsePreset.MIDNIGHT
                        )
                )
        var advancedExpanded by rememberSaveable {
            mutableStateOf(
                isPhototoolsSubPanelSectionDefaultExpanded(
                    PhototoolsSubPanelSectionIds.VIDEO_TIMELAPSE_HYPERLAPSE_ADVANCED,
                ),
            )
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.phototools_timelapse_fps_label),
            expanded = advancedExpanded,
            onToggle = { advancedExpanded = !advancedExpanded },
            modifier = Modifier.testTag("phototools_video_advanced_accordion_header"),
            containerModifier = Modifier.testTag("phototools_video_advanced_accordion"),
            hasActiveOverride = hasTimelapseAdvancedOverride,
            activeBadgeTestTag = "phototools_video_advanced_accordion_override_badge",
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.phototools_timelapse_fps_label),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                TimelapseConfig.OUTPUT_FPS_PRESETS.forEach { fps ->
                    ThemedChip(
                        selected = selectedTimelapseOutputFps == fps,
                        enabled = hyperlapseControlsEditable,
                        onClick = { onSelectTimelapseOutputFps(fps) },
                        label = { Text("$fps fps") },
                        modifier = Modifier.testTag("phototools_timelapse_fps_$fps"),
                    )
                }
            }
            if (videoCaptureMode == VideoCaptureMode.SKY_HYPERLAPSE) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_duration_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    listOf(5, 10, 15, 30).forEach { secs ->
                        ThemedChip(
                            selected = skyHyperlapseDurationSeconds == secs,
                            enabled = hyperlapseControlsEditable,
                            onClick = { onSelectSkyHyperlapseDurationSeconds(secs) },
                            label = { Text("${secs}s") },
                            modifier = Modifier.testTag("phototools_hyperlapse_duration_${secs}s"),
                        )
                    }
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_start_sky_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    SkyHyperlapsePreset.entries.forEach { preset ->
                        ThemedChip(
                            selected = skyHyperlapseStartPreset == preset,
                            enabled = hyperlapseControlsEditable,
                            onClick = { onSelectSkyHyperlapseStartPreset(preset) },
                            label = { Text(stringResource(preset.labelRes())) },
                            modifier = Modifier.testTag("phototools_hyperlapse_start_${preset.name.lowercase()}"),
                        )
                    }
                }
                if (skyHyperlapseStartPreset == SkyHyperlapsePreset.CUSTOM) {
                    ThemedLabeledSlider(
                        label = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_start_azimuth),
                        value = skyHyperlapseCustomStartAzimuthDeg.coerceIn(0f, 360f),
                        onValueChange = onSkyHyperlapseCustomStartAzimuthChange,
                        valueRange = 0f..360f,
                        valueFormatter = { "${it.roundToInt()}°" },
                        enabled = hyperlapseControlsEditable,
                        sliderModifier = Modifier.testTag("phototools_hyperlapse_start_azimuth_slider"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_start_elevation),
                        value = skyHyperlapseCustomStartElevationDeg.coerceIn(-35f, 88f),
                        onValueChange = onSkyHyperlapseCustomStartElevationChange,
                        valueRange = -35f..88f,
                        valueFormatter = { "${it.roundToInt()}°" },
                        enabled = hyperlapseControlsEditable,
                        sliderModifier = Modifier.testTag("phototools_hyperlapse_start_elevation_slider"),
                    )
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_end_sky_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    SkyHyperlapsePreset.entries.forEach { preset ->
                        ThemedChip(
                            selected = skyHyperlapseEndPreset == preset,
                            enabled = hyperlapseControlsEditable,
                            onClick = { onSelectSkyHyperlapseEndPreset(preset) },
                            label = { Text(stringResource(preset.labelRes())) },
                            modifier = Modifier.testTag("phototools_hyperlapse_end_${preset.name.lowercase()}"),
                        )
                    }
                }
                if (skyHyperlapseEndPreset == SkyHyperlapsePreset.CUSTOM) {
                    ThemedLabeledSlider(
                        label = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_end_azimuth),
                        value = skyHyperlapseCustomEndAzimuthDeg.coerceIn(0f, 360f),
                        onValueChange = onSkyHyperlapseCustomEndAzimuthChange,
                        valueRange = 0f..360f,
                        valueFormatter = { "${it.roundToInt()}°" },
                        enabled = hyperlapseControlsEditable,
                        sliderModifier = Modifier.testTag("phototools_hyperlapse_end_azimuth_slider"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(FeatureWorldToolsR.string.phototools_hyperlapse_end_elevation),
                        value = skyHyperlapseCustomEndElevationDeg.coerceIn(-35f, 88f),
                        onValueChange = onSkyHyperlapseCustomEndElevationChange,
                        valueRange = -35f..88f,
                        valueFormatter = { "${it.roundToInt()}°" },
                        enabled = hyperlapseControlsEditable,
                        sliderModifier = Modifier.testTag("phototools_hyperlapse_end_elevation_slider"),
                    )
                }
            }
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.phototools_timelapse_dim_screen_title),
                summary = stringResource(FeatureWorldToolsR.string.phototools_timelapse_dim_screen_summary),
                checked = dimScreenDuringTimelapse,
                onCheckedChange = onToggleDimScreenDuringTimelapse,
                enabled = videoRecordingSupported,
                modifier = Modifier.testTag("phototools_timelapse_dim_screen_switch"),
            )
        }
        if (!videoRecordingSupported) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.phototools_video_unsupported),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_video_unsupported"),
            )
        } else {
            Text(
                text = stringResource(FeatureWorldToolsR.string.phototools_timelapse_muted_note, selectedTimelapseOutputFps),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_timelapse_muted_note"),
            )
        }
        if (activeVideoState.isRecording && activeVideoState.isTimelapseMode) {
            val estLabel = ViewportVideoMediaStore.formatDurationLabel(activeVideoState.estimatedOutputDurationMs)
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.phototools_timelapse_progress_status,
                    activeVideoState.encodedFrames,
                    estLabel,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("phototools_timelapse_progress"),
            )
        }
    }
    if (activeVideoState.isReplayArmed) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.phototools_video_replay_status,
                (activeVideoState.replayBufferedMs / 1_000L).toInt(),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier
                .linkpointPoliteStatus()
                .testTag("phototools_video_replay_status"),
        )
    } else if (activeVideoState.lastBlockReason != null) {
        val blockReason = activeVideoState.lastBlockReason
        if (blockReason != null) {
            Text(
                text = stringResource(blockReason.labelRes()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("phototools_video_block_reason"),
            )
        }
    }
    val savedClip = activeVideoState.lastSavedClip
    if (savedClip != null && !activeVideoState.isRecording && !activeVideoState.isBusy) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_video_share_clip),
            icon = LinkpointIcons.Action.Share,
            onClick = { onShareVideoClip(savedClip) },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_video_share"),
        )
    }
}

@androidx.annotation.StringRes
private fun SkyHyperlapsePreset.labelRes(): Int = when (this) {
    SkyHyperlapsePreset.DAWN -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_dawn
    SkyHyperlapsePreset.MIDDAY -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_midday
    SkyHyperlapsePreset.GOLDEN_HOUR -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_golden_hour
    SkyHyperlapsePreset.SUNSET -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_sunset
    SkyHyperlapsePreset.MIDNIGHT -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_midnight
    SkyHyperlapsePreset.CUSTOM -> FeatureWorldToolsR.string.phototools_hyperlapse_preset_custom
}

@Composable
fun PhototoolsSnapshotFormatAndResolutionRow(
    allowedSnapshotFormats: List<SnapshotFormat>,
    effectiveSnapshotFormat: SnapshotFormat,
    onSelectFormat: (SnapshotFormat) -> Unit,
    allowedSnapshotResolutions: List<SnapshotResolution>,
    effectiveSnapshotResolution: SnapshotResolution,
    onSelectResolution: (SnapshotResolution) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            allowedSnapshotFormats.forEach { fmt ->
                ThemedChip(
                    selected = effectiveSnapshotFormat == fmt,
                    onClick = { onSelectFormat(fmt) },
                    label = { Text(stringResource(fmt.labelRes)) },
                    modifier = Modifier.testTag("phototools_fmt_${fmt.name.lowercase()}"),
                )
            }
        }
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            allowedSnapshotResolutions.forEach { res ->
                ThemedChip(
                    selected = effectiveSnapshotResolution == res,
                    onClick = { onSelectResolution(res) },
                    label = { Text(stringResource(res.labelRes)) },
                    modifier = Modifier.testTag("phototools_res_${res.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
fun PhototoolsCompositionGuidesRow(
    guideMode: CompositionGuideMode,
    onSelectGuideMode: (CompositionGuideMode) -> Unit,
    showAspectFrameMask: Boolean,
    onToggleAspectFrameMask: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.phototools_guides_label),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            CompositionGuideMode.entries.forEach { mode ->
                ThemedChip(
                    selected = guideMode == mode,
                    onClick = { onSelectGuideMode(mode) },
                    label = { Text(stringResource(mode.labelRes)) },
                    modifier = Modifier.testTag("phototools_guide_${mode.name.lowercase()}"),
                )
            }
            ThemedChip(
                selected = showAspectFrameMask,
                onClick = { onToggleAspectFrameMask(!showAspectFrameMask) },
                label = { Text(stringResource(FeatureWorldToolsR.string.phototools_frame_mask_label)) },
                leadingIcon = if (showAspectFrameMask) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.testTag("phototools_frame_mask_chip"),
            )
        }
    }
}

@Composable
fun CustomSnapshotDimensionsRow(
    customSize: CustomSnapshotSize,
    deviceTier: DeviceTier,
    enabled: Boolean,
    onCustomSizeChange: (CustomSnapshotSize) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    host: ViewerHost? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val clamped = remember(customSize, deviceTier) {
        SnapshotCapture.clampCustomSizeForTier(customSize, deviceTier)
    }
    var widthText by remember { mutableStateOf(clamped.width.toString()) }
    var heightText by remember { mutableStateOf(clamped.height.toString()) }
    var widthFocused by remember { mutableStateOf(false) }
    var heightFocused by remember { mutableStateOf(false) }

    LaunchedEffect(clamped.width, widthFocused) {
        if (!widthFocused) {
            widthText = clamped.width.toString()
        }
    }

    LaunchedEffect(clamped.height, heightFocused) {
        if (!heightFocused) {
            heightText = clamped.height.toString()
        }
    }

    fun commitWidthText() {
        val parsed = widthText.toIntOrNull()
        if (parsed == null) {
            widthText = clamped.width.toString()
            return
        }
        val next = SnapshotCapture.constrainCustomDimension(
            current = clamped,
            editedWidth = parsed,
            deviceTier = deviceTier,
        )
        widthText = next.width.toString()
        heightText = next.height.toString()
        if (next != clamped) {
            onCustomSizeChange(next)
        }
    }

    fun commitHeightText() {
        val parsed = heightText.toIntOrNull()
        if (parsed == null) {
            heightText = clamped.height.toString()
            return
        }
        val next = SnapshotCapture.constrainCustomDimension(
            current = clamped,
            editedHeight = parsed,
            deviceTier = deviceTier,
        )
        widthText = next.width.toString()
        heightText = next.height.toString()
        if (next != clamped) {
            onCustomSizeChange(next)
        }
    }

    val fieldModifierBase = if (host != null) {
        Modifier.worldTextInputFocus(host.worldInput)
    } else {
        Modifier
    }

    AdaptiveContentActionRow(
        modifier = modifier.testTag("${testTagPrefix}_custom_dimensions_row"),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        content = {
            ThemedTextField(
                value = widthText,
                onValueChange = { raw ->
                    widthText = raw.filter(Char::isDigit).take(4)
                },
                modifier = Modifier
                    .weight(1f)
                    .then(fieldModifierBase)
                    .onFocusChanged { focusState ->
                        val wasFocused = widthFocused
                        widthFocused = focusState.isFocused
                        if (wasFocused && !focusState.isFocused) {
                            commitWidthText()
                        }
                    }
                    .testTag("${testTagPrefix}_custom_width"),
                enabled = enabled,
                label = { Text(stringResource(FeatureWorldToolsR.string.snapshot_custom_width_label)) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commitWidthText() }),
                singleLine = true,
            )

            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))

            ThemedTextField(
                value = heightText,
                onValueChange = { raw ->
                    heightText = raw.filter(Char::isDigit).take(4)
                },
                modifier = Modifier
                    .weight(1f)
                    .then(fieldModifierBase)
                    .onFocusChanged { focusState ->
                        val wasFocused = heightFocused
                        heightFocused = focusState.isFocused
                        if (wasFocused && !focusState.isFocused) {
                            commitHeightText()
                        }
                    }
                    .testTag("${testTagPrefix}_custom_height"),
                enabled = enabled,
                label = { Text(stringResource(FeatureWorldToolsR.string.snapshot_custom_height_label)) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { commitHeightText() }),
                singleLine = true,
            )
        },
        actions = {
            val lockCd = stringResource(
                if (clamped.lockAspectRatio) {
                    FeatureWorldToolsR.string.snapshot_custom_unlock_aspect_cd
                } else {
                    FeatureWorldToolsR.string.snapshot_custom_lock_aspect_cd
                },
            )
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = look.chipShape,
                containerColor = if (clamped.lockAspectRatio) {
                    cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.20f)
                } else {
                    cs.surfaceContainerLow
                },
                borderColor = if (clamped.lockAspectRatio) cs.primaryContainer else null,
                bevelRaised = !clamped.lockAspectRatio,
                enabled = enabled,
                modifier = Modifier.size(48.dp),
            ) {
                val contentCs = MaterialTheme.colorScheme
                ThemedIconButton(
                    onClick = {
                        onCustomSizeChange(clamped.copy(lockAspectRatio = !clamped.lockAspectRatio))
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { stateDescription = lockCd }
                        .testTag("${testTagPrefix}_custom_lock_aspect"),
                ) {
                    Icon(
                        imageVector = if (clamped.lockAspectRatio) LinkpointIcons.System.Locked else LinkpointIcons.System.Unlocked,
                        contentDescription = lockCd,
                        tint = if (clamped.lockAspectRatio) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            val swapCd = stringResource(FeatureWorldToolsR.string.snapshot_custom_swap_orientation_cd)
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = look.chipShape,
                containerColor = cs.surfaceContainerLow,
                enabled = enabled,
                modifier = Modifier.size(48.dp),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                ThemedIconButton(
                    onClick = {
                        val swapped = SnapshotCapture.swapCustomOrientation(clamped, deviceTier)
                        widthText = swapped.width.toString()
                        heightText = swapped.height.toString()
                        onCustomSizeChange(swapped)
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("${testTagPrefix}_custom_swap_orientation"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.SwapHorizontal,
                        contentDescription = swapCd,
                        tint = frostedCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
    )
}
