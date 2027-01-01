package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun BuildStudioPermissionsTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    groups: List<GroupInfo>,
    knownNames: Map<UUID, String>,
    isConnected: Boolean = backend.canMutate,
    onOpenGroupPicker: () -> Unit = {},
    onOpenDeedConfirm: () -> Unit = {},
    onOpenBulkContentPermissions: (() -> Unit)? = null,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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

    val permModifyLabel = viewerStringResource("inventory_properties_perm_modify", "Modify")
    val permCopyLabel = viewerStringResource("inventory_properties_perm_copy", "Copy")
    val permTransferLabel = viewerStringResource("inventory_properties_perm_transfer", "Transfer")
    val permNoneLabel = viewerStringResource("world_object_perm_none", "None")
    val ownerSummary =
        buildList {
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L) add(permModifyLabel)
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L) add(permCopyLabel)
            if ((effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L) add(permTransferLabel)
        }.ifEmpty { listOf(permNoneLabel) }.joinToString(" · ")

    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_perms_owner_summary))
    Text(ownerSummary, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)

    val nextOwnerExpanded = sectionState.isExpanded(BuildStudioSectionIds.PERMISSIONS_NEXT_OWNER)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_perms_next_owner),
        expanded = nextOwnerExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.PERMISSIONS_NEXT_OWNER) },
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.PERMISSIONS_NEXT_OWNER)),
    ) {
        val updateNextOwner: (Long, Boolean) -> Unit = { bit, checked ->
            val desired = if (checked) (nextOwnerMask or bit) else (nextOwnerMask and bit.inv())
            val sanitized =
                ObjectPermissionsLogic.sanitizeNextOwnerMask(
                    ownerMask = ownerMask,
                    desiredNextOwnerMask = desired,
                    toggledBit = bit,
                )
            if (backend.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                    newMask = sanitized,
                    previousMask = nextOwnerMask,
                    onError = { onStatus(it, true) },
                )
            ) {
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_next_owner_perms), false)
            }
        }
        PermissionSwitchRow(
            label = viewerStringResource("world_build_studio_perm_modify", "Modify"),
            checked = nextMod,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
            testTag = "build_perm_next_modify",
        ) { updateNextOwner(ObjectPermissionsLogic.PERM_MODIFY, it) }
        PermissionSwitchRow(
            label = viewerStringResource("world_build_studio_perm_copy", "Copy"),
            checked = nextCopy,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_COPY) != 0L,
            testTag = "build_perm_next_copy",
        ) { updateNextOwner(ObjectPermissionsLogic.PERM_COPY, it) }
        PermissionSwitchRow(
            label = viewerStringResource("world_build_studio_perm_transfer", "Transfer"),
            checked = nextTrans,
            enabled = isConnected && (effectiveOwner and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
            testTag = "build_perm_next_transfer",
        ) { updateNextOwner(ObjectPermissionsLogic.PERM_TRANSFER, it) }
        Text(
            text = stringResource(BuildStudioR.string.world_build_studio_perms_rule_hint),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (onOpenBulkContentPermissions != null) {
            ThemedHorizontalDivider()
            ThemedButton(
                onClick = onOpenBulkContentPermissions,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_perm_adjust_content_permissions"),
            ) {
                Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_title))
            }
        }
    }

    val sharingExpanded = sectionState.isExpanded(BuildStudioSectionIds.PERMISSIONS_SHARING)
    val hasSharedPermissions = BuildStudioSectionBadges.hasSharedPermissions(
        shareWithGroup = shareWithGroup,
        everyoneCopy = everyoneCopy,
        everyoneMove = everyoneMove,
    )
    ThemedAccordionSection(
        title = viewerStringResource("world_build_section_permissions_sharing", "Group & Everyone Access"),
        expanded = sharingExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.PERMISSIONS_SHARING) },
        hasActiveOverride = !sharingExpanded && hasSharedPermissions,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.PERMISSIONS_SHARING),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.PERMISSIONS_SHARING)),
    ) {
        BuildStudioGroupDeedSection(
            inspectInfo = inspectInfo,
            groups = groups,
            knownNames = knownNames,
            isConnected = isConnected,
            supportsGroupDeed = backend.supportsGroupDeed,
            onOpenGroupPicker = onOpenGroupPicker,
            onOpenDeedConfirm = onOpenDeedConfirm,
        )
        PermissionSwitchRow(
            label = stringResource(BuildStudioR.string.world_build_studio_perms_share_group),
            checked = shareWithGroup,
            enabled = isConnected,
            testTag = "build_perm_group_share",
        ) { enabled ->
            val nextGroupMask = ObjectPermissionsLogic.sanitizeGroupMask(ownerMask, enabled)
            if (backend.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_GROUP,
                    newMask = nextGroupMask,
                    previousMask = groupMask,
                    onError = { onStatus(it, true) },
                )
            ) {
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_group_perms), false)
            }
        }

        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_perms_everyone))
        PermissionSwitchRow(
            label = stringResource(BuildStudioR.string.world_build_studio_perms_everyone_copy),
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
            if (backend.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_EVERYONE,
                    newMask = nextEveryone,
                    previousMask = everyoneMask,
                    onError = { onStatus(it, true) },
                )
            ) {
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_everyone_perms), false)
            }
        }
        PermissionSwitchRow(
            label = stringResource(BuildStudioR.string.world_build_studio_perms_everyone_move),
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
            if (backend.setObjectPermissionMask(
                    localId = selectedObject.localId,
                    field = ObjectPermissionsLogic.FIELD_EVERYONE,
                    newMask = nextEveryone,
                    previousMask = everyoneMask,
                    onError = { onStatus(it, true) },
                )
            ) {
                onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_everyone_perms), false)
            }
        }
    }
}
