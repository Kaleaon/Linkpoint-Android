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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID

internal data class BuildStudioEditKindLabels(
    val labels: Map<BuildEditKind, String>,
    val undoApplied: Map<BuildEditKind, String>,
    val redoApplied: Map<BuildEditKind, String>,
)

@Composable
internal fun buildStudioEditKindLabels(): BuildStudioEditKindLabels {
    val labels = mapOf(
        BuildEditKind.TRANSFORM to stringResource(R.string.world_build_edit_kind_transform),
        BuildEditKind.SHAPE to stringResource(R.string.world_build_edit_kind_shape),
        BuildEditKind.TEXTURE to stringResource(R.string.world_build_edit_kind_texture),
        BuildEditKind.FEATURES to stringResource(R.string.world_build_edit_kind_features),
        BuildEditKind.OBJECT_FLAGS to stringResource(R.string.world_build_edit_kind_object_flags),
        BuildEditKind.OBJECT_SALE to stringResource(R.string.world_build_edit_kind_object_sale),
    )
    return BuildStudioEditKindLabels(
        labels = labels,
        undoApplied = labels.mapValues { (_, label) ->
            stringResource(R.string.world_build_undo_kind_applied, label)
        },
        redoApplied = labels.mapValues { (_, label) ->
            stringResource(R.string.world_build_redo_kind_applied, label)
        },
    )
}

internal class BuildStudioTransformFields(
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
internal fun BuildStudioLockedFlagToggle(
    session: ViewerSession,
    localId: Long,
    inspectInfo: ObjectInspectInfo?,
    isObjectLocked: Boolean,
    isConnected: Boolean,
    disconnectedMsg: String,
    lockedStatusMsg: String,
    unlockedStatusMsg: String,
    onStatus: (String, Boolean) -> Unit,
) {
    FlagToggle(
        label = stringResource(R.string.world_build_studio_flag_locked),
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
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = localId,
                    field = ObjectPermissionsLogic.FIELD_OWNER,
                    newMask = newMask,
                    previousMask = previousMask,
                )
            }
        ) {
            onStatus(if (nextLocked) lockedStatusMsg else unlockedStatusMsg, false)
        }
    }
}

