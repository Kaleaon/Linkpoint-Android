package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun PhototoolsVideoCaptureBarRow(
    videoRecordingSupported: Boolean,
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    onStartVideoRecording: () -> Unit,
    onStopVideoRecording: () -> Unit,
    onArmReplayBuffer: () -> Unit,
    onDisarmReplayBuffer: () -> Unit,
    onSaveReplayClip: () -> Unit,
    onHideHud: () -> Unit,
    videoCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    onSelectVideoCaptureMode: (VideoCaptureMode) -> Unit = {},
    envLockedByRlva: Boolean = false,
) {
    val activeVideoState = videoRecordingStateFlow?.collectAsStateWithLifecycle()?.value ?: videoRecordingState
    val cs = MaterialTheme.colorScheme
    val modeEditable = videoRecordingSupported &&
        !activeVideoState.isRecording &&
        !activeVideoState.isReplayArmed &&
        !activeVideoState.isBusy
    val skyHyperlapseBlocked = videoCaptureMode == VideoCaptureMode.SKY_HYPERLAPSE && envLockedByRlva

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        if (!activeVideoState.isReplayArmed) {
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = VideoCaptureMode.VIDEO,
                        label = stringResource(FeatureWorldToolsR.string.phototools_video_mode_video),
                        enabled = modeEditable,
                        testTag = "phototools_video_mode_video",
                    ),
                    ThemedSegmentedOption(
                        value = VideoCaptureMode.TIMELAPSE,
                        label = stringResource(FeatureWorldToolsR.string.phototools_video_mode_timelapse),
                        enabled = modeEditable,
                        testTag = "phototools_video_mode_timelapse",
                    ),
                    ThemedSegmentedOption(
                        value = VideoCaptureMode.SKY_HYPERLAPSE,
                        label = stringResource(FeatureWorldToolsR.string.phototools_video_mode_sky_hyperlapse),
                        enabled = modeEditable && !envLockedByRlva,
                        testTag = "phototools_video_mode_sky_hyperlapse",
                    ),
                ),
                selectedValue = videoCaptureMode,
                onSelect = { mode ->
                    if (mode != VideoCaptureMode.SKY_HYPERLAPSE || !envLockedByRlva) {
                        onSelectVideoCaptureMode(mode)
                    }
                },
                role = Role.RadioButton,
                compact = true,
            )
        }
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            if (activeVideoState.isReplayArmed) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.phototools_video_replay_armed),
                    icon = LinkpointIcons.Nav.History,
                    checked = true,
                    enabled = videoRecordingSupported && !activeVideoState.isBusy,
                    accent = cs.tertiary,
                    onClick = onDisarmReplayBuffer,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_video_replay_toggle"),
                )
                ThemedChip(
                    label = stringResource(
                        if (activeVideoState.isSavingReplay) {
                            FeatureWorldToolsR.string.phototools_video_replay_saving
                        } else {
                            ViewerResourceBridge.stringResByName("phototools_video_replay_save", "Save Replay")
                        },
                    ),
                    icon = LinkpointIcons.Action.Save,
                    enabled = videoRecordingSupported && !activeVideoState.isSavingReplay,
                    accent = cs.primary,
                    onClick = onSaveReplayClip,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_video_replay_save"),
                )
            } else {
                val recordLabel = when {
                    activeVideoState.isBusy -> stringResource(FeatureWorldToolsR.string.phototools_video_stopping)

                    activeVideoState.isRecording && activeVideoState.isTimelapseMode ->
                        stringResource(FeatureWorldToolsR.string.phototools_video_timelapse_stop)

                    activeVideoState.isRecording -> stringResource(FeatureWorldToolsR.string.phototools_video_stop)

                    videoCaptureMode == VideoCaptureMode.TIMELAPSE ->
                        stringResource(FeatureWorldToolsR.string.phototools_video_timelapse_start)

                    videoCaptureMode == VideoCaptureMode.SKY_HYPERLAPSE ->
                        stringResource(FeatureWorldToolsR.string.phototools_video_hyperlapse_start)

                    else -> stringResource(FeatureWorldToolsR.string.phototools_video_record)
                }
                ThemedChip(
                    label = recordLabel,
                    icon = if (activeVideoState.isRecording) LinkpointIcons.Media.Stop else LinkpointIcons.Media.RecordDot,
                    checked = activeVideoState.isRecording,
                    enabled = videoRecordingSupported && !activeVideoState.isBusy && (activeVideoState.isRecording || !skyHyperlapseBlocked),
                    accent = if (activeVideoState.isRecording) cs.error else cs.primary,
                    onClick = {
                        if (activeVideoState.isRecording) {
                            onStopVideoRecording()
                        } else if (!activeVideoState.isBusy && !skyHyperlapseBlocked) {
                            onStartVideoRecording()
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_video_record_toggle"),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = if (activeVideoState.isRecording) {
                        cs.themedSubtleContainerTint(ContainerTone.ERROR)
                    } else {
                        cs.themedSurfaceTint(cs.surfaceVariant, alpha = 0.65f)
                    },
                    borderColor = if (activeVideoState.isRecording) cs.error else null,
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = ViewportVideoMediaStore.formatDurationLabel(activeVideoState.elapsedMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (activeVideoState.isRecording) contentCs.error else contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .padding(
                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                vertical = LocalLinkpointDensity.current.microSpacing,
                            )
                            .linkpointPoliteStatus()
                            .testTag("phototools_video_timer"),
                    )
                }
                if (videoCaptureMode == VideoCaptureMode.VIDEO) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.phototools_video_replay_arm),
                        icon = LinkpointIcons.Nav.History,
                        checked = false,
                        enabled = videoRecordingSupported && !activeVideoState.isBusy && !activeVideoState.isRecording,
                        accent = cs.tertiary,
                        onClick = onArmReplayBuffer,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phototools_video_replay_toggle"),
                    )
                }
            }
            ThemedIconButton(
                onClick = onHideHud,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("phototools_hide_hud"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.VisibilityOff,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("phototools_action_hide_hud", "Hide HUD")),
                )
            }
        }
    }
}
