package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AttachmentBodyZone
import app.linkpoint.core.scene.AttachmentCameraFraming
import app.linkpoint.core.scene.AttachmentCameraFramingSolver
import app.linkpoint.core.scene.AttachmentFitterPermissionEvaluator
import app.linkpoint.core.scene.AttachmentFitterSessionHistory
import app.linkpoint.core.scene.AttachmentLocalTransform
import app.linkpoint.core.scene.AttachmentSymmetry
import app.linkpoint.core.scene.AttachmentTransformCommitThrottler
import app.linkpoint.core.scene.FitterCameraAngle
import app.linkpoint.core.scene.FitterTransformMode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.data.AttachmentFitPreset
import app.linkpoint.viewer.data.AttachmentFitPresetStore
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.Locale
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private val MOVE_STEPS_METERS = listOf(0.001f to "1mm", 0.005f to "5mm", 0.01f to "1cm")
private val ROTATE_STEPS_DEGREES = listOf(1f to "1°", 5f to "5°", 15f to "15°")
private val SCALE_STEPS_METERS = listOf(0.001f to "1mm", 0.005f to "5mm", 0.01f to "1cm")

/**
 * Dedicated Attachment Fitter & Symmetry Mirror Studio docked to the lower 40% of the portrait
 * viewport so the upper 60% keeps the auto-framed avatar body zone unobstructed.
 */
