package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRailAnchorPose
import app.linkpoint.core.scene.CameraRailDirection
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraRailPlaybackState
import app.linkpoint.core.scene.CameraRailPreset
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FlycamState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CameraBookmarkCodec
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.xr.GyroViewfinderState
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun PhototoolsCameraTabContent(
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
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    snackbarScope: CoroutineScope = rememberCoroutineScope(),
    onRequestDeleteBookmark: (CameraBookmark) -> Unit = { host.removeCameraBookmark(it.name) },
    onRequestDeleteRail: (CameraRail) -> Unit = { host.removeCameraRail(it.id) },
) {
    val ctx = LocalContext.current
    val bookmarks by host.cameraBookmarks.collectAsStateWithLifecycle()
    val savedRails by host.cameraRails.collectAsStateWithLifecycle()
    val flycamSpeedMetersPerSec by host.flycamSpeedMetersPerSec.collectAsStateWithLifecycle()
    val flycamFeathering by host.flycamFeathering.collectAsStateWithLifecycle()
    val flycamAutoLeveling by host.flycamAutoLeveling.collectAsStateWithLifecycle()
    val railPlaybackState by remember(cameraRig) {
        cameraRig?.railPlaybackFlow
    }?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(CameraRailPlaybackState()) }
    val cs = MaterialTheme.colorScheme
    var cameraResetFeedback by remember(cameraRig) { mutableStateOf(false) }
    if (cameraRig != null) {
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_phototools_section_camera_lens))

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

        if (camMode == CameraMode.FLYCAM) {
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            val flycamSpeedTemplate = stringResource(FeatureWorldToolsR.string.region_border_guard_speed_readout)
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_flycam_speed),
                value = flycamSpeedMetersPerSec,
                onValueChange = { speed ->
                    host.setFlycamSpeedMetersPerSec(speed)
                    cameraRig.flycamSpeedMetersPerSec = speed
                    onCameraChanged()
                },
                valueRange = FlycamState.MIN_SPEED_METERS_PER_SEC..FlycamState.MAX_SPEED_METERS_PER_SEC,
                unit = SliderValueUnit.METERS,
                valueFormatter = { v ->
                    LocaleFormatters.formatDecimal(
                        value = v,
                        decimals = 1,
                        template = flycamSpeedTemplate,
                        locale = activeLocale,
                    )
                },
                sliderModifier = Modifier.testTag("phototools_flycam_speed_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_flycam_feathering),
                value = flycamFeathering,
                onValueChange = { feather ->
                    host.setFlycamFeathering(feather)
                    cameraRig.flycamFeathering = feather
                    onCameraChanged()
                },
                valueRange = FlycamState.MIN_FEATHERING..FlycamState.MAX_FEATHERING,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_flycam_feathering_slider"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_flycam_auto_level_title),
                summary = stringResource(FeatureWorldToolsR.string.world_phototools_flycam_auto_level_summary),
                checked = flycamAutoLeveling,
                onCheckedChange = { enabled ->
                    host.setFlycamAutoLeveling(enabled)
                    cameraRig.flycamAutoLeveling = enabled
                    onCameraChanged()
                },
                modifier = Modifier.testTag("phototools_flycam_auto_level_switch"),
            )
        }

        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_fov),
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
            label = stringResource(FeatureWorldToolsR.string.world_phototools_camera_roll),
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
            label = stringResource(FeatureWorldToolsR.string.phototools_gyro_viewfinder),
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
                text = stringResource(FeatureWorldToolsR.string.phototools_gyro_unavailable),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_gyro_unavailable"),
            )
        } else if (gyroViewfinderState.enabled) {
            Text(
                text = stringResource(
                    if (gyroViewfinderState.locked) {
                        FeatureWorldToolsR.string.phototools_gyro_status_locked
                    } else {
                        FeatureWorldToolsR.string.phototools_gyro_status_live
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
                    label = stringResource(FeatureWorldToolsR.string.phototools_gyro_recenter),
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
                            FeatureWorldToolsR.string.phototools_gyro_locked
                        } else {
                            FeatureWorldToolsR.string.phototools_gyro_lock_framing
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
                label = stringResource(FeatureWorldToolsR.string.phototools_gyro_sensitivity),
                value = gyroViewfinderState.sensitivity,
                onValueChange = onGyroSensitivityChange,
                valueRange = HandheldGyroViewfinderController.MIN_SENSITIVITY..HandheldGyroViewfinderController.MAX_SENSITIVITY,
                unit = SliderValueUnit.MULTIPLIER,
                sliderModifier = Modifier.testTag("phototools_gyro_sensitivity"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.phototools_gyro_dutch_roll_title),
                summary = stringResource(FeatureWorldToolsR.string.phototools_gyro_dutch_roll_summary),
                checked = gyroViewfinderState.dutchRollEnabled,
                onCheckedChange = onGyroDutchRollChange,
                modifier = Modifier.testTag("phototools_gyro_dutch_roll"),
            )
        }

        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_reset_cam),
            icon = LinkpointIcons.Action.ResetUndo,
            onClick = {
                val previous = captureCameraBookmark(
                    cameraRig = cameraRig,
                    name = "undo_reset_cam",
                )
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
                if (snackbarHostState != null) {
                    val msg = ctx.getString(FeatureWorldToolsR.string.world_phototools_reset_cam_undo)
                    val undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action)
                    val _ = snackbarScope.launch {
                        val _ = showUndoSnackbar(snackbarHostState, msg, undoLabel) {
                            cameraRig.applyBookmark(previous)
                            cameraResetFeedback = false
                            onFovDegChange(cameraRig.fovDegrees)
                            onRollDegChange(cameraRig.rollDegrees)
                            if (gyroViewfinderState.enabled) {
                                onRecenterGyroViewfinder()
                            }
                            onCameraChanged()
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("phototools_reset_cam"),
        )

        if (cameraResetFeedback) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_phototools_reset_cam_feedback),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.linkpointPoliteStatus().testTag("phototools_fov_reset_feedback"),
            )
        }

        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_saved_camera_presets),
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
                label = { Text(stringResource(FeatureWorldToolsR.string.world_phototools_camera_preset_name)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("phototools_camera_preset_name_input"),
            )

            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_save_preset),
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
                        actionLabel = stringResource(FeatureWorldToolsR.string.world_phototools_overwrite_preset),
                        entityName = b.name,
                        icon = LinkpointIcons.Action.Save,
                        iconSize = 18.dp,
                        onClick = {
                            val previous = b
                            host.addCameraBookmark(
                                captureCameraBookmark(
                                    cameraRig = cameraRig,
                                    name = b.name,
                                    id = b.id,
                                ),
                            )
                            if (snackbarHostState != null) {
                                val msg = ctx.getString(FeatureWorldToolsR.string.world_phototools_overwrite_bookmark_undo, previous.name)
                                val undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action)
                                val _ = snackbarScope.launch {
                                    val _ = showUndoSnackbar(snackbarHostState, msg, undoLabel) {
                                        host.addCameraBookmark(previous)
                                    }
                                }
                            }
                        },
                        modifier = Modifier.testTag("phototools_overwrite_bookmark_${b.id}"),
                    )
                    ThemedEntityIconButton(
                        actionLabel = stringResource(FeatureWorldToolsR.string.world_phototools_delete_preset),
                        entityName = b.name,
                        icon = LinkpointIcons.Action.Trash,
                        iconSize = 18.dp,
                        onClick = { onRequestDeleteBookmark(b) },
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
            title = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_section),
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
                onDeleteRail = { rail -> onRequestDeleteRail(rail) },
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

