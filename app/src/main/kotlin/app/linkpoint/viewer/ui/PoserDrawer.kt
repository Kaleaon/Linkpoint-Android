package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.BvhToAnimEncoder
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PoseFileCodec
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import app.linkpoint.viewer.ui.poser.PoserPublishActions
import app.linkpoint.viewer.ui.poser.PoserPublishDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal const val POSER_SECTION_QUICK_PRESETS = "quick_presets"
internal const val POSER_SECTION_BODY_GROUP_JOINT = "body_group_joint"
internal const val POSER_SECTION_PUBLISH_CAPTURE = "publish_capture"
internal const val POSER_SECTION_TIMELINE = "timeline"
internal const val POSER_SECTION_SPATIAL_ALIGNMENT = "spatial_alignment"
internal const val POSER_SECTION_GROUP_PRESETS = "group_presets"

internal val POSER_ALWAYS_VISIBLE_SECTIONS: List<String> = listOf(
    POSER_SECTION_QUICK_PRESETS,
    POSER_SECTION_BODY_GROUP_JOINT,
)

internal val POSER_DEFAULT_COLLAPSED_SECTIONS: List<String> = listOf(
    POSER_SECTION_PUBLISH_CAPTURE,
    POSER_SECTION_TIMELINE,
    POSER_SECTION_SPATIAL_ALIGNMENT,
    POSER_SECTION_GROUP_PRESETS,
)

internal fun isPoserSectionDefaultExpanded(sectionId: String): Boolean = sectionId in POSER_ALWAYS_VISIBLE_SECTIONS

/**
 * Black Dragon–inspired **Avatar Poser Studio** drawer docked inside the 3D World viewport.
 * Offers grouped body-region tabs, Pitch/Yaw/Roll joint sliders, L↔R mirroring, 4 built-in poses,
 * and persistent custom user pose presets.
 */