@Composable
fun AttachmentFitterStudioSheet(
    backend: BuildMutationBackend,
    attachment: SimObject,
    attachmentName: String,
    inspectInfo: ObjectInspectInfo?,
    pairedAttachment: SimObject?,
    pairedInspectInfo: ObjectInspectInfo?,
    rlvaEngine: RlvaEngine?,
    presetStore: AttachmentFitPresetStore?,
    avatarPosition: Vec3,
    avatarYawRadians: Float,
    poseFrozen: Boolean,
    onTogglePoseFrozen: (Boolean) -> Unit,
    onApplyCameraFraming: (AttachmentCameraFraming) -> Unit,
    onCopyMirroredTransform: (BuildTransformClipboard) -> Unit,
    onOpenBuildStudio: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    val density = LocalLinkpointDensity.current
    val isHud = AttachmentPoints.isHud(attachment.attachmentPoint)
    val pointName = AttachmentPoints.nameOf(attachment.attachmentPoint)
    val pairedPointId = AttachmentSymmetry.pairedPointOf(attachment.attachmentPoint)
    val pairedPointName = pairedPointId?.let { AttachmentPoints.nameOf(it) }
    val bodyZoneLabel = when (AttachmentSymmetry.bodyZoneFor(attachment.attachmentPoint)) {
        AttachmentBodyZone.HEAD -> "Head & Face"
        AttachmentBodyZone.UPPER_BODY -> "Upper Body"
        AttachmentBodyZone.ARMS_AND_HANDS -> "Arms & Hands"
        AttachmentBodyZone.WINGS_AND_TAIL -> "Wings & Tail"
        AttachmentBodyZone.LEGS_AND_FEET -> "Legs & Feet"
        AttachmentBodyZone.HUD -> "2D HUD"
    }

    val permissions = remember(
        backend.canMutate,
        attachment.localId,
        attachment.fullId,
        attachment.attachmentPoint,
        attachment.updateFlags,
        inspectInfo,
        pairedAttachment?.localId,
        pairedAttachment?.fullId,
        pairedAttachment?.attachmentPoint,
        pairedAttachment?.updateFlags,
        pairedInspectInfo,
        rlvaEngine?.enabled,
    ) {
        AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = backend.canMutate,
            isObjectMovable = attachment.updateFlags == 0L || (attachment.updateFlags and 0x00000060L) != 0L,
            inspectInfo = inspectInfo,
            attachmentPoint = attachment.attachmentPoint,
            attachmentObjectId = attachment.fullId,
            rlvaEngine = rlvaEngine,
            pairedAttachmentPresent = pairedAttachment != null,
            pairedAttachmentMovable = pairedAttachment != null && (pairedAttachment.updateFlags == 0L || (pairedAttachment.updateFlags and 0x00000060L) != 0L),
            pairedInspectInfo = pairedInspectInfo,
            pairedObjectId = pairedAttachment?.fullId,
        )
    }

    val attachmentKey = remember(attachment.attachItemId, attachmentName) {
        AttachmentFitPresetStore.attachmentKeyFor(attachment.attachItemId, attachmentName)
    }
    val initialTransform = remember(attachment.localId) {
        AttachmentLocalTransform(
            position = attachment.position,
            rotation = attachment.rotation,
            scale = attachment.scale,
        )
    }
    val history = remember(attachment.localId) {
        AttachmentFitterSessionHistory(initialTransform)
    }
    val throttler = remember(attachment.localId) {
        AttachmentTransformCommitThrottler(minIntervalMs = 80L)
    }

    var currentTransform by remember(attachment.localId) { mutableStateOf(initialTransform) }
    var canUndo by remember(attachment.localId) { mutableStateOf(false) }
    var canRedo by remember(attachment.localId) { mutableStateOf(false) }
    var mode by remember(attachment.localId) { mutableStateOf(FitterTransformMode.MOVE) }
    var moveStepIndex by remember(attachment.localId) { mutableStateOf(1) }
    var rotateStepIndex by remember(attachment.localId) { mutableStateOf(1) }
    var scaleStepIndex by remember(attachment.localId) { mutableStateOf(1) }
    var uniformScaleLock by remember(attachment.localId) { mutableStateOf(true) }
    var cameraAngle by remember(attachment.localId) { mutableStateOf(FitterCameraAngle.FRONT) }
    var statusMessage by remember(attachment.localId) { mutableStateOf<String?>(null) }
    var presets by remember(attachmentKey, presetStore) {
        mutableStateOf(presetStore?.presetsFor(attachmentKey).orEmpty())
    }
    var activePresetId by remember(attachmentKey) { mutableStateOf<String?>(null) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var showPresetsManagerDialog by remember { mutableStateOf(false) }

    val mirrorAppliedTemplate = stringResource(BuildStudioR.string.attachment_fitter_mirror_applied_status)
    val copyMirroredStatus = stringResource(BuildStudioR.string.attachment_fitter_copy_mirrored_status)
    val presetSavedTemplate = stringResource(BuildStudioR.string.attachment_fitter_preset_saved_status)
    val presetAppliedTemplate = stringResource(BuildStudioR.string.attachment_fitter_preset_applied_status)

    LaunchedEffect(attachment.localId, cameraAngle, isHud) {
        if (!isHud) {
            AttachmentCameraFramingSolver.computeFraming(
                avatarPosition = avatarPosition,
                avatarYawRadians = avatarYawRadians,
                attachmentPoint = attachment.attachmentPoint,
                angle = cameraAngle,
                attachmentLocalId = attachment.localId,
                attachmentFullId = attachment.fullId,
                attachmentName = attachmentName,
            )?.let(onApplyCameraFraming)
        }
    }

    fun syncHistoryFlags() {
        currentTransform = history.currentTransform
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    fun commitToSimulator(transform: AttachmentLocalTransform, force: Boolean = false) {
        if (!permissions.canEdit) return
        if (!throttler.shouldDispatch(nowMsProvider(), force = force)) return
        val _ = backend.editObjectTransform(
            localId = attachment.localId,
            position = transform.position,
            rotation = transform.rotation,
            scale = transform.scale,
            onError = { statusMessage = it },
        )
    }

    fun applyTransform(next: AttachmentLocalTransform, recordHistory: Boolean, forceCommit: Boolean = false) {
        if (!permissions.canEdit) {
            statusMessage = permissions.editBlockReason
            return
        }
        if (recordHistory) {
            val _ = history.commit(next)
            syncHistoryFlags()
        } else {
            currentTransform = next
        }
        commitToSimulator(next, force = forceCommit)
    }

    val activeStep = when (mode) {
        FitterTransformMode.MOVE -> MOVE_STEPS_METERS[moveStepIndex].first
        FitterTransformMode.ROTATE -> ROTATE_STEPS_DEGREES[rotateStepIndex].first
        FitterTransformMode.SCALE -> SCALE_STEPS_METERS[scaleStepIndex].first
    }

    val canMirrorNow = permissions.canMirrorToPaired && pairedAttachment != null

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("attachment_fitter_studio_sheet"),
        role = ThemedSurfaceRole.PANEL,
        contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.listSpacing),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            AttachmentFitterHeaderBar(
                attachmentName = attachmentName,
                pointName = pointName,
                isHud = isHud,
                bodyZoneLabel = bodyZoneLabel,
                canUndo = canUndo,
                canRedo = canRedo,
                canEdit = permissions.canEdit,
                onUndo = {
                    history.undo()?.let { restored ->
                        syncHistoryFlags()
                        commitToSimulator(restored, force = true)
                    }
                },
                onRedo = {
                    history.redo()?.let { restored ->
                        syncHistoryFlags()
                        commitToSimulator(restored, force = true)
                    }
                },
                onReset = {
                    val baseline = history.reset()
                    syncHistoryFlags()
                    commitToSimulator(baseline, force = true)
                },
                onOpenBuildStudio = { onOpenBuildStudio(attachment.localId) },
                onClose = onClose,
            )

            AttachmentFitterBanners(
                canEdit = permissions.canEdit,
                editBlockReason = permissions.editBlockReason,
                statusMessage = statusMessage,
            )

            if (!isHud) {
                AttachmentFitterCameraRow(
                    cameraAngle = cameraAngle,
                    poseFrozen = poseFrozen,
                    onSelectAngle = { cameraAngle = it },
                    onTogglePoseFrozen = onTogglePoseFrozen,
                )
            }

            AttachmentFitterModeAndStepBar(
                mode = mode,
                moveStepIndex = moveStepIndex,
                rotateStepIndex = rotateStepIndex,
                scaleStepIndex = scaleStepIndex,
                uniformScaleLock = uniformScaleLock,
                onSelectMode = { mode = it },
                onSelectStepIndex = { idx ->
                    when (mode) {
                        FitterTransformMode.MOVE -> moveStepIndex = idx
                        FitterTransformMode.ROTATE -> rotateStepIndex = idx
                        FitterTransformMode.SCALE -> scaleStepIndex = idx
                    }
                },
                onToggleUniformScaleLock = { uniformScaleLock = !uniformScaleLock },
            )

            AttachmentFitterTransformSurface(
                mode = mode,
                isHud = isHud,
                transform = currentTransform,
                activeStep = activeStep,
                uniformScaleLock = uniformScaleLock,
                enabled = permissions.canEdit,
                onLiveDelta = { dx, dy, dz ->
                    val next = AttachmentSymmetry.applyNudgeDelta(
                        current = currentTransform,
                        mode = mode,
                        dx = dx,
                        dy = dy,
                        dz = dz,
                        uniformScaleLock = uniformScaleLock,
                        isHud = isHud,
                    )
                    applyTransform(next, recordHistory = false, forceCommit = false)
                },
                onCommitGesture = {
                    val _ = history.commit(currentTransform)
                    syncHistoryFlags()
                    commitToSimulator(currentTransform, force = true)
                },
            )

            AttachmentFitterSymmetryActionBar(
                pairedPointName = pairedPointName,
                canMirrorNow = canMirrorNow,
                pairedBlockReason = permissions.mirrorBlockReason,
                onMirrorToPaired = {
                    val target = pairedAttachment ?: return@AttachmentFitterSymmetryActionBar
                    if (!permissions.canMirrorToPaired) {
                        statusMessage = permissions.mirrorBlockReason
                        return@AttachmentFitterSymmetryActionBar
                    }
                    val mirrored = AttachmentSymmetry.mirrorTransform(currentTransform)
                    var mirrorError: String? = null
                    val dispatched = backend.editObjectTransform(
                        localId = target.localId,
                        position = mirrored.position,
                        rotation = mirrored.rotation,
                        scale = mirrored.scale,
                        onError = { mirrorError = it },
                    )
                    statusMessage = mirrorError ?: if (dispatched) {
                        String.format(Locale.US, mirrorAppliedTemplate, pairedPointName ?: "")
                    } else {
                        permissions.mirrorBlockReason
                    }
                },
                onCopyMirrored = {
                    val mirrored = AttachmentSymmetry.mirrorTransform(currentTransform)
                    val euler = mirrored.rotation.toEulerDegrees()
                    onCopyMirroredTransform(
                        BuildTransformClipboard(
                            position = mirrored.position,
                            size = mirrored.scale,
                            rotationDegrees = euler,
                        ),
                    )
                    statusMessage = copyMirroredStatus
                },
            )

            AttachmentFitterPresetsStrip(
                presets = presets,
                activePresetId = activePresetId,
                canEdit = permissions.canEdit,
                presetStoreAvailable = presetStore != null,
                onApplyPreset = { preset ->
                    activePresetId = preset.id
                    applyTransform(preset.toLocalTransform(), recordHistory = true, forceCommit = true)
                    statusMessage = String.format(Locale.US, presetAppliedTemplate, preset.name)
                },
                onOpenSaveDialog = { showSavePresetDialog = true },
                onOpenManageDialog = { showPresetsManagerDialog = true },
            )
        }
    }

    if (showSavePresetDialog && presetStore != null) {
        SaveFitPresetDialog(
            defaultName = "Fit ${presets.size + 1}",
            onDismiss = { showSavePresetDialog = false },
            onSave = { name ->
                val saved = presetStore.savePreset(
                    attachmentKey = attachmentKey,
                    name = name,
                    attachmentPoint = attachment.attachmentPoint,
                    transform = currentTransform,
                )
                presets = presetStore.presetsFor(attachmentKey)
                activePresetId = saved.id
                statusMessage = String.format(Locale.US, presetSavedTemplate, saved.name)
                showSavePresetDialog = false
            },
        )
    }

    if (showPresetsManagerDialog && presetStore != null) {
        ManageFitPresetsDialog(
            presets = presets,
            onDismiss = { showPresetsManagerDialog = false },
            onApply = { preset ->
                activePresetId = preset.id
                applyTransform(preset.toLocalTransform(), recordHistory = true, forceCommit = true)
                statusMessage = String.format(Locale.US, presetAppliedTemplate, preset.name)
                showPresetsManagerDialog = false
            },
            onRename = { presetId, newName ->
                val _ = presetStore.renamePreset(presetId = presetId, newName = newName)
                presets = presetStore.presetsFor(attachmentKey)
            },
            onDelete = { presetId ->
                val _ = presetStore.deletePreset(presetId = presetId)
                presets = presetStore.presetsFor(attachmentKey)
                if (activePresetId == presetId) activePresetId = null
            },
        )
    }
}

