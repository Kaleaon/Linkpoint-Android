package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRailPlaybackState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CameraBookmarkCodec
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.xr.GyroViewfinderState
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PhototoolsCameraTabContent(
    host: ViewerHost,
    cameraRig: CameraRig?,
    camMode: CameraMode,
    fovDeg: Float,
    onFovDegChange: (Float) -> Unit,
    rollDeg: Float,
    onRollDegChange: (Float) -> Unit,
    cameraPresetName: String,
    onCameraPresetNameChange: (String) -> Unit,
    gyroViewfinderState: GyroViewfinderState,
    onToggleGyroViewfinder: (Boolean) -> Unit,
    onRecenterGyroViewfinder: () -> Unit,
    onToggleGyroLock: () -> Unit,
    onGyroSensitivityChange: (Float) -> Unit,
    onGyroDutchRollChange: (Boolean) -> Unit,
    videoRecordingSupported: Boolean,
    videoRecordingState: VideoRecordingSnapshot,
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>?,
    onCameraChanged: () -> Unit,
    onPreviewCameraRail: (CameraRail) -> Unit,
    onRecordCameraRail: (CameraRail) -> Unit,
    onStopCameraRail: () -> Unit,
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
) {
    val bookmarks by host.cameraBookmarks.collectAsStateWithLifecycle()
    val savedRails by host.cameraRails.collectAsStateWithLifecycle()
    val railPlaybackState by remember(cameraRig) {
        cameraRig?.railPlaybackFlow
    }?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(CameraRailPlaybackState()) }
    val cs = MaterialTheme.colorScheme
    var cameraResetFeedback by remember(cameraRig) { mutableStateOf(false) }
    if (cameraRig != null) {
        ThemedSectionTitle(stringResource(R.string.world_phototools_section_camera_lens))

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (m in CameraMode.entries) {
                ThemedChip(
                    selected = camMode == m,
                    onClick = {
                        cameraRig.selectMode(m, host.session.bodyYawRadians)
                        onCameraChanged()
                    },
                    label = { Text(stringResource(m.labelRes())) },
                    modifier = Modifier.testTag("phototools_cam_${m.name.lowercase()}"),
                )
            }
        }

        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_fov),
            value = fovDeg,
            onValueChange = {
                cameraResetFeedback = false
                onFovDegChange(it)
                cameraRig.fovDegrees = it
                onCameraChanged()
            },
            valueRange = CameraRig.MIN_FOV_DEGREES..CameraRig.MAX_FOV_DEGREES,
            unit = SliderValueUnit.DEGREES,
            sliderModifier = Modifier.testTag("phototools_fov_slider"),
        )

        ThemedLabeledSlider(
            label = stringResource(R.string.world_phototools_camera_roll),
            value = rollDeg,
            onValueChange = {
                val clamped = it.coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES)
                onRollDegChange(clamped)
                cameraRig.rollDegrees = clamped
                cameraResetFeedback = false
                onCameraChanged()
            },
            valueRange = CameraRig.MIN_ROLL_DEGREES..CameraRig.MAX_ROLL_DEGREES,
            unit = SliderValueUnit.DEGREES,
            valueFormatter = { v -> formatSignedDegrees(v) },
            sliderModifier = Modifier.testTag("phototools_roll_slider"),
        )

        ThemedChip(
            label = stringResource(R.string.phototools_gyro_viewfinder),
            icon = LinkpointIcons.World.Compass,
            checked = gyroViewfinderState.enabled,
            enabled = gyroViewfinderState.hasSensor,
            accent = cs.secondary,
            onClick = { onToggleGyroViewfinder(!gyroViewfinderState.enabled) },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_gyro_toggle"),
        )
        if (!gyroViewfinderState.hasSensor) {
            Text(
                text = stringResource(R.string.phototools_gyro_unavailable),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_gyro_unavailable"),
            )
        } else if (gyroViewfinderState.enabled) {
            Text(
                text = stringResource(
                    if (gyroViewfinderState.locked) {
                        R.string.phototools_gyro_status_locked
                    } else {
                        R.string.phototools_gyro_status_live
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (gyroViewfinderState.locked) cs.tertiary else cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("phototools_gyro_status"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(R.string.phototools_gyro_recenter),
                    icon = LinkpointIcons.World.TargetCrosshair,
                    enabled = !gyroViewfinderState.locked,
                    onClick = onRecenterGyroViewfinder,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_gyro_recenter"),
                )
                ThemedChip(
                    label = stringResource(
                        if (gyroViewfinderState.locked) {
                            R.string.phototools_gyro_locked
                        } else {
                            R.string.phototools_gyro_lock_framing
                        },
                    ),
                    icon = if (gyroViewfinderState.locked) LinkpointIcons.System.Locked else LinkpointIcons.Action.Pin,
                    checked = gyroViewfinderState.locked,
                    accent = cs.tertiary,
                    onClick = onToggleGyroLock,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_gyro_lock"),
                )
            }
            ThemedLabeledSlider(
                label = stringResource(R.string.phototools_gyro_sensitivity),
                value = gyroViewfinderState.sensitivity,
                onValueChange = onGyroSensitivityChange,
                valueRange = HandheldGyroViewfinderController.MIN_SENSITIVITY..HandheldGyroViewfinderController.MAX_SENSITIVITY,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_gyro_sensitivity"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.phototools_gyro_dutch_roll_title),
                summary = stringResource(R.string.phototools_gyro_dutch_roll_summary),
                checked = gyroViewfinderState.dutchRollEnabled,
                onCheckedChange = onGyroDutchRollChange,
                modifier = Modifier.testTag("phototools_gyro_dutch_roll"),
            )
        }

        ThemedChip(
            label = stringResource(R.string.world_phototools_reset_cam),
            icon = LinkpointIcons.Action.ResetUndo,
            onClick = {
                cameraRig.resetToDefault(host.session.bodyYawRadians)
                cameraRig.fovDegrees = 60f
                cameraRig.rollDegrees = 0f
                onFovDegChange(60f)
                onRollDegChange(0f)
                if (gyroViewfinderState.enabled) {
                    onRecenterGyroViewfinder()
                }
                onCameraChanged()
                cameraResetFeedback = true
            },
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("phototools_reset_cam"),
        )

        if (cameraResetFeedback) {
            Text(
                text = stringResource(R.string.world_phototools_reset_cam_feedback),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.linkpointPoliteStatus().testTag("phototools_fov_reset_feedback"),
            )
        }

        ThemedAccordionSection(
            title = stringResource(R.string.world_phototools_saved_camera_presets),
            icon = LinkpointIcons.World.Bookmark,
            expanded = "camera_presets" in expandedAccordions,
            onToggle = { onToggleAccordion("camera_presets") },
            count = bookmarks.size.takeIf { it > 0 },
            hasActiveOverride = bookmarks.isNotEmpty(),
            activeBadgeTestTag = "phototools_accordion_active_camera_presets",
            modifier = Modifier.testTag("phototools_accordion_camera_presets"),
        ) {
            ThemedTextField(
                value = cameraPresetName,
                onValueChange = { onCameraPresetNameChange(it.take(CameraBookmarkCodec.MAX_NAME_LENGTH)) },
                label = { Text(stringResource(R.string.world_phototools_camera_preset_name)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("phototools_camera_preset_name_input"),
            )

            ThemedChip(
                label = stringResource(R.string.world_phototools_save_preset),
                icon = LinkpointIcons.World.Bookmark,
                onClick = {
                    val resolvedName = resolveCameraPresetName(
                        rawInput = cameraPresetName,
                        existingBookmarks = bookmarks,
                        fovDeg = fovDeg,
                        rollDeg = rollDeg,
                    )
                    host.addCameraBookmark(
                        captureCameraBookmark(
                            cameraRig = cameraRig,
                            name = resolvedName,
                        ),
                    )
                    onCameraPresetNameChange("")
                },
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("phototools_save_bookmark"),
            )

            for (b in bookmarks) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    ThemedChip(
                        label = b.name,
                        onClick = {
                            cameraRig.applyBookmark(b)
                            cameraResetFeedback = false
                            onFovDegChange(cameraRig.fovDegrees)
                            onRollDegChange(cameraRig.rollDegrees)
                            if (gyroViewfinderState.enabled) {
                                onRecenterGyroViewfinder()
                            }
                            onCameraChanged()
                        },
                        modifier = Modifier.weight(1f).testTag("phototools_saved_bookmark_${b.id}"),
                    )
                    ThemedEntityIconButton(
                        actionLabel = stringResource(R.string.world_phototools_overwrite_preset),
                        entityName = b.name,
                        icon = LinkpointIcons.Action.Save,
                        iconSize = 18.dp,
                        onClick = {
                            host.addCameraBookmark(
                                captureCameraBookmark(
                                    cameraRig = cameraRig,
                                    name = b.name,
                                    id = b.id,
                                ),
                            )
                        },
                        modifier = Modifier.testTag("phototools_overwrite_bookmark_${b.id}"),
                    )
                    ThemedEntityIconButton(
                        actionLabel = stringResource(R.string.world_phototools_delete_preset),
                        entityName = b.name,
                        icon = LinkpointIcons.Action.Trash,
                        iconSize = 18.dp,
                        onClick = { host.removeCameraBookmark(b.name) },
                        modifier = Modifier.testTag("phototools_delete_bookmark_${b.id}"),
                    )
                }
            }
        }

        val videoRecordingBusy = rememberVideoRecordingBusyState(
            videoRecordingState = videoRecordingState,
            videoRecordingStateFlow = videoRecordingStateFlow,
            includeReplayArmed = true,
        )
        ThemedAccordionSection(
            title = stringResource(R.string.phototools_camera_rail_section),
            icon = LinkpointIcons.Media.Video,
            expanded = "camera_rail" in expandedAccordions,
            onToggle = { onToggleAccordion("camera_rail") },
            count = savedRails.size.takeIf { it > 0 },
            hasActiveOverride = savedRails.isNotEmpty() || railPlaybackState.isPlaying,
            activeBadgeTestTag = "phototools_accordion_active_camera_rail",
            modifier = Modifier.testTag("phototools_accordion_camera_rail"),
        ) {
            PhototoolsCameraRailSection(
                cameraRig = cameraRig,
                bookmarks = bookmarks,
                savedRails = savedRails,
                railPlaybackState = railPlaybackState,
                videoRecordingSupported = videoRecordingSupported,
                videoRecordingBusy = videoRecordingBusy,
                onSaveRail = { rail -> host.addCameraRail(rail) },
                onDeleteRail = { id -> host.removeCameraRail(id) },
                onPreviewRail = { rail ->
                    val _ = cameraRig.startCameraRail(
                        rail = rail,
                        recordingActive = false,
                        restorePoseOnEnd = true,
                    )
                    onPreviewCameraRail(rail)
                },
                onRecordRail = onRecordCameraRail,
                onStopRail = {
                    cameraRig.cancelCameraRail()
                    onStopCameraRail()
                },
            )
        }
    }
}
