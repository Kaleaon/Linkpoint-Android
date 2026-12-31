package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID

data class BuildStudioEditKindLabels(
    val labels: Map<BuildEditKind, String>,
    val undoApplied: Map<BuildEditKind, String>,
    val redoApplied: Map<BuildEditKind, String>,
)

@Composable
fun buildStudioEditKindLabels(): BuildStudioEditKindLabels {
    val labels = mapOf(
        BuildEditKind.TRANSFORM to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TRANSFORM),
        BuildEditKind.SHAPE to viewerStringResource("world_build_edit_kind_shape", "Shape"),
        BuildEditKind.TEXTURE to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TEXTURE),
        BuildEditKind.LEGACY_MATERIAL to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_LEGACY_MATERIAL),
        BuildEditKind.PBR_MATERIAL to viewerStringResource("world_build_edit_kind_pbr_material", "PBR material"),
        BuildEditKind.FEATURES to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_FEATURES),
        BuildEditKind.OBJECT_FLAGS to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_OBJECT_FLAGS),
        BuildEditKind.OBJECT_SALE to viewerStringResource(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_OBJECT_SALE),
    )
    return BuildStudioEditKindLabels(
        labels = labels,
        undoApplied = labels.mapValues { (_, label) ->
            viewerStringResource("world_build_undo_kind_applied", "Undid %1\$s edit", label)
        },
        redoApplied = labels.mapValues { (_, label) ->
            viewerStringResource("world_build_redo_kind_applied", "Redid %1\$s edit", label)
        },
    )
}