@Composable
internal fun BuildStudioClickActionSection(
    session: ViewerSession,
    localId: Long,
    currentClickAction: Int,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String, Boolean) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.world_build_studio_click_action_section))
    val clickActionOptions = listOf(
        Triple(ClickAction.TOUCH, stringResource(R.string.world_build_studio_click_action_touch), "build_click_action_touch"),
        Triple(ClickAction.SIT, stringResource(R.string.world_build_studio_click_action_sit), "build_click_action_sit"),
        Triple(ClickAction.BUY, stringResource(R.string.world_build_studio_click_action_buy), "build_click_action_buy"),
        Triple(ClickAction.PAY, stringResource(R.string.world_build_studio_click_action_pay), "build_click_action_pay"),
        Triple(ClickAction.OPEN, stringResource(R.string.world_build_studio_click_action_open), "build_click_action_open"),
        Triple(ClickAction.PLAY, stringResource(R.string.world_build_studio_click_action_play_media), "build_click_action_play"),
        Triple(ClickAction.OPEN_MEDIA, stringResource(R.string.world_build_studio_click_action_open_media), "build_click_action_open_media"),
        Triple(ClickAction.ZOOM, stringResource(R.string.world_build_studio_click_action_zoom), "build_click_action_zoom"),
        Triple(ClickAction.DISABLED, stringResource(R.string.world_build_studio_click_action_none), "build_click_action_none"),
        Triple(ClickAction.IGNORE, stringResource(R.string.world_build_studio_click_action_ignore), "build_click_action_ignore"),
    )
    val clickActionUpdatedTemplate =
        stringResource(R.string.world_build_studio_click_action_updated, "%1\$s")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        clickActionOptions.forEach { (actionCode, actionLabel, tag) ->
            ThemedChip(
                selected = currentClickAction == actionCode,
                enabled = isConnected,
                onClick = {
                    if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(it, true) },
                        ) {
                            session.updateObjectClickAction(localId, actionCode)
                        }
                    ) {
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
internal fun BuildStudioGroupDeedDialogs(
    session: ViewerSession,
    selectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean,
    disconnectedMsg: String,
    showGroupPickerState: androidx.compose.runtime.MutableState<Boolean>,
    showDeedConfirmState: androidx.compose.runtime.MutableState<Boolean>,
    onStatus: (String, Boolean) -> Unit,
) {
    if (selectedObject == null) return
    if (showGroupPickerState.value) {
        BuildStudioGroupPickerDialog(
            groups = groups,
            assignedGroupId = inspectInfo?.groupId,
            isConnected = isConnected,
            onSelectGroup = { groupId, statusMessage ->
                showGroupPickerState.value = false
                if (runConnectedSessionAction(
                        session = session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { onStatus(it, true) },
                    ) {
                        session.setObjectGroup(selectedObject.localId, groupId)
                    }
                ) {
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
                if (runConnectedSessionAction(
                        session = session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { onStatus(it, true) },
                    ) {
                        session.deedObjectToGroup(selectedObject.localId, targetGroupId)
                    }
                ) {
                    onStatus(deededStatusMsg, false)
                }
            },
            onDismiss = { showDeedConfirmState.value = false },
        )
    }
}

@Composable
internal fun BuildStudioGroupDeedSection(
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_group))
    val assignedGroupId = inspectInfo?.groupId?.takeIf { it != Messages.NULL_UUID }
    val assignedGroupName =
        assignedGroupId?.let { gid ->
            groups.firstOrNull { it.id == gid }?.name ?: knownNames[gid] ?: "—"
        } ?: stringResource(R.string.world_build_studio_perms_group_none)
    val deedEligibility = ObjectPermissionsLogic.evaluateDeedEligibility(inspectInfo, groups)
    val canDeed = isConnected && deedEligibility == ObjectPermissionsLogic.DeedEligibility.ELIGIBLE
    Text(
        text = stringResource(R.string.world_build_studio_perms_group_assigned, assignedGroupName),
        style = MaterialTheme.typography.bodyMedium,
        color = cs.onSurface,
        modifier = Modifier.testTag("build_perm_group_name"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedButton(
            enabled = isConnected,
            onClick = onOpenGroupPicker,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_perm_group_select"),
        ) {
            Text(stringResource(R.string.world_build_studio_perms_group_set))
        }
        ThemedButton(
            enabled = canDeed,
            onClick = onOpenDeedConfirm,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_perm_deed"),
        ) {
            Text(stringResource(R.string.world_build_studio_perms_deed))
        }
    }
    if (deedEligibility != ObjectPermissionsLogic.DeedEligibility.ELIGIBLE) {
        val deedHintRes = when (deedEligibility) {
            ObjectPermissionsLogic.DeedEligibility.NO_GROUP_ASSIGNED ->
                R.string.world_build_studio_perms_deed_hint_no_group

            ObjectPermissionsLogic.DeedEligibility.ALREADY_GROUP_OWNED ->
                R.string.world_build_studio_perms_deed_hint_already_owned

            ObjectPermissionsLogic.DeedEligibility.MISSING_GROUP_DEED_POWER ->
                R.string.world_build_studio_perms_deed_hint_no_power

            ObjectPermissionsLogic.DeedEligibility.NOT_SHARED_WITH_GROUP ->
                R.string.world_build_studio_perms_deed_hint_not_shared

            ObjectPermissionsLogic.DeedEligibility.NO_TRANSFER_PERMISSION ->
                R.string.world_build_studio_perms_deed_hint_no_transfer

            ObjectPermissionsLogic.DeedEligibility.ELIGIBLE ->
                R.string.world_build_studio_perms_deed_hint_no_group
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
    val cs = MaterialTheme.colorScheme
    val groupClearedMsg = stringResource(R.string.world_build_studio_perms_group_cleared)
    val groupUpdatedTemplate = stringResource(R.string.world_build_studio_perms_group_updated, "%1\$s")
    ThemedDialog(
        title = stringResource(R.string.world_build_studio_perms_group_picker_title),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_group_picker_cancel"),
            ) {
                Text(stringResource(R.string.settings_cache_settings_cancel))
            }
        },
    ) {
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
                Text(stringResource(R.string.world_build_studio_perms_group_clear))
            }
            if (groups.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_build_studio_perms_group_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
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
                            .testTag("build_group_option_${group.id}"),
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
        ?: stringResource(R.string.world_object_fallback_name, localId)
    val targetGroupName =
        groups.firstOrNull { it.id == targetGroupId }?.name ?: knownNames[targetGroupId] ?: "—"
    val deededStatusMsg = stringResource(R.string.world_build_studio_perms_deed_status, targetGroupName)
    ConfirmDestructiveDialog(
        title = stringResource(R.string.world_build_studio_perms_deed_confirm_title),
        message = stringResource(
            R.string.world_build_studio_perms_deed_confirm_message,
            objectLabel,
            targetGroupName,
        ),
        confirmLabel = stringResource(R.string.world_build_studio_perms_deed_confirm_action),
        onConfirm = { onConfirmDeed(targetGroupId, deededStatusMsg) },
        onDismiss = onDismiss,
        confirmTestTag = "build_deed_confirm",
        dismissTestTag = "build_deed_dismiss",
    )
}