@Composable
fun PoserDrawer(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    publishActionsOverride: PoserPublishActions? = null,
    hasCameraHardwareOverride: Boolean? = null,
    cameraPermissionGrantedOverride: Boolean? = null,
    photoPoseDetectorOverride: (suspend (Uri) -> Result<Map<BodyLandmarkType, BodyLandmark3D>>)? = null,
    photoFaceDetectorOverride: (suspend (Uri) -> Result<FaceCaptureFrame?>)? = null,
    liveFaceFrameOverride: FaceCaptureFrame? = null,
    liveCameraPreviewOverride: (@Composable (app.linkpoint.viewer.ui.poser.PoseCaptureMode, Boolean) -> Unit)? = null,
    onLiveCaptureCallbacksReadyOverride: (
        (
            onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
            onDetectionError: (Throwable) -> Unit,
        ) -> Unit
    )? = null,
    selectedGroupOverride: PoseBoneGroup? = null,
    onSelectGroupOverride: ((PoseBoneGroup) -> Unit)? = null,
    selectedBoneOverride: String? = null,
    onSelectBoneOverride: ((String) -> Unit)? = null,
    nearbyAvatarsOverride: List<NearbyAvatar>? = null,
    nearbyComplexityOverride: Map<UUID, AvatarComplexityReport>? = null,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = LocalSnackbarHostState.current
    val selfPoseState by host.avatarPoseState.collectAsStateWithLifecycle()
    val multiPoseState by host.multiAvatarPoseState.collectAsStateWithLifecycle()
    val timelineState by host.avatarPoseTimelineState.collectAsStateWithLifecycle()
    val canUndoPose by host.avatarPoser.canUndo.collectAsStateWithLifecycle()
    val canRedoPose by host.avatarPoser.canRedo.collectAsStateWithLifecycle()
    val customPresets by host.customPosePresets.collectAsStateWithLifecycle()
    val customGroupPresets by host.customGroupPosePresets.collectAsStateWithLifecycle()
    val liveNearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val liveComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }

    val selfAvatarId = host.session.selfId
    val nearbyAvatars = remember(nearbyAvatarsOverride, liveNearbyAvatars, selfAvatarId) {
        (nearbyAvatarsOverride ?: liveNearbyAvatars).filter { it.id != selfAvatarId }
    }
    val complexityByAvatar = nearbyComplexityOverride ?: liveComplexity
    val activeTargetId = multiPoseState.activeTargetAvatarId
    val isSelfTarget =
        activeTargetId == null ||
            activeTargetId == selfAvatarId ||
            activeTargetId == AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
    val effectiveTargetKey =
        if (isSelfTarget) {
            selfAvatarId ?: AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
        } else {
            activeTargetId
        }
    val poseState = if (isSelfTarget) selfPoseState else multiPoseState.poseFor(effectiveTargetKey)
    val activeSpatialOffset = multiPoseState.spatialOffsetFor(effectiveTargetKey)
    val selectedTargetIsJellyDoll = !isSelfTarget && (complexityByAvatar[effectiveTargetKey]?.isJellyDoll == true)
    val stagedAvatarCount = multiPoseState.stagedAvatarCountIncludingSelf(selfAvatarId, selfPoseState)

    LaunchedEffect(timelineState.isPlaying) {
        if (!timelineState.isPlaying) return@LaunchedEffect
        var lastFrameNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    val deltaSec = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    host.avatarPoser.stepTimelinePlayback(deltaSec)
                }
                lastFrameNs = frameNs
            }
        }
    }

    var localSelectedGroup by remember { mutableStateOf(PoseBoneGroup.HEAD_SPINE) }
    var localSelectedBone by remember { mutableStateOf(localSelectedGroup.joints.first().boneName) }
    val selectedGroup = selectedGroupOverride ?: localSelectedGroup
    val selectedBone = selectedBoneOverride ?: localSelectedBone
    var saveName by remember { mutableStateOf("") }
    var groupSaveName by remember { mutableStateOf("") }
    var pendingDeletePreset by remember { mutableStateOf<PosePreset?>(null) }
    var pendingDeleteGroupPreset by remember { mutableStateOf<GroupPosePreset?>(null) }

    val activeJoint = selectedGroup.joints.firstOrNull { it.boneName == selectedBone } ?: selectedGroup.joints.first()
    val currentRot = poseState.rotations[activeJoint.boneName] ?: BoneRotationDeg.ZERO
    val currentPos = poseState.positions[activeJoint.boneName] ?: BonePositionOffset.ZERO
    var transformMode by rememberSaveable { mutableStateOf(PoserTransformMode.ROTATION) }

    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    var publishCaptureExpanded by rememberSaveable {
        mutableStateOf(isPoserSectionDefaultExpanded(POSER_SECTION_PUBLISH_CAPTURE))
    }
    var timelineExpanded by rememberSaveable {
        mutableStateOf(isPoserSectionDefaultExpanded(POSER_SECTION_TIMELINE))
    }
    var spatialAlignmentExpanded by rememberSaveable {
        mutableStateOf(isPoserSectionDefaultExpanded(POSER_SECTION_SPATIAL_ALIGNMENT))
    }
    var groupPresetsExpanded by rememberSaveable {
        mutableStateOf(isPoserSectionDefaultExpanded(POSER_SECTION_GROUP_PRESETS))
    }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }

    val panelSubtitle = when {
        stagedAvatarCount > 1 ->
            pluralStringResource(R.plurals.world_poser_panel_subtitle_staged, stagedAvatarCount, stagedAvatarCount)

        poseState.enabled ->
            pluralStringResource(R.plurals.world_poser_panel_subtitle_active, poseState.activeBoneCount, poseState.activeBoneCount)

        !activeSpatialOffset.isZero ->
            pluralStringResource(R.plurals.world_poser_panel_subtitle_staged, stagedAvatarCount.coerceAtLeast(1), stagedAvatarCount.coerceAtLeast(1))

        else ->
            stringResource(R.string.world_poser_panel_subtitle_idle)
    }

    ThemedToolPanel(
        title = stringResource(R.string.world_poser_panel_title),
        subtitle = panelSubtitle,
        accentColor = cs.secondary,
        onClose = onClose,
        showBody = !collapsed,
        headerActions = {
            ThemedUndoRedoHeaderActions(
                canUndo = canUndoPose,
                canRedo = canRedoPose,
                onUndo = { val _ = host.avatarPoser.undoAvatarPose() },
                onRedo = { val _ = host.avatarPoser.redoAvatarPose() },
                undoTestTag = "poser_undo_button",
                redoTestTag = "poser_redo_button",
            )
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "poser_collapse_toggle",
            )
        },
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        stargateChevronIndex = selectedGroup.ordinal,
        modifier = modifier.testTag("poser_drawer_panel"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            PoserTargetAvatarPickerSection(
                isSelfTarget = isSelfTarget,
                activeTargetId = activeTargetId,
                nearbyAvatars = nearbyAvatars,
                complexityByAvatar = complexityByAvatar,
                selectedTargetIsJellyDoll = selectedTargetIsJellyDoll,
                canShowNames = privacyPolicy.canShowNames,
                onSelectTarget = { host.avatarPoser.selectTargetAvatar(it) },
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(R.string.world_poser_enable_local_title),
                summary =
                if (poseState.activeBoneCount >
                    0
                ) {
                    pluralStringResource(R.plurals.world_poser_bones_posed_locally, poseState.activeBoneCount, poseState.activeBoneCount)
                } else {
                    stringResource(R.string.world_poser_override_joints_summary)
                },
                checked = poseState.enabled,
                onCheckedChange = { host.avatarPoser.setAvatarPoserEnabled(it) },
                modifier = Modifier.testTag("poser_enable_switch"),
            )

            ThemedSwitchRow(
                title = stringResource(R.string.world_poser_mirror_lr_title),
                summary = stringResource(R.string.world_poser_mirror_lr_summary),
                checked = poseState.mirrorSymmetry,
                onCheckedChange = { host.avatarPoser.setAvatarPoserMirror(it) },
                modifier = Modifier.testTag("poser_mirror_switch"),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    label = stringResource(R.string.world_poser_flip_pose_chip),
                    onClick = { host.avatarPoser.flipAvatarPose() },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_flip_pose_chip"),
                )
                ThemedChip(
                    label = stringResource(R.string.world_poser_flip_joint_chip),
                    onClick = { host.avatarPoser.flipAvatarPoseBone(activeJoint.boneName) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_flip_joint_chip"),
                )
                ThemedChip(
                    label = stringResource(R.string.world_poser_symmetrize_lr_chip),
                    onClick = { host.avatarPoser.symmetrizeAvatarPose(leftToRight = true) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_symmetrize_lr_chip"),
                )
                ThemedChip(
                    label = stringResource(R.string.world_poser_symmetrize_rl_chip),
                    onClick = { host.avatarPoser.symmetrizeAvatarPose(leftToRight = false) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_symmetrize_rl_chip"),
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.world_poser_section_quick_presets))
            val builtInPresetEntries = remember {
                AvatarPoser.BUILT_IN_PRESETS.map { preset ->
                    SubViewEntry(id = preset.id, label = preset.name)
                }
            }
            val selectedBuiltInPresetId = AvatarPoser.BUILT_IN_PRESETS
                .firstOrNull { it.name == poseState.activePresetName }
                ?.id
                .orEmpty()
            ThemedSegmentedSubViewBar(
                entries = builtInPresetEntries,
                selectedId = selectedBuiltInPresetId,
                onSelect = { id ->
                    AvatarPoser.BUILT_IN_PRESETS.firstOrNull { it.id == id }?.let { host.avatarPoser.applyPosePreset(it) }
                },
                compact = true,
                hideOnLcars = false,
                testTagProvider = { entry -> "poser_preset_${entry.id}" },
            )

            if (customPresets.isNotEmpty()) {
                val customPresetEntries = remember(customPresets) {
                    customPresets.map { preset ->
                        SubViewEntry(id = preset.id, label = preset.name)
                    }
                }
                val selectedCustomPresetId = customPresets
                    .firstOrNull { it.name == poseState.activePresetName }
                    ?.id
                    .orEmpty()
                ThemedSegmentedSubViewBar(
                    entries = customPresetEntries,
                    selectedId = selectedCustomPresetId,
                    onSelect = { id ->
                        customPresets.firstOrNull { it.id == id }?.let { host.avatarPoser.applyPosePreset(it) }
                    },
                    compact = true,
                    hideOnLcars = false,
                    testTagProvider = { entry -> "poser_preset_${entry.id}" },
                )
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                ) {
                    for (preset in customPresets) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            ThemedIconButton(
                                onClick = { pendingDeletePreset = preset },
                                modifier = Modifier.size(48.dp).testTag("poser_delete_preset_${preset.id}"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(R.string.world_poser_delete_preset_cd, preset.name),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.world_poser_section_body_group_joint))
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (group in PoseBoneGroup.entries) {
                    ThemedChip(
                        selected = selectedGroup == group,
                        onClick = {
                            val firstBone = group.joints.first().boneName
                            if (onSelectGroupOverride != null) {
                                onSelectGroupOverride(group)
                            } else {
                                localSelectedGroup = group
                            }
                            if (onSelectBoneOverride != null) {
                                onSelectBoneOverride(firstBone)
                            } else {
                                localSelectedBone = firstBone
                            }
                        },
                        label = { Text(stringResource(group.labelRes())) },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("poser_group_${group.name.lowercase()}"),
                    )
                }
            }
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (joint in selectedGroup.joints) {
                    ThemedChip(
                        selected = activeJoint.boneName == joint.boneName,
                        onClick = {
                            if (onSelectBoneOverride != null) {
                                onSelectBoneOverride(joint.boneName)
                            } else {
                                localSelectedBone = joint.boneName
                            }
                        },
                        label = { Text(stringResource(joint.labelRes())) },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("poser_joint_${joint.boneName}"),
                    )
                }
            }

            val activeJointLabel = stringResource(activeJoint.labelRes())
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = PoserTransformMode.ROTATION,
                        label = stringResource(R.string.world_poser_transform_rotation),
                        testTag = "poser_transform_mode_rotation",
                    ),
                    ThemedSegmentedOption(
                        value = PoserTransformMode.POSITION,
                        label = stringResource(R.string.world_poser_transform_position),
                        testTag = "poser_transform_mode_position",
                    ),
                ),
                selectedValue = transformMode,
                onSelect = { transformMode = it },
                role = Role.Tab,
                compact = true,
                minTouchTargetHeight = 48.dp,
                containerTestTag = "poser_transform_mode_toggle",
                modifier = Modifier.fillMaxWidth(),
            )
            if (transformMode == PoserTransformMode.ROTATION) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_pitch, activeJointLabel),
                    value = currentRot.pitchDeg,
                    onValueChange = { host.avatarPoser.setAvatarPoseBone(activeJoint.boneName, currentRot.copy(pitchDeg = it)) },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -120f..120f,
                    unit = SliderValueUnit.DEGREES,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_pitch",
                    sliderModifier = Modifier.testTag("poser_pitch_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_yaw, activeJointLabel),
                    value = currentRot.yawDeg,
                    onValueChange = { host.avatarPoser.setAvatarPoseBone(activeJoint.boneName, currentRot.copy(yawDeg = it)) },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -120f..120f,
                    unit = SliderValueUnit.DEGREES,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_yaw",
                    sliderModifier = Modifier.testTag("poser_yaw_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_roll, activeJointLabel),
                    value = currentRot.rollDeg,
                    onValueChange = { host.avatarPoser.setAvatarPoseBone(activeJoint.boneName, currentRot.copy(rollDeg = it)) },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -120f..120f,
                    unit = SliderValueUnit.DEGREES,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_roll",
                    sliderModifier = Modifier.testTag("poser_roll_slider"),
                )
            } else {
                val maxOffsetMm = BonePositionOffset.maxOffsetMetersForBone(activeJoint.boneName) * 1000f
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_pos_x, activeJointLabel),
                    value = currentPos.x * 1000f,
                    onValueChange = {
                        host.avatarPoser.setAvatarPoseBonePosition(
                            activeJoint.boneName,
                            currentPos.copy(x = it / 1000f),
                        )
                    },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -maxOffsetMm..maxOffsetMm,
                    unit = SliderValueUnit.MILLIMETERS,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_pos_x",
                    sliderModifier = Modifier.testTag("poser_pos_x_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_pos_y, activeJointLabel),
                    value = currentPos.y * 1000f,
                    onValueChange = {
                        host.avatarPoser.setAvatarPoseBonePosition(
                            activeJoint.boneName,
                            currentPos.copy(y = it / 1000f),
                        )
                    },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -maxOffsetMm..maxOffsetMm,
                    unit = SliderValueUnit.MILLIMETERS,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_pos_y",
                    sliderModifier = Modifier.testTag("poser_pos_y_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_joint_pos_z, activeJointLabel),
                    value = currentPos.z * 1000f,
                    onValueChange = {
                        host.avatarPoser.setAvatarPoseBonePosition(
                            activeJoint.boneName,
                            currentPos.copy(z = it / 1000f),
                        )
                    },
                    onValueChangeFinished = { host.avatarPoser.commitAvatarPoseEdit() },
                    valueRange = -maxOffsetMm..maxOffsetMm,
                    unit = SliderValueUnit.MILLIMETERS,
                    precisionStep = 1f,
                    defaultValue = 0f,
                    allowDirectInput = true,
                    worldInput = host.worldInput,
                    testTagPrefix = "poser_pos_z",
                    sliderModifier = Modifier.testTag("poser_pos_z_slider"),
                )
            }

            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) {
                ThemedChip(
                    label = stringResource(R.string.world_poser_reset_joint_chip),
                    icon = LinkpointIcons.Action.Restart,
                    onClick = {
                        val previousMulti = multiPoseState
                        val previousSelf = selfPoseState
                        val previousTimeline = timelineState
                        val previousRotations = poseState.rotations
                        val previousPositions = poseState.positions
                        host.avatarPoser.resetAvatarPoseBone(activeJoint.boneName)
                        val updatedPose = host.avatarPoser.activeTargetPoseState()
                        val changed =
                            updatedPose.rotations != previousRotations ||
                                updatedPose.positions != previousPositions ||
                                host.avatarPoseTimelineState.value != previousTimeline
                        if (snack != null && changed) {
                            val msg = ctx.getString(R.string.world_poser_reset_joint_undo, activeJointLabel)
                            val undoLabel = ctx.getString(R.string.shell_undo_action)
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.avatarPoser.restoreMultiAvatarPoseState(
                                        multiState = previousMulti,
                                        selfPose = previousSelf,
                                        timelineState = previousTimeline,
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("poser_reset_joint_button"),
                )
                ThemedChip(
                    label = stringResource(R.string.world_build_studio_scripts_reset_all),
                    icon = LinkpointIcons.Action.Restart,
                    onClick = {
                        val previousPose = poseState
                        val previousTimeline = timelineState
                        host.avatarPoser.resetAvatarPose()
                        if (snack != null && (previousPose.activeBoneCount > 0 || previousTimeline.keyframes.isNotEmpty())) {
                            val msg = ctx.getString(R.string.world_poser_reset_all_undo)
                            val undoLabel = ctx.getString(R.string.shell_undo_action)
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.avatarPoser.restoreAvatarPose(previousPose, previousTimeline)
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("poser_reset_all_button"),
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = saveName,
                    onValueChange = { saveName = it.take(32) },
                    label = { Text(stringResource(R.string.world_poser_save_pose_name)) },
                    singleLine = true,
                    modifier =
                    Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("poser_save_name_input"),
                )
                ThemedButton(
                    onClick = {
                        host.avatarPoser.saveCurrentPosePreset(saveName)
                        saveName = ""
                    },
                    enabled = saveName.isNotBlank() && poseState.activeBoneCount > 0,
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_save_preset_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_poser_save))
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            val hasPublishCaptureOverride = poseState.activeBoneCount > 0 || timelineState.hasAnyActiveBones
            ThemedAccordionSection(
                title = stringResource(R.string.world_poser_section_publish_capture),
                icon = LinkpointIcons.Media.CameraSnapshot,
                expanded = publishCaptureExpanded,
                onToggle = { publishCaptureExpanded = !publishCaptureExpanded },
                hasActiveOverride = hasPublishCaptureOverride,
                activeBadgeTestTag = "poser_accordion_active_publish_capture",
                modifier = Modifier.testTag("poser_accordion_publish_capture"),
            ) {
                PoserPublishAndCaptureSection(
                    host = host,
                    poseState = poseState,
                    timelineState = timelineState,
                    hasActiveBones = hasPublishCaptureOverride,
                    suggestedName = saveName.ifBlank {
                        poseState.activePresetName ?: stringResource(R.string.world_poser_publish_default_name)
                    },
                    suggestedFileBaseName = saveName.ifBlank { poseState.activePresetName ?: "custom_pose" },
                    publishActionsOverride = publishActionsOverride,
                    hasCameraHardwareOverride = hasCameraHardwareOverride,
                    cameraPermissionGrantedOverride = cameraPermissionGrantedOverride,
                    photoPoseDetectorOverride = photoPoseDetectorOverride,
                    photoFaceDetectorOverride = photoFaceDetectorOverride,
                    liveFaceFrameOverride = liveFaceFrameOverride,
                    liveCameraPreviewOverride = liveCameraPreviewOverride,
                    onLiveCaptureCallbacksReadyOverride = onLiveCaptureCallbacksReadyOverride,
                )
            }

            ThemedAccordionSection(
                title = stringResource(R.string.world_poser_timeline_section_title),
                icon = LinkpointIcons.Media.Play,
                expanded = timelineExpanded,
                onToggle = { timelineExpanded = !timelineExpanded },
                hasActiveOverride = timelineState.hasMultiKeyframeTrack || timelineState.isPlaying,
                activeBadgeTestTag = "poser_accordion_active_timeline",
                modifier = Modifier.testTag("poser_accordion_timeline"),
            ) {
                PoserTimelineSection(
                    host = host,
                    timelineState = timelineState,
                    onDeleteKeyframe = { keyframeId ->
                        val previousSelf = selfPoseState
                        val previousTimeline = timelineState
                        host.avatarPoser.deleteTimelineKeyframe(keyframeId)
                        if (snack != null && previousTimeline.keyframes.any { it.id == keyframeId }) {
                            val msg = ctx.getString(R.string.world_poser_timeline_delete_keyframe_undo)
                            val undoLabel = ctx.getString(R.string.shell_undo_action)
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.avatarPoser.restoreAvatarPose(
                                        state = previousSelf,
                                        timelineState = previousTimeline,
                                    )
                                }
                            }
                        }
                    },
                )
            }

            ThemedAccordionSection(
                title = stringResource(R.string.world_poser_section_spatial_alignment),
                icon = LinkpointIcons.Action.MoveObject,
                expanded = spatialAlignmentExpanded,
                onToggle = { spatialAlignmentExpanded = !spatialAlignmentExpanded },
                hasActiveOverride = !activeSpatialOffset.isZero,
                activeBadgeTestTag = "poser_accordion_active_spatial_alignment",
                modifier = Modifier.testTag("poser_accordion_spatial_alignment"),
            ) {
                PoserSpatialAlignmentSection(
                    offset = activeSpatialOffset,
                    hasReferenceAvatar = nearbyAvatars.isNotEmpty(),
                    hasAnyStagedState =
                    stagedAvatarCount > 0 ||
                        !activeSpatialOffset.isZero ||
                        poseState.activeBoneCount > 0 ||
                        timelineState.keyframes.isNotEmpty(),
                    onNudge = { dx, dy, dz, dyaw ->
                        host.avatarPoser.nudgeAvatarSpatialOffset(deltaX = dx, deltaY = dy, deltaZ = dz, deltaYawDeg = dyaw)
                    },
                    onFaceTarget = {
                        val (sourcePos, sourceRot, targetPos) = resolveAlignmentReferenceTransforms(
                            host = host,
                            isSelfTarget = isSelfTarget,
                            activeTargetId = activeTargetId,
                            nearbyAvatars = nearbyAvatars,
                        )
                        host.avatarPoser.faceTargetAvatar(
                            sourcePos = sourcePos,
                            sourceBaseRot = sourceRot,
                            targetPos = targetPos,
                        )
                    },
                    onMatchHeight = {
                        val (sourcePos, _, targetPos) = resolveAlignmentReferenceTransforms(
                            host = host,
                            isSelfTarget = isSelfTarget,
                            activeTargetId = activeTargetId,
                            nearbyAvatars = nearbyAvatars,
                        )
                        host.avatarPoser.matchTargetHeight(
                            sourcePos = sourcePos,
                            targetPos = targetPos,
                        )
                    },
                    onResetTarget = {
                        val previousMulti = multiPoseState
                        val previousSelf = selfPoseState
                        val previousTimeline = timelineState
                        val hasTargetChanges =
                            poseState.activeBoneCount > 0 ||
                                !activeSpatialOffset.isZero ||
                                (isSelfTarget && previousTimeline.keyframes.isNotEmpty())
                        host.avatarPoser.resetTargetAvatar()
                        if (snack != null && hasTargetChanges) {
                            val msg = ctx.getString(R.string.world_poser_reset_target_undo)
                            val undoLabel = ctx.getString(R.string.shell_undo_action)
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.avatarPoser.restoreMultiAvatarPoseState(
                                        multiState = previousMulti,
                                        selfPose = previousSelf,
                                        timelineState = previousTimeline,
                                    )
                                }
                            }
                        }
                    },
                    onResetAllAvatars = {
                        val previousMulti = multiPoseState
                        val previousSelf = selfPoseState
                        val previousTimeline = timelineState
                        host.avatarPoser.resetAllAvatars()
                        if (
                            snack != null &&
                            (
                                previousMulti.stagedAvatarCount > 0 ||
                                    previousSelf.activeBoneCount > 0 ||
                                    previousTimeline.keyframes.isNotEmpty()
                                )
                        ) {
                            val msg = ctx.getString(R.string.world_poser_reset_all_avatars_undo)
                            val undoLabel = ctx.getString(R.string.shell_undo_action)
                            scope.launch {
                                showUndoSnackbar(snack, msg, undoLabel) {
                                    host.avatarPoser.restoreMultiAvatarPoseState(
                                        multiState = previousMulti,
                                        selfPose = previousSelf,
                                        timelineState = previousTimeline,
                                    )
                                }
                            }
                        }
                    },
                )
            }

            ThemedAccordionSection(
                title = stringResource(R.string.world_poser_section_group_presets),
                icon = LinkpointIcons.Avatar.NearbyGroup,
                expanded = groupPresetsExpanded,
                onToggle = { groupPresetsExpanded = !groupPresetsExpanded },
                hasActiveOverride = stagedAvatarCount > 1 || customGroupPresets.isNotEmpty(),
                activeBadgeTestTag = "poser_accordion_active_group_presets",
                modifier = Modifier.testTag("poser_accordion_group_presets"),
            ) {
                PoserGroupPresetsSection(
                    host = host,
                    customGroupPresets = customGroupPresets,
                    groupSaveName = groupSaveName,
                    onGroupSaveNameChange = { groupSaveName = it.take(32) },
                    canSaveGroupPreset = groupSaveName.isNotBlank() && stagedAvatarCount > 0,
                    onApplyGroupPreset = { preset ->
                        val slotAssignments = buildList {
                            add(selfAvatarId ?: AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID)
                            nearbyAvatars.forEach { add(it.id) }
                        }
                        host.avatarPoser.applyGroupPosePreset(preset, slotAssignments)
                    },
                    onSaveGroupPreset = {
                        val participantOrder = buildList {
                            add(selfAvatarId ?: AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID)
                            nearbyAvatars.forEach { add(it.id) }
                        }
                        val _ = host.avatarPoser.saveCurrentGroupPosePreset(groupSaveName, participantOrder)
                        groupSaveName = ""
                    },
                    onRequestDeleteGroupPreset = { pendingDeleteGroupPreset = it },
                )
            }
        }
    }

    pendingDeletePreset?.let { preset ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_poser_confirm_delete_preset_title),
            message = stringResource(R.string.world_poser_confirm_delete_preset_message, preset.name),
            confirmLabel = stringResource(R.string.world_confirm_delete_action),
            onConfirm = {
                pendingDeletePreset = null
                host.avatarPoser.deleteCustomPosePreset(preset.id)
            },
            onDismiss = { pendingDeletePreset = null },
            confirmTestTag = "poser_delete_preset_confirm",
        )
    }

    pendingDeleteGroupPreset?.let { preset ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_poser_confirm_delete_group_preset_title),
            message = stringResource(R.string.world_poser_confirm_delete_group_preset_message, preset.name),
            confirmLabel = stringResource(R.string.world_confirm_delete_action),
            onConfirm = {
                pendingDeleteGroupPreset = null
                host.avatarPoser.deleteCustomGroupPosePreset(preset.id)
            },
            onDismiss = { pendingDeleteGroupPreset = null },
            confirmTestTag = "poser_delete_group_preset_confirm",
        )
    }
}