class BuildStudioTransformFields(
    initialPosition: Vec3,
    initialScale: Vec3,
    initialRotation: Vec3,
    posSizeDecimals: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
    rotDecimals: Int = 1,
) {
    var px by mutableStateOf(LocaleFormatters.formatDecimal(initialPosition.x, decimals = posSizeDecimals))
    var py by mutableStateOf(LocaleFormatters.formatDecimal(initialPosition.y, decimals = posSizeDecimals))
    var pz by mutableStateOf(LocaleFormatters.formatDecimal(initialPosition.z, decimals = posSizeDecimals))
    var sx by mutableStateOf(LocaleFormatters.formatDecimal(initialScale.x, decimals = posSizeDecimals))
    var sy by mutableStateOf(LocaleFormatters.formatDecimal(initialScale.y, decimals = posSizeDecimals))
    var sz by mutableStateOf(LocaleFormatters.formatDecimal(initialScale.z, decimals = posSizeDecimals))
    var rx by mutableStateOf(LocaleFormatters.formatDecimal(initialRotation.x, decimals = rotDecimals))
    var ry by mutableStateOf(LocaleFormatters.formatDecimal(initialRotation.y, decimals = rotDecimals))
    var rz by mutableStateOf(LocaleFormatters.formatDecimal(initialRotation.z, decimals = rotDecimals))
    var lockSizeAspectRatio by mutableStateOf(false)
    var scaleRatioAnchor by mutableStateOf(sanitizeScaleAnchor(initialScale))
    var errors by mutableStateOf(BuildTransformErrors())

    fun reanchorScaleRatio(anchor: Vec3) {
        scaleRatioAnchor = sanitizeScaleAnchor(anchor)
    }

    fun reformatDecimals(posSizeDecimals: Int, rotDecimals: Int) {
        LocaleFormatters.parseDecimalFloat(px)?.let { px = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(py)?.let { py = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(pz)?.let { pz = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(sx)?.let { sx = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(sy)?.let { sy = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(sz)?.let { sz = LocaleFormatters.formatDecimal(it, decimals = posSizeDecimals) }
        LocaleFormatters.parseDecimalFloat(rx)?.let { rx = LocaleFormatters.formatDecimal(it, decimals = rotDecimals) }
        LocaleFormatters.parseDecimalFloat(ry)?.let { ry = LocaleFormatters.formatDecimal(it, decimals = rotDecimals) }
        LocaleFormatters.parseDecimalFloat(rz)?.let { rz = LocaleFormatters.formatDecimal(it, decimals = rotDecimals) }
    }

    fun applySnapshot(
        snapshot: BuildObjectSnapshot,
        posSizeDecimals: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
        rotDecimals: Int = 1,
    ) {
        px = LocaleFormatters.formatDecimal(snapshot.position.x, decimals = posSizeDecimals)
        py = LocaleFormatters.formatDecimal(snapshot.position.y, decimals = posSizeDecimals)
        pz = LocaleFormatters.formatDecimal(snapshot.position.z, decimals = posSizeDecimals)
        sx = LocaleFormatters.formatDecimal(snapshot.scale.x, decimals = posSizeDecimals)
        sy = LocaleFormatters.formatDecimal(snapshot.scale.y, decimals = posSizeDecimals)
        sz = LocaleFormatters.formatDecimal(snapshot.scale.z, decimals = posSizeDecimals)
        reanchorScaleRatio(snapshot.scale)
        rx = LocaleFormatters.formatDecimal(snapshot.rotationEulerDeg.x, decimals = rotDecimals)
        ry = LocaleFormatters.formatDecimal(snapshot.rotationEulerDeg.y, decimals = rotDecimals)
        rz = LocaleFormatters.formatDecimal(snapshot.rotationEulerDeg.z, decimals = rotDecimals)
        errors = BuildTransformErrors()
    }
}

@Composable
fun BuildStudioLockedFlagToggle(
    backend: BuildMutationBackend,
    localId: Long,
    inspectInfo: ObjectInspectInfo?,
    isObjectLocked: Boolean,
    isConnected: Boolean = backend.canMutate,
    lockedStatusMsg: String,
    unlockedStatusMsg: String,
    onStatus: (String, Boolean) -> Unit,
) {
    FlagToggle(
        label = viewerStringResource("world_build_studio_flag_locked", "Locked"),
        checked = isObjectLocked,
        enabled = isConnected,
        modifier = Modifier.testTag("build_flag_locked"),
    ) { nextLocked ->
        val previousMask =
            inspectInfo?.ownerMask?.takeIf { it != 0L } ?: ObjectPermissionsLogic.PERM_ALL
        val newMask =
            ObjectPermissionsLogic.computeLockOwnerMask(
                ownerMask = previousMask,
                baseMask = inspectInfo?.baseMask ?: 0L,
                locked = nextLocked,
            )
        if (backend.setObjectPermissionMask(
                localId = localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = newMask,
                previousMask = previousMask,
                onError = { onStatus(it, true) },
            )
        ) {
            onStatus(if (nextLocked) lockedStatusMsg else unlockedStatusMsg, false)
        }
    }
}

@Composable
fun BuildStudioClickActionSection(
    backend: BuildMutationBackend,
    localId: Long,
    currentClickAction: Int,
    isConnected: Boolean = backend.canMutate,
    onStatus: (String, Boolean) -> Unit,
) {
    ThemedSectionTitle(viewerStringResource("world_build_studio_click_action_section", "Click Action"))
    val clickActionOptions = listOf(
        Triple(ClickAction.TOUCH, viewerStringResource("world_build_studio_click_action_touch", "Touch"), "build_click_action_touch"),
        Triple(ClickAction.SIT, viewerStringResource("world_build_studio_click_action_sit", "Sit"), "build_click_action_sit"),
        Triple(ClickAction.BUY, viewerStringResource("world_build_studio_click_action_buy", "Buy"), "build_click_action_buy"),
        Triple(ClickAction.PAY, viewerStringResource("world_build_studio_click_action_pay", "Pay"), "build_click_action_pay"),
        Triple(ClickAction.OPEN, viewerStringResource("world_build_studio_click_action_open", "Open"), "build_click_action_open"),
        Triple(ClickAction.PLAY, viewerStringResource("world_build_studio_click_action_play_media", "Play Media"), "build_click_action_play"),
        Triple(ClickAction.OPEN_MEDIA, viewerStringResource("world_build_studio_click_action_open_media", "Open Media"), "build_click_action_open_media"),
        Triple(ClickAction.ZOOM, viewerStringResource("world_build_studio_click_action_zoom", "Zoom"), "build_click_action_zoom"),
        Triple(ClickAction.DISABLED, viewerStringResource("world_build_studio_click_action_none", "None"), "build_click_action_none"),
        Triple(ClickAction.IGNORE, viewerStringResource("world_build_studio_click_action_ignore", "Ignore"), "build_click_action_ignore"),
    )
    val clickActionUpdatedTemplate =
        viewerStringResource("world_build_studio_click_action_updated", "Click action set to %1\$s", "%1\$s")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        clickActionOptions.forEach { (actionCode, actionLabel, tag) ->
            ThemedChip(
                selected = currentClickAction == actionCode,
                enabled = isConnected,
                onClick = {
                    if (backend.updateObjectClickAction(localId, actionCode, onError = { onStatus(it, true) })) {
                        onStatus(clickActionUpdatedTemplate.replace("%1\$s", actionLabel), false)
                    }
                },
                label = { Text(actionLabel) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag(tag),
            )
        }
    }
}

@Composable
fun BuildStudioGroupDeedDialogs(
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean = backend.canMutate,
    showGroupPickerState: androidx.compose.runtime.MutableState<Boolean>,
    showDeedConfirmState: androidx.compose.runtime.MutableState<Boolean>,
    onStatus: (String, Boolean) -> Unit,
) {
    if (selectedObject == null || !backend.supportsGroupDeed) return
    if (showGroupPickerState.value) {
        BuildStudioGroupPickerDialog(
            groups = groups,
            assignedGroupId = inspectInfo?.groupId,
            isConnected = isConnected,
            onSelectGroup = { groupId, statusMessage ->
                showGroupPickerState.value = false
                if (backend.setObjectGroup(selectedObject.localId, groupId, onError = { onStatus(it, true) })) {
                    onStatus(statusMessage, false)
                }
            },
            onDismiss = { showGroupPickerState.value = false },
        )
    }

    if (showDeedConfirmState.value) {
        BuildStudioDeedConfirmDialog(
            localId = selectedObject.localId,
            inspectInfo = inspectInfo,
            groups = groups,
            knownNames = knownNames,
            onConfirmDeed = { targetGroupId, deededStatusMsg ->
                showDeedConfirmState.value = false
                if (backend.deedObjectToGroup(selectedObject.localId, targetGroupId, onError = { onStatus(it, true) })) {
                    onStatus(deededStatusMsg, false)
                }
            },
            onDismiss = { showDeedConfirmState.value = false },
        )
    }
}

@Composable
fun BuildStudioGroupDeedSection(
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean,
    supportsGroupDeed: Boolean = true,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_studio_perms_group", "Group"))
    val assignedGroupId = inspectInfo?.groupId?.takeIf { it != Messages.NULL_UUID }
    val assignedGroupName =
        assignedGroupId?.let { gid ->
            groups.firstOrNull { it.id == gid }?.name ?: knownNames[gid] ?: "—"
        } ?: viewerStringResource("world_build_studio_perms_group_none", "None")
    val deedEligibility = ObjectPermissionsLogic.evaluateDeedEligibility(inspectInfo, groups)
    val canDeed = supportsGroupDeed && isConnected && deedEligibility == ObjectPermissionsLogic.DeedEligibility.ELIGIBLE
    Text(
        text = viewerStringResource("world_build_studio_perms_group_assigned", "Assigned group: %1\$s", assignedGroupName),
        style = MaterialTheme.typography.bodyMedium,
        color = cs.onSurface,
        modifier = Modifier.testTag("build_perm_group_name"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedButton(
            enabled = supportsGroupDeed && isConnected,
            onClick = onOpenGroupPicker,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_perm_group_select"),
        ) {
            Text(viewerStringResource("world_build_studio_perms_group_set", "Set Group"))
        }
        ThemedButton(
            enabled = canDeed,
            onClick = onOpenDeedConfirm,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_perm_deed"),
        ) {
            Text(viewerStringResource("world_build_studio_perms_deed", "Deed to Group"))
        }
    }
    if (!supportsGroupDeed) {
        Text(
            text = OfflineSceneBuildBackend.OFFLINE_GROUP_DEED_UNSUPPORTED_MESSAGE,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("build_perm_deed_hint"),
        )
    } else if (deedEligibility != ObjectPermissionsLogic.DeedEligibility.ELIGIBLE) {
        val deedHintRes = when (deedEligibility) {
            ObjectPermissionsLogic.DeedEligibility.NO_GROUP_ASSIGNED ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_no_group", "Assign a group first to enable deeding.")

            ObjectPermissionsLogic.DeedEligibility.ALREADY_GROUP_OWNED ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_already_owned", "This object is already owned by the group.")

            ObjectPermissionsLogic.DeedEligibility.MISSING_GROUP_DEED_POWER ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_no_power", "You lack permission to deed objects to this group.")

            ObjectPermissionsLogic.DeedEligibility.NOT_SHARED_WITH_GROUP ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_not_shared", "Enable Share with group to deed this object.")

            ObjectPermissionsLogic.DeedEligibility.NO_TRANSFER_PERMISSION ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_no_transfer", "Only transferable objects can be deeded to a group.")

            ObjectPermissionsLogic.DeedEligibility.ELIGIBLE ->
                ViewerResourceBridge.stringResByName("world_build_studio_perms_deed_hint_no_group", "Assign a group first to enable deeding.")
        }
        Text(
            text = stringResource(deedHintRes),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("build_perm_deed_hint"),
        )
    }
}

@Composable
private fun BuildStudioGroupPickerDialog(
    groups: List<GroupInfo>,
    assignedGroupId: UUID?,
    isConnected: Boolean,
    onSelectGroup: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val groupClearedMsg = viewerStringResource("world_build_studio_perms_group_cleared", "Cleared object group")
    val groupUpdatedTemplate = viewerStringResource("world_build_studio_perms_group_updated", "Group set to %1\$s", "%1\$s")
    ThemedDialog(
        title = viewerStringResource("world_build_studio_perms_group_picker_title", "Assign Group"),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_group_picker_cancel"),
            ) {
                Text(viewerStringResource("settings_cache_settings_cancel", "Cancel"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                enabled = isConnected,
                onClick = { onSelectGroup(Messages.NULL_UUID, groupClearedMsg) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("build_group_option_none"),
            ) {
                Text(viewerStringResource("world_build_studio_perms_group_clear", "None (Clear group)"))
            }
            if (groups.isEmpty()) {
                Text(
                    text = viewerStringResource("world_build_studio_perms_group_empty", "You are not a member of any groups."),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                groups.forEach { group ->
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            onSelectGroup(group.id, groupUpdatedTemplate.replace("%1\$s", group.name))
                        },
                        selected = assignedGroupId == group.id,
                        variant = if (assignedGroupId == group.id) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.OUTLINED
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTagForGroupId("build_group_option", group.id),
                    ) {
                        Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioDeedConfirmDialog(
    localId: Long,
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    onConfirmDeed: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val targetGroupId = inspectInfo?.groupId?.takeIf { it != Messages.NULL_UUID } ?: return
    val objectLabel = inspectInfo.name.takeIf { it.isNotBlank() }
        ?: viewerStringResource("world_object_fallback_name", "Object #%1\$d", localId)
    val targetGroupName =
        groups.firstOrNull { it.id == targetGroupId }?.name ?: knownNames[targetGroupId] ?: "—"
    val deededStatusMsg = viewerStringResource("world_build_studio_perms_deed_status", "Deeded object to %1\$s", targetGroupName)
    ConfirmDestructiveDialog(
        title = viewerStringResource("world_build_studio_perms_deed_confirm_title", "Deed Object to Group?"),
        message = viewerStringResource(
            "world_build_studio_perms_deed_confirm_message",
            "Deeding \"%1\$s\" permanently transfers ownership to %2\$s. You will no longer personally own this object and this cannot be undone.",
            objectLabel,
            targetGroupName,
        ),
        confirmLabel = viewerStringResource("world_build_studio_perms_deed_confirm_action", "Deed"),
        onConfirm = { onConfirmDeed(targetGroupId, deededStatusMsg) },
        onDismiss = onDismiss,
        confirmTestTag = "build_deed_confirm",
        dismissTestTag = "build_deed_dismiss",
    )
}

@Composable
internal fun BuildStudioSheetDialogsHost(
    host: ViewerHost,
    backend: LiveSessionBuildBackend,
    selectedObject: SimObject?,
    liveSelectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    objId: UUID?,
    activeGroupId: UUID?,
    isConnected: Boolean,
    isObjectLocked: Boolean,
    rlvaAllowsRez: Boolean,
    canModifyObject: Boolean,
    canMutateContents: Boolean,
    readOnlyObjectMsg: String,
    showDeleteConfirm: Boolean,
    onDismissDeleteConfirm: () -> Unit,
    showDiscardConfirm: Boolean,
    onDismissDiscardConfirm: () -> Unit,
    showRezStudioPlanWizard: Boolean,
    onDismissRezStudioPlanWizard: () -> Unit,
    showOxpImportWizard: Boolean,
    onDismissOxpImportWizard: () -> Unit,
    showBackupObjectDialog: Boolean,
    onDismissBackupObjectDialog: () -> Unit,
    showGroupPickerState: androidx.compose.runtime.MutableState<Boolean>,
    showDeedConfirmState: androidx.compose.runtime.MutableState<Boolean>,
    activeAssetPicker: AssetPickerRequest?,
    onDismissAssetPicker: () -> Unit,
    pendingDeleteItem: TaskInventoryItem?,
    onDismissPendingDeleteItem: () -> Unit,
    editingScript: TaskInventoryItem?,
    onDismissEditingScript: () -> Unit,
    readingNotecard: TaskInventoryItem?,
    notecardReloadNonce: Int,
    notecardLoading: Boolean,
    notecardError: String?,
    notecardBody: String?,
    notecardEmbeddedItems: List<NotecardEmbeddedItem>,
    onDismissNotecard: () -> Unit,
    onRetryNotecard: () -> Unit,
    showAddItemDialog: Boolean,
    onDismissAddItemDialog: () -> Unit,
    onRequestNoCopyMove: (InventoryItem) -> Unit,
    pendingNoCopyAddItem: InventoryItem?,
    onDismissNoCopyAddItem: () -> Unit,
    showBulkContentPermissions: Boolean,
    onDismissBulkContentPermissions: () -> Unit,
    onClose: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val session = host.session
    val resources = LocalContext.current.resources
    if (showDeleteConfirm && selectedObject != null) {
        val objectLabel = inspectInfo?.name?.takeIf { it.isNotBlank() }
            ?: viewerStringResource("world_object_fallback_name", "Object #%1\$d", selectedObject.localId)
        ConfirmDestructiveDialog(
            title = stringResource(
                if (isObjectLocked) {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_locked_object_title", "Delete Locked Object?")
                } else {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_object_title", "Delete In-World Object?")
                },
            ),
            message = stringResource(
                if (isObjectLocked) {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_locked_object_message", "\"%1\$s\" is locked to prevent accidental changes. Are you sure you want to delete it from the region?")
                } else {
                    ViewerResourceBridge.stringResByName("world_confirm_delete_object_message", "Deletes \"%1\$s\" from the region and sends it to Trash if you have permission. This action runs on the simulator.")
                },
                objectLabel,
            ),
            confirmLabel = viewerStringResource("world_confirm_delete_action", "Delete"),
            onConfirm = {
                onDismissDeleteConfirm()
                if (backend.deleteObject(selectedObject.localId) { onStatus(it, true) }) {
                    onClose()
                }
            },
            onDismiss = onDismissDeleteConfirm,
            confirmTestTag = "build_delete_confirm",
        )
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("world_studio_discard_edits_title", "Discard unsaved edits?"),
            message = viewerStringResource("world_build_studio_discard_body", "You have unsaved object changes. Discard them and close the studio?"),
            confirmLabel = viewerStringResource("world_lsl_script_editor_discard_confirm", "Discard"),
            dismissLabel = viewerStringResource("world_lsl_script_editor_discard_keep", "Keep editing"),
            onConfirm = {
                onDismissDiscardConfirm()
                onClose()
            },
            onDismiss = onDismissDiscardConfirm,
            confirmTestTag = "build_studio_discard_confirm",
            dismissTestTag = "build_studio_discard_cancel",
        )
    }

    if (showRezStudioPlanWizard) {
        RezStudioPlanWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = onDismissRezStudioPlanWizard,
            onStatus = onStatus,
            manifestStore = host.studioBuildSyncManifestStore,
            accountScope = host.activeAccountKey(),
            outboxStore = host.offlineOutboxStore,
            onQueueOfflineBuild = { project, writeArchive, uploadAssets, approvedFee ->
                val region = session.region.value
                val parcelName = session.parcel.value?.name
                host.queueOfflineStudioBuildSync(
                    projectId = project.manifest.projectId,
                    projectName = project.manifest.projectName.ifBlank { project.regionName },
                    targetRegionName = region?.name,
                    targetRegionHandle = region?.handle,
                    targetParcelName = parcelName,
                    uploadBundledAssets = uploadAssets,
                    approvedUploadFeeLinden = approvedFee,
                    writeArchive = writeArchive,
                )
            },
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            oxpBackupTrimEvent = host.oxpBackupTrimEvent,
            materialFetcher = host.materials,
        )
    }

    if (showOxpImportWizard) {
        OxpImportWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = onDismissOxpImportWizard,
            onStatus = onStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            trimMemoryEvent = host.oxpBackupTrimEvent,
        )
    }

    val backupTarget = selectedObject
    if (showBackupObjectDialog && backupTarget != null) {
        ObjectBackupExportDialog(
            session = session,
            targetLocalId = backupTarget.localId,
            fallbackName = inspectInfo?.name?.takeIf { it.isNotBlank() } ?: "#${backupTarget.localId}",
            onDismiss = onDismissBackupObjectDialog,
            onStatus = onStatus,
            deviceTierDefaults = host.prefs.deviceTierDefaults,
        )
    }

    if (selectedObject != null && (showGroupPickerState.value || showDeedConfirmState.value)) {
        BuildStudioGroupDeedDialogsHost(
            session = session,
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            showGroupPickerState = showGroupPickerState,
            showDeedConfirmState = showDeedConfirmState,
            onStatus = onStatus,
        )
    }

    val pickerReq = activeAssetPicker
    if (pickerReq != null) {
        FeatureBuildStudioHostBridge.modals.InventoryAssetPicker(
            host = host,
            assetType = pickerReq.assetType,
            title = pickerReq.title,
            onSelect = pickerReq.onPicked,
            onDismiss = onDismissAssetPicker,
        )
    }

    val deleteTarget = pendingDeleteItem
    if (deleteTarget != null && selectedObject != null && objId != null) {
        ThemedDialog(
            title = viewerStringResource("world_build_studio_remove_from_object_title", "Remove from object?"),
            onDismissRequest = onDismissPendingDeleteItem,
            dismissButton = {
                ThemedButton(
                    onClick = onDismissPendingDeleteItem,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("world_build_studio_close", "Close"))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = canMutateContents,
                    onClick = {
                        if (!canModifyObject) {
                            onStatus(readOnlyObjectMsg, true)
                        } else {
                            if (backend.removeTaskInventoryItem(selectedObject.localId, objId, deleteTarget.itemId) {
                                    onStatus(it, true)
                                }
                            ) {
                                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_removed_item", "Removed %1\$s"), deleteTarget.name), false)
                            }
                        }
                        onDismissPendingDeleteItem()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_delete_confirm"),
                ) {
                    Text(viewerStringResource("shell_more_remove", "Remove"))
                }
            },
        ) {
            Text(viewerStringResource("world_build_studio_remove_from_object_body", "Permanently remove \"%1\$s\" from this object's contents?", deleteTarget.name))
        }
    }

    val openScript = editingScript
    if (openScript != null && objId != null) {
        FeatureBuildStudioHostBridge.modals.LslScriptEditor(
            host = host,
            objectId = objId,
            scriptItem = openScript,
            canModify = ObjectPermissionsLogic.canModifyTaskItem(
                inspectInfo = inspectInfo,
                item = openScript,
                agentId = session.selfId,
                activeGroupId = activeGroupId,
            ),
            canControlScript = ObjectPermissionsLogic.canControlTaskScripts(
                inspectInfo = inspectInfo,
                agentId = session.selfId,
                activeGroupId = activeGroupId,
            ),
            onDismiss = onDismissEditingScript,
        )
    }

    val openNotecard = readingNotecard
    if (openNotecard != null && objId != null) {
        FeatureBuildStudioHostBridge.modals.NotecardReader(
            notecardKey = Triple(objId, openNotecard.itemId, notecardReloadNonce),
            title = openNotecard.name,
            loading = notecardLoading,
            error = notecardError,
            body = notecardBody,
            embeddedItems = notecardEmbeddedItems,
            canEdit = false,
            onDismiss = onDismissNotecard,
            onRetryLoad = onRetryNotecard,
            onEdit = {},
            onTeleportSlurl = { dest ->
                onDismissNotecard()
                host.pendingTeleportPrompt.value = dest
            },
            onCopyItem = { embeddedItem ->
                val _ = session.copyInventoryFromNotecardAsync(
                    notecardItemId = openNotecard.itemId,
                    embeddedItem = embeddedItem,
                    objectId = objId,
                )
            },
            translationController = host.chatTranslationController,
            documentAudioReader = host.documentAudioReader,
        )
    }

    if (showAddItemDialog && selectedObject != null) {
        BuildStudioAddItemDialogHost(
            host = host,
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            canMutateContents = canMutateContents,
            canModifyObject = canModifyObject,
            readOnlyObjectMsg = readOnlyObjectMsg,
            onDismiss = onDismissAddItemDialog,
            onRequestNoCopyMove = onRequestNoCopyMove,
            onStatus = onStatus,
        )
    }

    val noCopyTarget = pendingNoCopyAddItem
    if (noCopyTarget != null && selectedObject != null) {
        ThemedDialog(
            title = viewerStringResource("world_build_studio_move_no_copy_title", "Move no-copy item?"),
            onDismissRequest = onDismissNoCopyAddItem,
            dismissButton = {
                ThemedButton(
                    onClick = onDismissNoCopyAddItem,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("world_build_studio_close", "Close"))
                }
            },
            confirmButton = {
                ThemedButton(
                    enabled = canMutateContents,
                    onClick = {
                        if (!canModifyObject) {
                            onStatus(readOnlyObjectMsg, true)
                        } else {
                            if (backend.copyInventoryToTask(selectedObject.localId, noCopyTarget) {
                                    onStatus(it, true)
                                }
                            ) {
                                onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_moved_item", "Moved %1\$s"), noCopyTarget.name), false)
                            }
                        }
                        onDismissNoCopyAddItem()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_move_no_copy_confirm"),
                ) {
                    Text(viewerStringResource("world_build_studio_move_no_copy_confirm", "Move to Object"))
                }
            },
        ) {
            Text(viewerStringResource("world_build_studio_move_no_copy_body", "\"%1\$s\" is no-copy. Moving it into this object will remove it from your Inventory.", noCopyTarget.name))
        }
    }
    if (showBulkContentPermissions && selectedObject != null) {
        BuildStudioScopedBulkContentPermissionsHost(
            session = session,
            backend = backend,
            selectedObject = selectedObject,
            liveSelectedObject = liveSelectedObject,
            inspectInfo = inspectInfo,
            canMutate = canMutateContents && backend.isLiveSession,
            readOnlyMessage = if (!isConnected) viewerStringResource("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.") else readOnlyObjectMsg,
            onDismiss = onDismissBulkContentPermissions,
            onStatus = onStatus,
        )
    }
}