@StringRes
private fun CameraRailPreset.labelRes(): Int = when (this) {
    CameraRailPreset.ORBIT_360 -> FeatureWorldToolsR.string.phototools_camera_rail_preset_orbit_360
    CameraRailPreset.ARC_180 -> FeatureWorldToolsR.string.phototools_camera_rail_preset_arc_180
    CameraRailPreset.PEDESTAL_RISE -> FeatureWorldToolsR.string.phototools_camera_rail_preset_pedestal_rise
    CameraRailPreset.DOLLY_PUSH_IN -> FeatureWorldToolsR.string.phototools_camera_rail_preset_dolly_push_in
}

@StringRes
private fun CameraRailDirection.labelRes(): Int = when (this) {
    CameraRailDirection.CLOCKWISE -> FeatureWorldToolsR.string.phototools_camera_rail_direction_cw
    CameraRailDirection.COUNTER_CLOCKWISE -> FeatureWorldToolsR.string.phototools_camera_rail_direction_ccw
}

@Composable
fun PhototoolsCameraRailSection(
    cameraRig: CameraRig?,
    bookmarks: List<CameraBookmark>,
    savedRails: List<CameraRail>,
    railPlaybackState: CameraRailPlaybackState,
    videoRecordingSupported: Boolean,
    videoRecordingBusy: Boolean,
    onSaveRail: (CameraRail) -> Unit,
    onDeleteRail: (CameraRail) -> Unit,
    onPreviewRail: (CameraRail) -> Unit,
    onRecordRail: (CameraRail) -> Unit,
    onStopRail: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var selectedPreset by remember { mutableStateOf<CameraRailPreset?>(null) }
    var draftAnchorPose by remember(cameraRig) { mutableStateOf<CameraRailAnchorPose?>(null) }
    var selectedDirection by remember { mutableStateOf(CameraRailDirection.CLOCKWISE) }
    var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var durationSeconds by remember { mutableFloatStateOf(CameraRail.DEFAULT_DURATION_SECONDS) }
    var selectedEasing by remember { mutableStateOf(CameraRailEasing.EASE_IN_OUT) }

    val bookmarkById = remember(bookmarks) { bookmarks.associateBy { it.id } }
    val selectedKeyframes = remember(selectedIds, bookmarkById) {
        selectedIds.mapNotNull { bookmarkById[it] }.take(CameraRail.MAX_KEYFRAMES)
    }
    val canRunDraft = selectedPreset != null || selectedKeyframes.size >= CameraRail.MIN_KEYFRAMES

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("phototools_camera_rail_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.phototools_camera_rail_section))
        AdaptiveContentActionRow(
            actionsModifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
            content = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_presets_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            },
            actions = {
                for (direction in CameraRailDirection.entries) {
                    ThemedChip(
                        selected = selectedDirection == direction,
                        onClick = { selectedDirection = direction },
                        label = { Text(stringResource(direction.labelRes())) },
                        modifier = Modifier.testTag("phototools_rail_direction_${direction.shortKey}"),
                    )
                }
            },
        )
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (preset in CameraRailPreset.entries) {
                val isSelected = selectedPreset == preset
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        if (isSelected) {
                            selectedPreset = null
                            draftAnchorPose = null
                        } else {
                            selectedPreset = preset
                            selectedIds = emptyList()
                            draftAnchorPose = cameraRig?.captureRailAnchorPose()
                        }
                    },
                    label = { Text(stringResource(preset.labelRes())) },
                    modifier = Modifier.testTag("phototools_rail_preset_${preset.name.lowercase()}"),
                )
            }
        }
        val activePreset = selectedPreset
        Text(
            text = when {
                activePreset != null -> stringResource(
                    FeatureWorldToolsR.string.phototools_camera_rail_preset_selected,
                    stringResource(activePreset.labelRes()),
                    stringResource(selectedDirection.labelRes()),
                )

                selectedKeyframes.isEmpty() -> stringResource(FeatureWorldToolsR.string.phototools_camera_rail_hint)

                else -> stringResource(FeatureWorldToolsR.string.phototools_camera_rail_selected_count, selectedKeyframes.size)
            },
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("phototools_rail_status"),
        )
        if (bookmarks.isNotEmpty()) {
            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                for (bookmark in bookmarks) {
                    val orderIdx = selectedIds.indexOf(bookmark.id)
                    val isSelected = orderIdx >= 0
                    ThemedChip(
                        selected = isSelected,
                        enabled = isSelected || selectedKeyframes.size < CameraRail.MAX_KEYFRAMES,
                        onClick = {
                            selectedPreset = null
                            draftAnchorPose = null
                            selectedIds = if (isSelected) {
                                selectedIds.filterNot { it == bookmark.id }
                            } else {
                                (selectedIds + bookmark.id).take(CameraRail.MAX_KEYFRAMES)
                            }
                        },
                        label = {
                            Text(if (isSelected) "${orderIdx + 1}. ${bookmark.name}" else bookmark.name)
                        },
                        modifier = Modifier.testTag("phototools_rail_keyframe_${bookmark.id}"),
                    )
                }
            }
        }
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_duration),
            value = durationSeconds,
            onValueChange = { durationSeconds = it },
            valueRange = CameraRail.MIN_DURATION_SECONDS..60f,
            unit = SliderValueUnit.INTEGER,
            sliderModifier = Modifier.testTag("phototools_rail_duration_slider"),
        )
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (easing in CameraRailEasing.entries) {
                ThemedChip(
                    selected = selectedEasing == easing,
                    onClick = { selectedEasing = easing },
                    label = { Text(stringResource(easing.labelRes())) },
                    modifier = Modifier.testTag("phototools_rail_easing_${easing.name.lowercase()}"),
                )
            }
        }
        val draftRailName = stringResource(
            FeatureWorldToolsR.string.phototools_camera_rail_default_name,
            savedRails.size + 1,
            durationSeconds.roundToInt(),
        )
        val presetLabelText = activePreset?.let { stringResource(it.labelRes()) }
        val directionLabelText = stringResource(selectedDirection.labelRes())
        fun buildDraftRail(recordOnPlay: Boolean): CameraRail {
            val preset = selectedPreset
            if (preset != null) {
                val basePresetName = "${presetLabelText ?: preset.label} $directionLabelText (${durationSeconds.roundToInt()}s)"
                val presetName = disambiguateCameraRailName(basePresetName, savedRails)
                val anchor = draftAnchorPose ?: cameraRig?.captureRailAnchorPose()?.also { draftAnchorPose = it }
                return if (anchor != null) {
                    preset.buildRailFromAnchor(
                        anchor = anchor,
                        direction = selectedDirection,
                        durationSeconds = durationSeconds,
                        easing = selectedEasing,
                        recordOnPlay = recordOnPlay,
                        name = presetName,
                    )
                } else {
                    preset.buildRail(
                        direction = selectedDirection,
                        durationSeconds = durationSeconds,
                        easing = selectedEasing,
                        recordOnPlay = recordOnPlay,
                        name = presetName,
                    )
                }
            }
            return CameraRail(
                id = UUID.randomUUID().toString(),
                name = disambiguateCameraRailName(draftRailName, savedRails),
                keyframes = selectedKeyframes,
                durationSeconds = durationSeconds,
                easing = selectedEasing,
                recordOnPlay = recordOnPlay,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (railPlaybackState.isPlaying) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_stop),
                    icon = LinkpointIcons.Media.Stop,
                    checked = true,
                    accent = cs.error,
                    onClick = onStopRail,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_rail_stop"),
                )
            } else {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_preview),
                    icon = LinkpointIcons.Media.Play,
                    enabled = canRunDraft,
                    onClick = { if (canRunDraft) onPreviewRail(buildDraftRail(recordOnPlay = false)) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_rail_preview"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_record),
                    icon = LinkpointIcons.Media.Video,
                    enabled = canRunDraft && videoRecordingSupported && !videoRecordingBusy,
                    accent = cs.primary,
                    onClick = { if (canRunDraft) onRecordRail(buildDraftRail(recordOnPlay = true)) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("phototools_rail_record"),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_save),
                icon = LinkpointIcons.Action.Save,
                enabled = canRunDraft,
                onClick = {
                    if (canRunDraft) {
                        onSaveRail(buildDraftRail(recordOnPlay = false))
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_rail_save"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_clear),
                icon = LinkpointIcons.Action.Restart,
                enabled = selectedPreset != null || selectedIds.isNotEmpty(),
                onClick = {
                    selectedPreset = null
                    draftAnchorPose = null
                    selectedIds = emptyList()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_rail_clear"),
            )
        }
        if (savedRails.isNotEmpty()) {
            for (rail in savedRails) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    ThemedChip(
                        label = rail.name,
                        icon = LinkpointIcons.Media.Play,
                        onClick = { onPreviewRail(rail) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("phototools_saved_rail_${rail.id}"),
                    )
                    ThemedEntityIconButton(
                        actionLabel = stringResource(FeatureWorldToolsR.string.phototools_camera_rail_delete),
                        entityName = rail.name,
                        icon = LinkpointIcons.Action.Trash,
                        iconSize = 18.dp,
                        onClick = { onDeleteRail(rail) },
                        modifier = Modifier.testTag("phototools_delete_rail_${rail.id}"),
                    )
                }
            }
        }
    }
}

fun disambiguateCameraRailName(
    baseName: String,
    existingRails: List<CameraRail>,
): String {
    val trimmedBase = baseName.trim()
    val existingLower = existingRails.mapTo(HashSet()) { it.name.trim().lowercase() }
    if (trimmedBase.lowercase() !in existingLower) {
        return trimmedBase
    }
    var suffix = 2
    while (true) {
        val candidate = "$trimmedBase #$suffix"
        if (candidate.lowercase() !in existingLower) {
            return candidate
        }
        suffix++
    }
}