private enum class PoserTransformMode {
    ROTATION,
    POSITION,
}

private const val POSER_SPATIAL_TRANSLATION_STEP_M = 0.1f
private const val POSER_SPATIAL_YAW_STEP_DEG = 15f
private const val POSER_NEARBY_PICKER_LIMIT = 12

private fun resolveAlignmentReferenceTransforms(
    host: ViewerHost,
    isSelfTarget: Boolean,
    activeTargetId: UUID?,
    nearbyAvatars: List<NearbyAvatar>,
): Triple<Vec3, Quat, Vec3> {
    val scene = host.session.scene
    val selfId = host.session.selfId
    val avatars = scene.avatars()

    fun findTransform(uuid: UUID?): Pair<Vec3, Quat>? {
        if (uuid == null) return null
        val obj = avatars.firstOrNull { it.fullId == uuid } ?: return null
        return scene.worldTransform(obj)
    }

    fun fallbackPosition(uuid: UUID?): Vec3 {
        if (uuid == null) return Vec3.ZERO
        val nearby = nearbyAvatars.firstOrNull { it.id == uuid } ?: return Vec3.ZERO
        return Vec3(nearby.x.toFloat(), nearby.y.toFloat(), nearby.z.toFloat())
    }

    val sourceUuid = if (isSelfTarget) selfId else activeTargetId
    val referenceUuid =
        if (isSelfTarget) {
            nearbyAvatars.firstOrNull()?.id
        } else {
            selfId ?: nearbyAvatars.firstOrNull { it.id != activeTargetId }?.id
        }

    val sourceTransform = findTransform(sourceUuid)
    val sourcePos = sourceTransform?.first ?: fallbackPosition(sourceUuid)
    val sourceRot = sourceTransform?.second ?: Quat.IDENTITY
    val refPos = findTransform(referenceUuid)?.first ?: fallbackPosition(referenceUuid)
    return Triple(sourcePos, sourceRot, refPos)
}