@Composable
private fun AttachmentFitterHeaderBar(
    attachmentName: String,
    pointName: String,
    isHud: Boolean,
    bodyZoneLabel: String,
    canUndo: Boolean,
    canRedo: Boolean,
    canEdit: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReset: () -> Unit,
    onOpenBuildStudio: () -> Unit,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = attachmentName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("attachment_fitter_title"),
            )
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = cs.primaryContainer,
                borderColor = cs.primary,
                contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = 2.dp),
            ) {
                Text(
                    text = pointName,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("attachment_fitter_point_badge"),
                )
            }
            ThemedIconButton(
                onClick = onClose,
                minSize = 36.dp,
                modifier = Modifier.testTag("attachment_fitter_close"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(BuildStudioR.string.world_local_mesh_close_action),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            Text(
                text = if (isHud) {
                    stringResource(BuildStudioR.string.attachment_fitter_hud_mode_badge)
                } else {
                    bodyZoneLabel
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("attachment_fitter_mode_subtitle"),
            )
            ThemedIconButton(
                onClick = onUndo,
                enabled = canUndo && canEdit,
                minSize = 36.dp,
                modifier = Modifier.testTag("attachment_fitter_undo"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Undo,
                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_undo_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
            ThemedIconButton(
                onClick = onRedo,
                enabled = canRedo && canEdit,
                minSize = 36.dp,
                modifier = Modifier.testTag("attachment_fitter_redo"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Redo,
                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_redo_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
            ThemedIconButton(
                onClick = onReset,
                enabled = canUndo && canEdit,
                minSize = 36.dp,
                modifier = Modifier.testTag("attachment_fitter_reset"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_reset_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
            ThemedIconButton(
                onClick = onOpenBuildStudio,
                minSize = 36.dp,
                modifier = Modifier.testTag("attachment_fitter_open_build_studio"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.BuildTools,
                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_open_build_studio_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachmentFitterBanners(
    canEdit: Boolean,
    editBlockReason: String?,
    statusMessage: String?,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    if (!canEdit && editBlockReason != null) {
        ThemedSurface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("attachment_fitter_lock_banner"),
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.errorContainer,
            borderColor = cs.error,
            contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = null,
                    tint = cs.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = editBlockReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    statusMessage?.let { msg ->
        ThemedSurface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("attachment_fitter_status_banner"),
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.secondaryContainer,
            borderColor = cs.secondary,
            contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.listSpacing),
        ) {
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSecondaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AttachmentFitterCameraRow(
    cameraAngle: FitterCameraAngle,
    poseFrozen: Boolean,
    onSelectAngle: (FitterCameraAngle) -> Unit,
    onTogglePoseFrozen: (Boolean) -> Unit,
) {
    val density = LocalLinkpointDensity.current

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("attachment_fitter_camera_row"),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        FitterCameraAngle.entries.forEach { angle ->
            val selected = cameraAngle == angle
            val label = when (angle) {
                FitterCameraAngle.FRONT -> stringResource(BuildStudioR.string.attachment_fitter_cam_front)
                FitterCameraAngle.SIDE -> stringResource(BuildStudioR.string.attachment_fitter_cam_side)
                FitterCameraAngle.BACK -> stringResource(BuildStudioR.string.attachment_fitter_cam_back)
            }
            ThemedChip(
                onClick = { onSelectAngle(angle) },
                selected = selected,
                role = Role.RadioButton,
                modifier = Modifier.testTag("attachment_fitter_cam_${angle.name.lowercase(Locale.US)}"),
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        ThemedChip(
            onClick = { onTogglePoseFrozen(!poseFrozen) },
            selected = poseFrozen,
            role = Role.Switch,
            modifier = Modifier.testTag("attachment_fitter_freeze_pose"),
            leadingIcon = {
                Icon(
                    imageVector = if (poseFrozen) LinkpointIcons.System.Locked else LinkpointIcons.System.Accessibility,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            },
            label = {
                Text(
                    text = stringResource(BuildStudioR.string.attachment_fitter_freeze_pose),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}

@Composable
private fun AttachmentFitterModeAndStepBar(
    mode: FitterTransformMode,
    moveStepIndex: Int,
    rotateStepIndex: Int,
    scaleStepIndex: Int,
    uniformScaleLock: Boolean,
    onSelectMode: (FitterTransformMode) -> Unit,
    onSelectStepIndex: (Int) -> Unit,
    onToggleUniformScaleLock: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        FitterTransformMode.entries.forEach { entry ->
            val label = when (entry) {
                FitterTransformMode.MOVE -> stringResource(BuildStudioR.string.attachment_fitter_mode_move)
                FitterTransformMode.ROTATE -> stringResource(BuildStudioR.string.attachment_fitter_mode_rotate)
                FitterTransformMode.SCALE -> stringResource(BuildStudioR.string.attachment_fitter_mode_scale)
            }
            ThemedChip(
                onClick = { onSelectMode(entry) },
                selected = mode == entry,
                role = Role.Tab,
                modifier = Modifier.testTag("attachment_fitter_mode_${entry.name.lowercase(Locale.US)}"),
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (mode == entry) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        val stepOptions = when (mode) {
            FitterTransformMode.MOVE -> MOVE_STEPS_METERS
            FitterTransformMode.ROTATE -> ROTATE_STEPS_DEGREES
            FitterTransformMode.SCALE -> SCALE_STEPS_METERS
        }
        val selectedStepIndex = when (mode) {
            FitterTransformMode.MOVE -> moveStepIndex
            FitterTransformMode.ROTATE -> rotateStepIndex
            FitterTransformMode.SCALE -> scaleStepIndex
        }
        stepOptions.forEachIndexed { idx, (_, label) ->
            ThemedChip(
                onClick = { onSelectStepIndex(idx) },
                selected = idx == selectedStepIndex,
                role = Role.RadioButton,
                modifier = Modifier.testTag("attachment_fitter_step_$idx"),
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = look.monoFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        if (mode == FitterTransformMode.SCALE) {
            ThemedChip(
                onClick = onToggleUniformScaleLock,
                selected = uniformScaleLock,
                role = Role.Switch,
                modifier = Modifier.testTag("attachment_fitter_uniform_lock"),
                leadingIcon = {
                    Icon(
                        imageVector = if (uniformScaleLock) LinkpointIcons.System.Locked else LinkpointIcons.System.LockReset,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                },
                label = {
                    Text(
                        text = stringResource(BuildStudioR.string.attachment_fitter_uniform_lock),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun AttachmentFitterTransformSurface(
    mode: FitterTransformMode,
    isHud: Boolean,
    transform: AttachmentLocalTransform,
    activeStep: Float,
    uniformScaleLock: Boolean,
    enabled: Boolean,
    onLiveDelta: (dx: Float, dy: Float, dz: Float) -> Unit,
    onCommitGesture: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            AttachmentNudgePad(
                mode = mode,
                isHud = isHud,
                step = activeStep,
                enabled = enabled,
                onNudgeDelta = { dx, dy -> onLiveDelta(dx, dy, 0f) },
                onDragEnd = onCommitGesture,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 148.dp)
                    .fillMaxHeight()
                    .testTag("attachment_fitter_nudge_pad"),
            )

            if (!isHud && !(mode == FitterTransformMode.SCALE && uniformScaleLock)) {
                AttachmentZDepthRail(
                    mode = mode,
                    step = activeStep,
                    enabled = enabled,
                    onDeltaZ = { dz -> onLiveDelta(0f, 0f, dz) },
                    onDragEnd = onCommitGesture,
                    modifier = Modifier
                        .width(64.dp)
                        .heightIn(min = 148.dp)
                        .fillMaxHeight()
                        .testTag("attachment_fitter_z_rail"),
                )
            }
        }

        AttachmentTransformTelemetryRow(
            mode = mode,
            transform = transform,
            isHud = isHud,
        )
    }
}

@Composable
private fun AttachmentFitterSymmetryActionBar(
    pairedPointName: String?,
    canMirrorNow: Boolean,
    pairedBlockReason: String?,
    onMirrorToPaired: () -> Unit,
    onCopyMirrored: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (pairedPointName != null) {
                ThemedButton(
                    onClick = onMirrorToPaired,
                    enabled = canMirrorNow,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier.testTag("attachment_fitter_mirror_paired"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.SwapHorizontal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    Text(
                        text = stringResource(BuildStudioR.string.attachment_fitter_mirror_to, pairedPointName),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            ThemedButton(
                onClick = onCopyMirrored,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .semantics {
                        contentDescription = "Copy Mirrored Transform"
                    }
                    .testTag("attachment_fitter_copy_mirrored"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.listSpacing))
                Text(
                    text = stringResource(BuildStudioR.string.attachment_fitter_copy_mirrored),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (pairedPointName != null && !canMirrorNow && pairedBlockReason != null) {
            Text(
                text = pairedBlockReason,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("attachment_fitter_paired_hint"),
            )
        }
    }
}

@Composable
private fun AttachmentFitterPresetsStrip(
    presets: List<AttachmentFitPreset>,
    activePresetId: String?,
    canEdit: Boolean,
    presetStoreAvailable: Boolean,
    onApplyPreset: (AttachmentFitPreset) -> Unit,
    onOpenSaveDialog: () -> Unit,
    onOpenManageDialog: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedHorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Text(
            text = stringResource(BuildStudioR.string.attachment_fitter_presets),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        LazyRow(
            modifier = Modifier
                .weight(1f)
                .testTag("attachment_fitter_presets_row"),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            items(presets, key = { it.id }) { preset ->
                ThemedChip(
                    onClick = { onApplyPreset(preset) },
                    enabled = canEdit,
                    selected = preset.id == activePresetId,
                    modifier = Modifier.testTag("attachment_fitter_preset_${preset.id}"),
                    label = {
                        Text(
                            text = preset.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            if (presetStoreAvailable) {
                item(key = "save_fit_chip") {
                    ThemedChip(
                        onClick = onOpenSaveDialog,
                        modifier = Modifier.testTag("attachment_fitter_save_preset"),
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Add,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(BuildStudioR.string.attachment_fitter_save_fit_chip),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
        if (presets.isNotEmpty() && presetStoreAvailable) {
            ThemedIconButton(
                onClick = onOpenManageDialog,
                modifier = Modifier.testTag("attachment_fitter_manage_presets"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.SlidersHorizontal,
                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_presets_dialog_title),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachmentTransformTelemetryRow(
    mode: FitterTransformMode,
    transform: AttachmentLocalTransform,
    isHud: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val euler = remember(transform.rotation) { transform.rotation.toEulerDegrees() }

    val (xLabel, yLabel, zLabel) = when (mode) {
        FitterTransformMode.MOVE -> if (isHud) {
            Triple(
                "U %+.3fm".format(Locale.US, transform.position.y),
                "V %+.3fm".format(Locale.US, transform.position.z),
                "D %+.3fm".format(Locale.US, transform.position.x),
            )
        } else {
            Triple(
                "X %+.3fm".format(Locale.US, transform.position.x),
                "Y %+.3fm".format(Locale.US, transform.position.y),
                "Z %+.3fm".format(Locale.US, transform.position.z),
            )
        }

        FitterTransformMode.ROTATE -> Triple(
            "X %+.1f°".format(Locale.US, euler.x),
            "Y %+.1f°".format(Locale.US, euler.y),
            "Z %+.1f°".format(Locale.US, euler.z),
        )

        FitterTransformMode.SCALE -> Triple(
            "X %.3fm".format(Locale.US, transform.scale.x),
            "Y %.3fm".format(Locale.US, transform.scale.y),
            "Z %.3fm".format(Locale.US, transform.scale.z),
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("attachment_fitter_telemetry_row"),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        listOf(xLabel to "x", yLabel to "y", zLabel to "z").forEach { (text, axisTag) ->
            ThemedSurface(
                modifier = Modifier
                    .weight(1f)
                    .testTag("attachment_fitter_readout_$axisTag"),
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.listSpacing),
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = look.monoFontFamily,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AttachmentNudgePad(
    mode: FitterTransformMode,
    isHud: Boolean,
    step: Float,
    enabled: Boolean,
    onNudgeDelta: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    var reticleOffset by remember { mutableStateOf(Offset.Zero) }
    var accumX by remember { mutableFloatStateOf(0f) }
    var accumY by remember { mutableFloatStateOf(0f) }
    val pxPerStep = 24f

    val axisHint = when {
        isHud && mode == FitterTransformMode.MOVE -> "U / V"
        mode == FitterTransformMode.MOVE -> "X / Y"
        mode == FitterTransformMode.ROTATE -> "YAW / PITCH"
        else -> "W / H"
    }

    ThemedSurface(
        modifier = modifier
            .themedEnabledState(enabled = enabled)
            .pointerInput(mode, step, enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = {
                        reticleOffset = Offset.Zero
                        accumX = 0f
                        accumY = 0f
                    },
                    onDragEnd = {
                        reticleOffset = Offset.Zero
                        onDragEnd()
                    },
                    onDragCancel = {
                        reticleOffset = Offset.Zero
                        onDragEnd()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        reticleOffset = Offset(
                            x = (reticleOffset.x + dragAmount.x).coerceIn(-44f, 44f),
                            y = (reticleOffset.y + dragAmount.y).coerceIn(-44f, 44f),
                        )
                        accumX += dragAmount.x
                        accumY -= dragAmount.y
                        val stepsX = (accumX / pxPerStep).toInt()
                        val stepsY = (accumY / pxPerStep).toInt()
                        if (stepsX != 0 || stepsY != 0) {
                            accumX -= stepsX * pxPerStep
                            accumY -= stepsY * pxPerStep
                            onNudgeDelta(stepsX * step, stepsY * step)
                        }
                    },
                )
            },
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLowest,
        borderColor = look.controlBorder,
        enabled = enabled,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val gridColor = cs.outlineVariant
            val accentColor = cs.primary
            val haloColor = cs.primaryContainer
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                drawLine(
                    color = gridColor,
                    start = Offset(cx, 12f),
                    end = Offset(cx, size.height - 12f),
                    strokeWidth = 1.5f,
                    pathEffect = dash,
                )
                drawLine(
                    color = gridColor,
                    start = Offset(12f, cy),
                    end = Offset(size.width - 12f, cy),
                    strokeWidth = 1.5f,
                    pathEffect = dash,
                )
                val dotCenter = Offset(cx + reticleOffset.x, cy + reticleOffset.y)
                drawCircle(color = haloColor, radius = 16.dp.toPx(), center = dotCenter)
                drawCircle(color = accentColor, radius = 6.dp.toPx(), center = dotCenter)
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = axisHint,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = look.monoFontFamily,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedIconButton(
                    onClick = {
                        onNudgeDelta(-step, 0f)
                        onDragEnd()
                    },
                    enabled = enabled,
                    minSize = 36.dp,
                    modifier = Modifier.testTag("attachment_fitter_nudge_left"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronLeft,
                        contentDescription = "Nudge -X",
                        modifier = Modifier.size(16.dp),
                    )
                }
                ThemedIconButton(
                    onClick = {
                        onNudgeDelta(step, 0f)
                        onDragEnd()
                    },
                    enabled = enabled,
                    minSize = 36.dp,
                    modifier = Modifier.testTag("attachment_fitter_nudge_right"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = "Nudge +X",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AttachmentZDepthRail(
    mode: FitterTransformMode,
    step: Float,
    enabled: Boolean,
    onDeltaZ: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    var thumbOffsetY by remember { mutableFloatStateOf(0f) }
    var accumZ by remember { mutableFloatStateOf(0f) }
    val pxPerStep = 24f

    ThemedSurface(
        modifier = modifier
            .themedEnabledState(enabled = enabled)
            .pointerInput(mode, step, enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = {
                        thumbOffsetY = 0f
                        accumZ = 0f
                    },
                    onDragEnd = {
                        thumbOffsetY = 0f
                        onDragEnd()
                    },
                    onDragCancel = {
                        thumbOffsetY = 0f
                        onDragEnd()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        thumbOffsetY = (thumbOffsetY + dragAmount.y).coerceIn(-44f, 44f)
                        accumZ -= dragAmount.y
                        val stepsZ = (accumZ / pxPerStep).toInt()
                        if (stepsZ != 0) {
                            accumZ -= stepsZ * pxPerStep
                            onDeltaZ(stepsZ * step)
                        }
                    },
                )
            },
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLowest,
        borderColor = look.controlBorder,
        enabled = enabled,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val trackColor = cs.outlineVariant
            val accentColor = cs.primary
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                drawLine(
                    color = trackColor,
                    start = Offset(cx, 32.dp.toPx()),
                    end = Offset(cx, size.height - 20.dp.toPx()),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = accentColor,
                    radius = 7.dp.toPx(),
                    center = Offset(cx, size.height / 2f + thumbOffsetY),
                )
            }
            Text(
                text = stringResource(BuildStudioR.string.attachment_fitter_z_axis),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = look.monoFontFamily,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = density.listSpacing),
            )
        }
    }
}

@Composable
private fun SaveFitPresetDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    ThemedDialog(
        title = stringResource(BuildStudioR.string.attachment_fitter_save_preset_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = { onSave(name) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("attachment_fitter_preset_save_confirm"),
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_swatch_save),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_array_cancel_action),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        ThemedTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            label = {
                Text(
                    text = stringResource(BuildStudioR.string.attachment_fitter_preset_name_hint),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("attachment_fitter_preset_name_input"),
        )
    }
}

@Composable
private fun ManageFitPresetsDialog(
    presets: List<AttachmentFitPreset>,
    onDismiss: () -> Unit,
    onApply: (AttachmentFitPreset) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    var renamingPreset by remember { mutableStateOf<AttachmentFitPreset?>(null) }
    var renameText by remember { mutableStateOf("") }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.attachment_fitter_presets_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_local_mesh_close_action),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        if (presets.isEmpty()) {
            Text(
                text = stringResource(BuildStudioR.string.attachment_fitter_presets_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(presets, key = { it.id }) { preset ->
                    ThemedSurface(
                        modifier = Modifier.fillMaxWidth(),
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = density.cardPadding,
                            ),
                            vertical = density.listSpacing,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ThemedIconButton(
                                onClick = { onApply(preset) },
                                modifier = Modifier.testTag("attachment_fitter_dialog_apply_${preset.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.CheckCircle,
                                    contentDescription = preset.name,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            ThemedIconButton(
                                onClick = {
                                    renamingPreset = preset
                                    renameText = preset.name
                                },
                                modifier = Modifier.testTag("attachment_fitter_dialog_rename_${preset.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Edit,
                                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_rename_preset_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            ThemedIconButton(
                                onClick = { onDelete(preset.id) },
                                modifier = Modifier.testTag("attachment_fitter_dialog_delete_${preset.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.DeleteOutline,
                                    contentDescription = stringResource(BuildStudioR.string.attachment_fitter_delete_preset_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renamingPreset?.let { target ->
        ThemedDialog(
            title = stringResource(BuildStudioR.string.attachment_fitter_rename_preset_cd),
            onDismissRequest = { renamingPreset = null },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        onRename(target.id, renameText)
                        renamingPreset = null
                    },
                    enabled = renameText.isNotBlank(),
                    modifier = Modifier.testTag("attachment_fitter_rename_confirm"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_swatch_save),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { renamingPreset = null },
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_array_cancel_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        ) {
            ThemedTextField(
                value = renameText,
                onValueChange = { renameText = it },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("attachment_fitter_rename_input"),
            )
        }
    }
}
