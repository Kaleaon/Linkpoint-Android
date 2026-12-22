package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID

@Composable
internal fun BuildStudioPermissionsTab(
    session: ViewerSession,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean,
    disconnectedMsg: String,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val ownerMask = inspectInfo?.ownerMask ?: ObjectPermissionsLogic.PERM_ALL
    val effectiveOwner = if (ownerMask == 0L) ObjectPermissionsLogic.PERM_ALL else ownerMask
    val groupMask = inspectInfo?.groupMask ?: 0L
    val everyoneMask = inspectInfo?.everyoneMask ?: 0L
    val nextOwnerMask =
        inspectInfo?.nextOwnerMask
            ?: (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE)

    val shareWithGroup =
        (groupMask and ObjectPermissionsLogic.PERM_MOVE) != 0L ||
            (groupMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L ||
            (groupMask and ObjectPermissionsLogic.PERM_COPY) != 0L
    val everyoneCopy = (everyoneMask and ObjectPermissionsLogic.PERM_COPY) != 0L
    val everyoneMove = (everyoneMask and ObjectPermissionsLogic.PERM_MOVE) != 0L
    val nextMod = (nextOwnerMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L
    val nextCopy = (nextOwnerMask and ObjectPermissionsLogic.PERM_COPY) != 0L
    val nextTrans = (nextOwnerMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L

    val permModifyLabel = stringResource(R.string.inventory_properties_perm_modify)
    val permCopyLabel = stringResource(R.string.inventory_properties_perm_copy)
    val permTransferLabel = stringResource(R.string.inventory_properties_perm_transfer)
    val permNoneLabel = stringResource(R.string.world_object_perm_none)
    val ownerSummary =
        buildList {
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L) add(permModifyLabel)
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L) add(permCopyLabel)
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L) add(permTransferLabel)
        }.ifEmpty { listOf(permNoneLabel) }.joinToString(" · ")

    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_owner_summary))
    Text(ownerSummary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)

    ThemedHorizontalDivider()
    BuildStudioGroupDeedSection(
        inspectInfo = inspectInfo,
        groups = groups,
        knownNames = knownNames,
        isConnected = isConnected,
        onOpenGroupPicker = onOpenGroupPicker,
        onOpenDeedConfirm = onOpenDeedConfirm,
    )
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perms_share_group),
        checked = shareWithGroup,
        enabled = isConnected,
        testTag = "build_perm_group_share",
    ) { enabled ->
        val nextGroupMask = ObjectPermissionsLogic.sanitizeGroupMask(ownerMask, enabled)
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_GROUP,
                    newMask = nextGroupMask,
                    previousMask = groupMask,
                )
            }
        ) {
            onStatus(resources.getString(R.string.world_build_studio_status_updated_group_perms), false)
        }
    }

    ThemedHorizontalDivider()
    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_everyone))
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perms_everyone_copy),
        checked = everyoneCopy,
        enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
        testTag = "build_perm_everyone_copy",
    ) { allowCopy ->
        val nextEveryone =
            ObjectPermissionsLogic.sanitizeEveryoneMask(
                ownerMask,
                allowCopy,
                everyoneMove,
            )
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_EVERYONE,
                    newMask = nextEveryone,
                    previousMask = everyoneMask,
                )
            }
        ) {
            onStatus(resources.getString(R.string.world_build_studio_status_updated_everyone_perms), false)
        }
    }
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perms_everyone_move),
        checked = everyoneMove,
        enabled = isConnected,
        testTag = "build_perm_everyone_move",
    ) { allowMove ->
        val nextEveryone =
            ObjectPermissionsLogic.sanitizeEveryoneMask(
                ownerMask,
                everyoneCopy,
                allowMove,
            )
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_EVERYONE,
                    newMask = nextEveryone,
                    previousMask = everyoneMask,
                )
            }
        ) {
            onStatus(resources.getString(R.string.world_build_studio_status_updated_everyone_perms), false)
        }
    }

    ThemedHorizontalDivider()
    ThemedSectionTitle(stringResource(R.string.world_build_studio_perms_next_owner))
    val updateNextOwner: (Long, Boolean) -> Unit = { bit, checked ->
        val desired = if (checked) (nextOwnerMask or bit) else (nextOwnerMask and bit.inv())
        val sanitized =
            ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = ownerMask,
                desiredNextOwnerMask = desired,
                toggledBit = bit,
            )
        if (runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { onStatus(it, true) },
            ) {
                session.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                    newMask = sanitized,
                    previousMask = nextOwnerMask,
                )
            }
        ) {
            onStatus(resources.getString(R.string.world_build_studio_status_updated_next_owner_perms), false)
        }
    }
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perm_modify),
        checked = nextMod,
        enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
        testTag = "build_perm_next_modify",
    ) { updateNextOwner(ObjectPermissionsLogic.PERM_MODIFY, it) }
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perm_copy),
        checked = nextCopy,
        enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
        testTag = "build_perm_next_copy",
    ) { updateNextOwner(ObjectPermissionsLogic.PERM_COPY, it) }
    PermissionSwitchRow(
        label = stringResource(R.string.world_build_studio_perm_transfer),
        checked = nextTrans,
        enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
        testTag = "build_perm_next_transfer",
    ) { updateNextOwner(ObjectPermissionsLogic.PERM_TRANSFER, it) }
    Text(
        text = stringResource(R.string.world_build_studio_perms_rule_hint),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
}