@Composable
private fun PoserTargetAvatarPickerSection(
    isSelfTarget: Boolean,
    activeTargetId: UUID?,
    nearbyAvatars: List<NearbyAvatar>,
    complexityByAvatar: Map<UUID, AvatarComplexityReport>,
    selectedTargetIsJellyDoll: Boolean,
    canShowNames: Boolean = true,
    onSelectTarget: (UUID?) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_poser_section_target_avatar))
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup().testTag("poser_avatar_picker"),
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = isSelfTarget,
            onClick = { onSelectTarget(null) },
            label = { Text(stringResource(R.string.world_poser_target_self)) },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_target_self"),
        )
        for (avatar in nearbyAvatars.take(POSER_NEARBY_PICKER_LIMIT)) {
            val isJellyDoll = complexityByAvatar[avatar.id]?.isJellyDoll == true
            val rawName = avatar.name?.takeIf { it.isNotBlank() } ?: avatar.id.toString().take(8)
            val baseName = RlvaPrivacyRedactor.redactResidentName(
                rawName = rawName,
                policy = RlvaPrivacyPolicy(canShowNames = canShowNames),
            )
            val label =
                if (isJellyDoll) {
                    stringResource(R.string.world_poser_target_jellydoll_badge, baseName)
                } else {
                    baseName
                }
            ThemedChip(
                selected = !isSelfTarget && activeTargetId == avatar.id,
                onClick = { onSelectTarget(avatar.id) },
                label = { Text(label) },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_target_${avatar.id}"),
            )
        }
    }
    if (selectedTargetIsJellyDoll) {
        Text(
            text = stringResource(R.string.world_poser_target_jellydoll_notice),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("poser_target_jellydoll_notice"),
        )
    }
}

