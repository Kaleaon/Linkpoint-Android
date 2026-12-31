package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
) {
    val activeVideoState = videoRecordingStateFlow?.collectAsStateWithLifecycle()?.value ?: videoRecordingState
    val cs = MaterialTheme.colorScheme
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
                activeVideoState.isRecording -> stringResource(FeatureWorldToolsR.string.phototools_video_stop)
                else -> stringResource(FeatureWorldToolsR.string.phototools_video_record)
            }
            ThemedChip(
                label = recordLabel,
                icon = if (activeVideoState.isRecording) LinkpointIcons.Media.Stop else LinkpointIcons.Media.RecordDot,
                checked = activeVideoState.isRecording,
                enabled = videoRecordingSupported && !activeVideoState.isBusy,
                accent = if (activeVideoState.isRecording) cs.error else cs.primary,
                onClick = {
                    if (activeVideoState.isRecording) {
                        onStopVideoRecording()
                    } else if (!activeVideoState.isBusy) {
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
