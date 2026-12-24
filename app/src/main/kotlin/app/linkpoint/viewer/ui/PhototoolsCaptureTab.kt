package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.PoseStandControlCard
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoResolution
import kotlinx.coroutines.flow.StateFlow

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
        }
    PoseStandControlCard(host = host, tagPrefix = "phototools", showAutoStandToggle = false)
    // Snapshot & video capture settings
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(
            title = stringResource(R.string.world_phototools_section_capture_export),
            modifier = Modifier.weight(1f),
        )
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = LocalLinkpointLook.current.badgeShape,
            containerColor =
            if (offscreenPostEnabled) {
                cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f)
            } else {
                cs.surfaceVariant.copy(alpha = 0.7f)
            },
            border = LocalLinkpointLook.current.borderStroke(
                if (offscreenPostEnabled) {
                    cs.subtleContainerTint(ContainerTone.PRIMARY)
                } else {
                    cs.outlineVariant
                },
            ),
            modifier = Modifier.testTag("phototools_backend_capability_chip"),
        ) {
            Text(
                text = capabilityLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (offscreenPostEnabled) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
            )
        }
    }
    if (!captureStatus.isNullOrBlank()) {
        Text(
            text = captureStatus,
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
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
    )
}