@Composable
private fun PoserSpatialAlignmentSection(
    offset: AvatarSpatialOffset,
    hasReferenceAvatar: Boolean,
    hasAnyStagedState: Boolean,
    onNudge: (deltaX: Float, deltaY: Float, deltaZ: Float, deltaYawDeg: Float) -> Unit,
    onFaceTarget: () -> Unit,
    onMatchHeight: () -> Unit,
    onResetTarget: () -> Unit,
    onResetAllAvatars: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("poser_spatial_alignment_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_x),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaX, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_x",
            onDecrease = { onNudge(-POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f, 0f) },
            onIncrease = { onNudge(POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_y),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaY, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_y",
            onDecrease = { onNudge(0f, -POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f) },
            onIncrease = { onNudge(0f, POSER_SPATIAL_TRANSLATION_STEP_M, 0f, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_z),
            formattedValue = LocaleFormatters.formatSignedDecimal(offset.deltaZ, decimals = 2, template = "%s m"),
            tagPrefix = "poser_offset_z",
            onDecrease = { onNudge(0f, 0f, -POSER_SPATIAL_TRANSLATION_STEP_M, 0f) },
            onIncrease = { onNudge(0f, 0f, POSER_SPATIAL_TRANSLATION_STEP_M, 0f) },
        )
        PoserSpatialStepperRow(
            label = stringResource(R.string.world_poser_spatial_offset_yaw),
            formattedValue = stringResource(
                R.string.world_poser_spatial_degrees_value,
                LocaleFormatters.formatSignedDecimal(offset.yawDeg, decimals = 0),
            ),
            tagPrefix = "poser_offset_yaw",
            onDecrease = { onNudge(0f, 0f, 0f, -POSER_SPATIAL_YAW_STEP_DEG) },
            onIncrease = { onNudge(0f, 0f, 0f, POSER_SPATIAL_YAW_STEP_DEG) },
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            ThemedChip(
                label = stringResource(R.string.world_poser_align_face_target),
                icon = LinkpointIcons.Avatar.Profile,
                enabled = hasReferenceAvatar,
                onClick = onFaceTarget,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_align_face_target"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_align_match_height),
                icon = LinkpointIcons.Action.MoveObject,
                enabled = hasReferenceAvatar,
                onClick = onMatchHeight,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_align_match_height"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_reset_target),
                icon = LinkpointIcons.Action.ResetUndo,
                onClick = onResetTarget,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_reset_target_button"),
            )
            ThemedChip(
                label = stringResource(R.string.world_poser_reset_all_avatars),
                icon = LinkpointIcons.Action.ResetUndo,
                enabled = hasAnyStagedState,
                onClick = onResetAllAvatars,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_reset_all_avatars_button"),
            )
        }
    }
}

@Composable
private fun PoserSpatialStepperRow(
    label: String,
    formattedValue: String,
    tagPrefix: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        ThemedIconButton(
            onClick = onDecrease,
            modifier = Modifier.size(48.dp).testTag("${tagPrefix}_dec"),
        ) {
            Icon(
                LinkpointIcons.Action.Decrease,
                contentDescription = stringResource(R.string.world_poser_spatial_dec_cd, label),
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = formattedValue,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("${tagPrefix}_value"),
        )
        ThemedIconButton(
            onClick = onIncrease,
            modifier = Modifier.size(48.dp).testTag("${tagPrefix}_inc"),
        ) {
            Icon(
                LinkpointIcons.Action.Add,
                contentDescription = stringResource(R.string.world_poser_spatial_inc_cd, label),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PoserGroupPresetsSection(
    host: ViewerHost,
    customGroupPresets: List<GroupPosePreset>,
    groupSaveName: String,
    onGroupSaveNameChange: (String) -> Unit,
    canSaveGroupPreset: Boolean,
    onApplyGroupPreset: (GroupPosePreset) -> Unit,
    onSaveGroupPreset: () -> Unit,
    onRequestDeleteGroupPreset: (GroupPosePreset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().testTag("poser_group_presets_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(R.string.world_poser_group_preset_apply_summary),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            for (preset in AvatarPoser.BUILT_IN_GROUP_PRESETS) {
                ThemedChip(
                    label = preset.name,
                    icon = LinkpointIcons.Avatar.NearbyGroup,
                    onClick = { onApplyGroupPreset(preset) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_group_preset_${preset.id}"),
                )
            }
            for (preset in customGroupPresets) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemedChip(
                        label = preset.name,
                        icon = LinkpointIcons.Avatar.NearbyGroup,
                        onClick = { onApplyGroupPreset(preset) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("poser_group_preset_${preset.id}"),
                    )
                    ThemedIconButton(
                        onClick = { onRequestDeleteGroupPreset(preset) },
                        modifier = Modifier.size(48.dp).testTag("poser_delete_group_preset_${preset.id}"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Trash,
                            contentDescription = stringResource(R.string.world_poser_delete_group_preset_cd, preset.name),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = groupSaveName,
                onValueChange = onGroupSaveNameChange,
                label = { Text(stringResource(R.string.world_poser_save_group_preset_name)) },
                singleLine = true,
                modifier =
                Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("poser_save_group_name_input"),
            )
            ThemedButton(
                onClick = onSaveGroupPreset,
                enabled = canSaveGroupPreset,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_save_group_preset_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_poser_save))
            }
        }
    }
}

@Composable
private fun PoserPublishAndCaptureSection(
    host: ViewerHost,
    poseState: AvatarPoseState,
    timelineState: AvatarPoseTimelineState,
    hasActiveBones: Boolean,
    suggestedName: String,
    suggestedFileBaseName: String,
    publishActionsOverride: PoserPublishActions?,
    hasCameraHardwareOverride: Boolean?,
    cameraPermissionGrantedOverride: Boolean?,
    photoPoseDetectorOverride: (suspend (Uri) -> Result<Map<BodyLandmarkType, BodyLandmark3D>>)?,
    photoFaceDetectorOverride: (suspend (Uri) -> Result<FaceCaptureFrame?>)?,
    liveFaceFrameOverride: FaceCaptureFrame?,
    liveCameraPreviewOverride: (@Composable (app.linkpoint.viewer.ui.poser.PoseCaptureMode, Boolean) -> Unit)?,
    onLiveCaptureCallbacksReadyOverride: (
        (
            onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
            onDetectionError: (Throwable) -> Unit,
        ) -> Unit
    )?,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = LocalSnackbarHostState.current
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()

    val showPublishDialog = rememberSaveable { mutableStateOf(false) }
    val showCaptureDialog = rememberSaveable { mutableStateOf(false) }
    val showExportPoseFormatDialog = rememberSaveable { mutableStateOf(false) }

    val handlePoseExportCreated: (Uri, String?, String?) -> Unit = { uri, token, metadata ->
        val boneCount = metadata?.toIntOrNull() ?: 0
        val _ = scope.launch {
            val writeResult = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                    openErrorMessage = ctx.getString(R.string.world_poser_export_open_failed),
                )
            }
            if (snack != null) {
                val msg = writeResult.fold(
                    onSuccess = {
                        ctx.resources.getQuantityString(
                            R.plurals.world_poser_export_pose_success,
                            boneCount,
                            boneCount,
                        )
                    },
                    onFailure = { err ->
                        ctx.getString(
                            R.string.world_poser_export_pose_failed,
                            err.toUserFacingError(ctx, R.string.world_poser_export_io_error, logTag = "PoserDrawer"),
                        )
                    },
                )
                val _ = snack.showSnackbar(msg)
            }
        }
    }

    val exportPoseJsonLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/json",
        onDocumentCreated = handlePoseExportCreated,
    )
    val exportPoseXmlLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/xml",
        onDocumentCreated = handlePoseExportCreated,
    )

    val importPoseLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val _ = scope.launch {
            val readResult = withContext(Dispatchers.IO) {
                SafDocumentReader.readDocument(
                    context = ctx,
                    uri = uri,
                    maxBytes = PoseFileCodec.MAX_POSE_FILE_BYTES,
                )
            }
            when (readResult) {
                is SafDocumentReadResult.TooLarge -> {
                    if (snack != null) {
                        val _ = snack.showSnackbar(ctx.getString(R.string.world_poser_import_pose_too_large))
                    }
                }

                is SafDocumentReadResult.Unreadable -> {
                    if (snack != null) {
                        val _ = snack.showSnackbar(
                            ctx.getString(R.string.world_poser_import_pose_failed, readResult.message),
                        )
                    }
                }

                is SafDocumentReadResult.Success -> {
                    val decodedResult = withContext(Dispatchers.IO) {
                        PoseFileCodec.decode(
                            raw = readResult.bytes.toString(Charsets.UTF_8),
                            fallbackName = readResult.displayName,
                        )
                    }
                    decodedResult.fold(
                        onSuccess = { decoded ->
                            host.avatarPoser.importAvatarPose(
                                rotations = decoded.rotations,
                                positions = decoded.positions,
                                presetName = decoded.name,
                            )
                            if (snack != null) {
                                val loadedCount = decoded.activeBoneCount
                                val msg = if (decoded.skippedBoneCount > 0) {
                                    ctx.resources.getQuantityString(
                                        R.plurals.world_poser_import_pose_success_skipped,
                                        loadedCount,
                                        loadedCount,
                                        decoded.skippedBoneCount,
                                    )
                                } else {
                                    ctx.resources.getQuantityString(
                                        R.plurals.world_poser_import_pose_success,
                                        loadedCount,
                                        loadedCount,
                                    )
                                }
                                val _ = snack.showSnackbar(msg)
                            }
                        },
                        onFailure = { err ->
                            if (snack != null) {
                                val _ = snack.showSnackbar(
                                    ctx.getString(
                                        R.string.world_poser_import_pose_failed,
                                        err.toUserFacingError(ctx, R.string.world_poser_invalid_pose, logTag = "PoserDrawer"),
                                    ),
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    val exportAnimLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/octet-stream",
    ) { uri, token, metadata ->
        val jointCount = metadata?.toIntOrNull() ?: 0
        val _ = scope.launch {
            val writeResult = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                    openErrorMessage = ctx.getString(R.string.world_poser_export_open_failed),
                )
            }
            if (snack != null) {
                val msg = writeResult.fold(
                    onSuccess = { ctx.resources.getQuantityString(R.plurals.world_poser_export_success, jointCount, jointCount) },
                    onFailure = { err ->
                        ctx.getString(
                            R.string.world_poser_export_failed,
                            err.toUserFacingError(ctx, R.string.world_poser_export_io_error, logTag = "PoserDrawer"),
                        )
                    },
                )
                val _ = snack.showSnackbar(msg)
            }
        }
    }

    val publishActions = publishActionsOverride ?: remember(host) {
        object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = host.avatarPoser.compileCurrentPoseAnim(options)

            override suspend fun requestAnimationUploadQuote(
                name: String,
                description: String,
            ): AssetUploadQuote = host.requestPoseAnimationUploadQuote(name, description)

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = host.uploadPoseAnimationAsset(name, animBytes, description, quote)

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {
                host.avatarPoser.finishPublishedPoseUpload(assetId, playInWorld)
            }
        }
    }

    ThemedFlowActionRow(
        horizontalSpacing = 8.dp,
    ) {
        ThemedButton(
            onClick = { showCaptureDialog.value = true },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_capture_pose_button"),
        ) {
            Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.world_poser_capture_pose_action))
        }
        ThemedButton(
            onClick = { showPublishDialog.value = true },
            enabled = hasActiveBones,
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_publish_anim_button"),
        ) {
            Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.world_poser_publish_anim_action))
        }
        ThemedButton(
            onClick = {
                val compiled = runCatching {
                    host.avatarPoser.compileCurrentPoseAnim(PoseAnimExportOptions())
                }.getOrElse { err ->
                    if (snack != null) {
                        scope.launch {
                            val _ = snack.showSnackbar(
                                ctx.getString(
                                    R.string.world_poser_export_failed,
                                    err.toUserFacingError(ctx, R.string.world_poser_invalid_pose, logTag = "PoserDrawer"),
                                ),
                            )
                        }
                    }
                    return@ThemedButton
                }
                val baseName = suggestedFileBaseName
                    .trim()
                    .replace(Regex("[^A-Za-z0-9_-]+"), "_")
                    .trim('_')
                    .ifBlank { "custom_pose" }
                exportAnimLauncher.launchWithStagedBytes(
                    suggestedFileName = "$baseName.anim",
                    bytes = compiled.animBytes,
                    metadata = compiled.jointCount.toString(),
                    onStageFailed = { err ->
                        if (snack != null) {
                            val _ = scope.launch {
                                val _ = snack.showSnackbar(
                                    ctx.getString(
                                        R.string.world_poser_export_failed,
                                        err.toUserFacingError(ctx, R.string.world_poser_export_io_error, logTag = "PoserDrawer"),
                                    ),
                                )
                            }
                        }
                    },
                    onUnavailable = {
                        if (snack != null) {
                            val _ = scope.launch {
                                val _ = snack.showSnackbar(ctx.getString(R.string.picker_file_unavailable))
                            }
                        }
                    },
                )
            },
            enabled = hasActiveBones,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_export_anim_button"),
        ) {
            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.world_poser_export_anim_action))
        }
        ThemedButton(
            onClick = {
                val _ = importPoseLauncher.safeLaunch(
                    arrayOf("application/json", "application/xml", "text/xml", "text/plain", "*/*"),
                ) {
                    if (snack != null) {
                        scope.launch {
                            val _ = snack.showSnackbar(ctx.getString(R.string.picker_file_unavailable))
                        }
                    }
                }
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_import_pose_button"),
        ) {
            Icon(LinkpointIcons.Action.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(R.string.world_poser_import_pose_action))
        }
        ThemedButton(
            onClick = { showExportPoseFormatDialog.value = true },
            enabled = poseState.activeBoneCount > 0,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_export_pose_button"),
        ) {
            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(R.string.world_poser_export_pose_action))
        }
    }

    if (showExportPoseFormatDialog.value) {
        val baseName = suggestedFileBaseName
            .trim()
            .replace(Regex("[^A-Za-z0-9_-]+"), "_")
            .trim('_')
            .ifBlank { "custom_pose" }
        val onPoseStageFailed: (Throwable) -> Unit = { err ->
            if (snack != null) {
                val _ = scope.launch {
                    val _ = snack.showSnackbar(
                        ctx.getString(
                            R.string.world_poser_export_pose_failed,
                            err.toUserFacingError(ctx, R.string.world_poser_export_io_error, logTag = "PoserDrawer"),
                        ),
                    )
                }
            }
        }
        val onPosePickerUnavailable: () -> Unit = {
            if (snack != null) {
                val _ = scope.launch {
                    val _ = snack.showSnackbar(ctx.getString(R.string.picker_file_unavailable))
                }
            }
        }
        ThemedAlertDialog(
            onDismissRequest = { showExportPoseFormatDialog.value = false },
            title = { Text(stringResource(R.string.world_poser_export_pose_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(stringResource(R.string.world_poser_export_pose_dialog_body))
                    ThemedButton(
                        onClick = {
                            showExportPoseFormatDialog.value = false
                            val preset = PosePreset(
                                id = UUID.randomUUID().toString().take(8),
                                name = suggestedName,
                                rotations = poseState.rotations,
                                positions = poseState.positions,
                            )
                            exportPoseJsonLauncher.launchWithStagedText(
                                suggestedFileName = "$baseName.json",
                                content = PoseFileCodec.encodeJson(preset),
                                metadata = poseState.activeBoneCount.toString(),
                                onStageFailed = onPoseStageFailed,
                                onUnavailable = { onPosePickerUnavailable() },
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("poser_export_pose_format_json"),
                    ) {
                        Text(stringResource(R.string.world_poser_export_pose_format_json))
                    }
                    ThemedButton(
                        onClick = {
                            showExportPoseFormatDialog.value = false
                            val xml = PoseFileCodec.encodeFirestormXml(
                                name = suggestedName,
                                rotations = poseState.rotations,
                                positions = poseState.positions,
                            )
                            exportPoseXmlLauncher.launchWithStagedText(
                                suggestedFileName = "$baseName.xml",
                                content = xml,
                                metadata = poseState.activeBoneCount.toString(),
                                onStageFailed = onPoseStageFailed,
                                onUnavailable = { onPosePickerUnavailable() },
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("poser_export_pose_format_xml"),
                    ) {
                        Text(stringResource(R.string.world_poser_export_pose_format_xml))
                    }
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { showExportPoseFormatDialog.value = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_cancel))
                }
            },
        )
    }

    if (showPublishDialog.value) {
        PoserPublishDialog(
            initialName = suggestedName,
            actions = publishActions,
            initialLoop = if (timelineState.hasMultiKeyframeTrack) timelineState.loopEnabled else true,
            onDismiss = { showPublishDialog.value = false },
            onPublished = { uploadedName, _, playedInWorld ->
                showPublishDialog.value = false
                if (snack != null) {
                    val msg = if (playedInWorld) {
                        ctx.getString(R.string.world_poser_publish_success_playing, uploadedName)
                    } else {
                        ctx.getString(R.string.world_poser_publish_success, uploadedName)
                    }
                    scope.launch { val _ = snack.showSnackbar(msg) }
                }
            },
        )
    }

    if (showCaptureDialog.value) {
        PoseCaptureDialog(
            onLandmarksCaptured = { landmarks, mirrorCamera ->
                val result = host.avatarPoser.applyCapturedPoseLandmarks(
                    landmarks = landmarks,
                    options = PoseRetargetOptions(mirrorCamera = mirrorCamera),
                )
                showCaptureDialog.value = false
                if (snack != null) {
                    val msg = if (result.updatedBones.isNotEmpty()) {
                        ctx.resources.getQuantityString(R.plurals.world_poser_capture_success, result.updatedBones.size, result.updatedBones.size)
                    } else {
                        ctx.getString(R.string.world_poser_capture_no_pose)
                    }
                    scope.launch { val _ = snack.showSnackbar(msg) }
                }
            },
            onFaceCaptured = { frame, mirrorCamera ->
                val result = host.avatarPoser.applyCapturedFaceFrame(
                    frame = frame,
                    options = FaceRetargetOptions(mirrorCamera = mirrorCamera),
                )
                showCaptureDialog.value = false
                if (snack != null) {
                    val msg = if (result.updatedBones.isNotEmpty()) {
                        ctx.resources.getQuantityString(R.plurals.world_poser_capture_success, result.updatedBones.size, result.updatedBones.size)
                    } else {
                        ctx.getString(R.string.world_poser_capture_no_face)
                    }
                    scope.launch { val _ = snack.showSnackbar(msg) }
                }
            },
            onMocapClipCaptured = { clipResult ->
                host.avatarPoser.applyProcessedMocapClip(clipResult)
                showCaptureDialog.value = false
                if (snack != null) {
                    val durText = LocaleFormatters.formatDecimal(clipResult.durationSec, decimals = 1)
                    val msg = ctx.resources.getQuantityString(
                        R.plurals.world_poser_capture_clip_imported,
                        clipResult.decimatedKeyframeCount,
                        clipResult.decimatedKeyframeCount,
                        durText,
                    )
                    scope.launch { val _ = snack.showSnackbar(msg) }
                }
            },
            basePoseForRecording = poseState,
            deviceTier = deviceTier,
            trimEvent = host.poserCaptureTrimEvent,
            onDismiss = { showCaptureDialog.value = false },
            hasCameraHardwareOverride = hasCameraHardwareOverride,
            cameraPermissionGrantedOverride = cameraPermissionGrantedOverride,
            hasRequestedCameraPermission = { host.hasRequestedCameraPermission() },
            markCameraPermissionRequested = { host.markCameraPermissionRequested() },
            photoPoseDetector = photoPoseDetectorOverride,
            photoFaceDetector = photoFaceDetectorOverride,
            liveFaceFrameOverride = liveFaceFrameOverride,
            liveCameraPreviewOverride = liveCameraPreviewOverride,
            onLiveCaptureCallbacksReady = onLiveCaptureCallbacksReadyOverride,
        )
    }
}

@Composable
private fun PoserTimelineSection(
    host: ViewerHost,
    timelineState: AvatarPoseTimelineState,
    onDeleteKeyframe: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val keyframes = timelineState.keyframes
    val selectedKf = timelineState.selectedKeyframe
    val durationSec = timelineState.durationSec

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("poser_timeline_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (keyframes.isNotEmpty()) {
            Text(
                text = pluralStringResource(
                    R.plurals.world_poser_timeline_summary,
                    keyframes.size,
                    keyframes.size,
                    LocaleFormatters.formatDecimal(durationSec, decimals = 1),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("poser_timeline_summary_text"),
            )
        }

        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            ThemedButton(
                onClick = { host.avatarPoser.setTimelinePlaying(!timelineState.isPlaying) },
                enabled = timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f,
                variant = if (timelineState.isPlaying) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                checked = timelineState.isPlaying,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_play_button"),
            ) {
                Icon(
                    imageVector = if (timelineState.isPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(
                        if (timelineState.isPlaying) {
                            R.string.world_poser_timeline_pause
                        } else {
                            R.string.world_poser_timeline_play
                        },
                    ),
                )
            }
            ThemedButton(
                onClick = { val _ = host.avatarPoser.addTimelineKeyframe() },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_add_keyframe_button"),
            ) {
                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_poser_timeline_add_keyframe))
            }
            ThemedButton(
                onClick = { val _ = host.avatarPoser.duplicateSelectedTimelineKeyframe() },
                enabled = keyframes.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("poser_timeline_duplicate_keyframe_button"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_poser_timeline_duplicate_keyframe))
            }
            if (selectedKf != null) {
                ThemedButton(
                    onClick = { onDeleteKeyframe(selectedKf.id) },
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_timeline_delete_keyframe_button"),
                ) {
                    Icon(LinkpointIcons.Action.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_poser_timeline_delete_keyframe))
                }
            }
        }

        if (keyframes.isEmpty()) {
            Text(
                text = stringResource(R.string.world_poser_timeline_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("poser_timeline_empty_hint"),
            )
            return@Column
        }

        if (timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f) {
            ThemedLabeledSlider(
                label = stringResource(
                    R.string.world_poser_timeline_scrubber_label,
                    LocaleFormatters.formatDecimal(timelineState.playheadSec, decimals = 2),
                    LocaleFormatters.formatDecimal(durationSec, decimals = 2),
                ),
                value = timelineState.playheadSec.coerceIn(0f, durationSec),
                onValueChange = { host.avatarPoser.scrubTimeline(it) },
                valueRange = 0f..durationSec,
                valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                precisionStep = 0.05f,
                defaultValue = 0f,
                testTagPrefix = "poser_timeline_scrubber",
                sliderModifier = Modifier.testTag("poser_timeline_scrubber"),
            )
        }

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            keyframes.forEachIndexed { idx, kf ->
                ThemedChip(
                    selected = timelineState.selectedKeyframeId == kf.id,
                    onClick = { host.avatarPoser.selectTimelineKeyframe(kf.id) },
                    label = {
                        Text(
                            stringResource(
                                R.string.world_poser_timeline_keyframe_chip,
                                idx + 1,
                                LocaleFormatters.formatDecimal(kf.timeSec, decimals = 1),
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_timeline_keyframe_$idx"),
                )
            }
        }

        if (selectedKf != null) {
            val selectedIndex = keyframes.indexOfFirst { it.id == selectedKf.id }.coerceAtLeast(0)
            AdaptiveContentActionRow(
                modifier = Modifier.fillMaxWidth(),
                content = {
                    Text(
                        text = stringResource(
                            R.string.world_poser_timeline_selected_time,
                            selectedIndex + 1,
                            LocaleFormatters.formatDecimal(selectedKf.timeSec, decimals = 2),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = {
                            host.avatarPoser.moveTimelineKeyframe(
                                selectedKf.id,
                                (selectedKf.timeSec - 0.1f).coerceAtLeast(0f),
                            )
                        },
                        enabled = selectedKf.timeSec > 0f,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("poser_timeline_move_earlier_button"),
                    ) {
                        Text(stringResource(R.string.world_poser_timeline_move_earlier))
                    }
                    ThemedButton(
                        onClick = {
                            host.avatarPoser.moveTimelineKeyframe(
                                selectedKf.id,
                                (selectedKf.timeSec + 0.1f).coerceAtMost(BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC),
                            )
                        },
                        enabled = selectedKf.timeSec < BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("poser_timeline_move_later_button"),
                    ) {
                        Text(stringResource(R.string.world_poser_timeline_move_later))
                    }
                },
            )
        }

        if (timelineState.hasMultiKeyframeTrack && durationSec > 1e-4f) {
            ThemedSwitchRow(
                title = stringResource(R.string.world_poser_timeline_loop_title),
                summary = stringResource(R.string.world_poser_timeline_loop_summary),
                checked = timelineState.loopEnabled,
                onCheckedChange = { host.avatarPoser.setTimelineLoopEnabled(it) },
                modifier = Modifier.testTag("poser_timeline_loop_switch"),
            )
            if (timelineState.loopEnabled) {
                ThemedSwitchRow(
                    title = stringResource(R.string.world_poser_timeline_seamless_loop_title),
                    summary = stringResource(R.string.world_poser_timeline_seamless_loop_summary),
                    checked = timelineState.seamlessLoopBlend,
                    onCheckedChange = { host.avatarPoser.setTimelineSeamlessLoopBlend(it) },
                    modifier = Modifier.testTag("poser_timeline_seamless_loop_switch"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_timeline_loop_in_label),
                    value = timelineState.loopInSec.coerceIn(0f, durationSec),
                    onValueChange = { nextIn ->
                        host.avatarPoser.setTimelineLoopBounds(
                            loopInSec = nextIn,
                            loopOutSec = timelineState.loopOutSec.coerceAtLeast(nextIn),
                        )
                    },
                    valueRange = 0f..durationSec,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                    precisionStep = 0.05f,
                    defaultValue = 0f,
                    testTagPrefix = "poser_timeline_loop_in",
                    sliderModifier = Modifier.testTag("poser_timeline_loop_in_slider"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_poser_timeline_loop_out_label),
                    value = timelineState.loopOutSec.coerceIn(0f, durationSec),
                    onValueChange = { nextOut ->
                        host.avatarPoser.setTimelineLoopBounds(
                            loopInSec = timelineState.loopInSec.coerceAtMost(nextOut),
                            loopOutSec = nextOut,
                        )
                    },
                    valueRange = 0f..durationSec,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)}s" },
                    precisionStep = 0.05f,
                    defaultValue = durationSec,
                    testTagPrefix = "poser_timeline_loop_out",
                    sliderModifier = Modifier.testTag("poser_timeline_loop_out_slider"),
                )
            }
        }
    }
}
