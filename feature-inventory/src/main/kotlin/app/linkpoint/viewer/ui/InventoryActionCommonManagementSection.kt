package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun InventoryActionCommonManagementSection(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    aisThumbnailSupportedOverride: Boolean?,
    otherPaneTarget: InventoryOtherPaneTarget?,
    onShare: (InventoryTarget) -> Unit,
    onFindOriginal: (InventoryItem) -> Unit,
    onFindAllLinks: (InventoryTarget) -> Unit,
    onReplaceLinks: (InventoryItem) -> Unit,
    onCleanupBrokenLinks: () -> Unit,
    onProperties: (InventoryItem) -> Unit,
    onCopyAssetUuid: ((InventoryItem) -> Unit)? = null,
    onManageTags: ((InventoryTarget) -> Unit)?,
    onChangeThumbnail: ((InventoryTarget) -> Unit)?,
    onCopy: (InventoryItem) -> Unit,
    onCopyToSuitcase: (InventoryItem, UUID) -> Unit,
    onMoveToSuitcase: (InventoryItem, UUID) -> Unit,
    onCopyToMarketplace: (InventoryItem, UUID) -> Unit,
    onMoveToMarketplace: (InventoryItem, UUID) -> Unit,
    onCreateLink: (InventoryItem) -> Unit,
    onCopyToClipboard: (InventoryItem) -> Unit,
    onPasteIntoFolder: (InventoryFolder) -> Unit,
    onPasteLinkIntoFolder: (InventoryFolder) -> Unit,
    onRestoreFromTrash: (InventoryTarget) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onToggleProtection: (InventoryFolder, Boolean) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onUngroupFolder: (InventoryFolder) -> Unit,
    onMoveToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)?,
    onCopyToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
    onPasteLinkToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
    onEmptyLostAndFoundRequest: () -> Unit,
) {
    val caps = uiState.caps
    val canMutate = uiState.mutationGate.canMutate
    // Share action (enabled for transferable items & user folders; disabled with explanation when blocked)
    InventoryActionSheetShareRow(
        inv = inv,
        target = target,
        caps = caps,
        rlvaAllowsShare = uiState.rlvaAllowsShare,
        onShare = onShare,
        activeWornItemIds = uiState.activeWornItemIds,
    )

    InventoryActionSheetLinkItems(
        caps = caps,
        target = target,
        onFindOriginal = onFindOriginal,
        onFindAllLinks = onFindAllLinks,
        onReplaceLinks = onReplaceLinks,
        onCleanupBrokenLinks = onCleanupBrokenLinks,
    )

    if (caps.canViewProperties && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Status.Info, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_properties"),
            role = Role.Button,
            onClick = { onProperties(target.item) },
        )
    }

    if (target is InventoryTarget.Item && target.item.assetType != InventoryActionLogic.ASSET_LINK_FOLDER && onCopyAssetUuid != null) {
        val resolvedTarget = inv.resolveItem(target.item)
        val copyUuidSubtitle = when {
            caps.canCopyAssetUuid ->
                stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid_subtitle)

            resolvedTarget.isLink ->
                stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_unresolved_link)

            resolvedTarget.assetType == InventoryActionLogic.ASSET_CALLING_CARD ->
                stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_unavailable)

            !resolvedTarget.canOwnerModify || !resolvedTarget.canOwnerCopy || !resolvedTarget.canOwnerTransfer ->
                stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_permissions)

            else ->
                stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid_disabled_unavailable)
        }
        SafeListItem(
            enabled = caps.canCopyAssetUuid,
            headlineContent = {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_action_copy_asset_uuid),
                    color = if (!caps.canCopyAssetUuid) LocalContentColor.current else MaterialTheme.colorScheme.onSurface,
                )
            },
            supportingContent = {
                Text(
                    text = copyUuidSubtitle,
                    color = if (!caps.canCopyAssetUuid) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    tint = if (!caps.canCopyAssetUuid) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_copy_asset_uuid"),
            role = Role.Button,
            onClick = { onCopyAssetUuid(target.item) },
        )
    }

    if (onManageTags != null) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_tags_and_label)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_tags_and_label_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.Tag, contentDescription = null) },
            enabled = !uiState.inventoryLocked && !mutationBusy,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_manage_tags"),
            role = Role.Button,
            onClick = { onManageTags(target) },
        )
    }

    InventoryChangeThumbnailActionRow(
        host = host,
        inv = inv,
        target = target,
        onChangeThumbnail = onChangeThumbnail,
        aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
        rlvaEnabled = uiState.rlvaEnabled,
        rlvaRestrictions = uiState.rlvaRestrictions,
    )

    if (caps.canCopy && target is InventoryTarget.Item) {
        InventoryCopyToFolderActionRow(
            isLibraryItem = inv.isLibraryItem(target.item),
            onClick = { onCopy(target.item) },
        )
    }

    val suitcaseFolderId = uiState.suitcaseFolderId
    if (
        uiState.isOpenSimGrid &&
        suitcaseFolderId != null &&
        target is InventoryTarget.Item &&
        !inv.isLibraryItem(target.item) &&
        !inv.isItemInSuitcase(target.item) &&
        target.item.hasExportPermission
    ) {
        if (caps.canCopy) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_copy_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.Package, contentDescription = null) },
                modifier = Modifier
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_copy_to_suitcase"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onCopyToSuitcase(target.item, suitcaseFolderId) },
            )
        }
        if (caps.canMove) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_move_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_move_to_suitcase"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onMoveToSuitcase(target.item, suitcaseFolderId) },
            )
        }
    }

    val marketplaceFolderId = uiState.marketplaceListingsFolderId
    if (
        uiState.isMarketplaceMerchantEligible &&
        marketplaceFolderId != null &&
        target is InventoryTarget.Item &&
        !inv.isLibraryItem(target.item) &&
        !inv.isItemInMarketplaceListings(target.item) &&
        !target.item.isLink &&
        target.item.canOwnerTransfer
    ) {
        if (caps.canCopy) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_copy_to_marketplace)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.Package, contentDescription = null) },
                modifier = Modifier
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_copy_to_marketplace"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onCopyToMarketplace(target.item, marketplaceFolderId) },
            )
        }
        if (caps.canMove) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_move_to_marketplace)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_move_to_marketplace"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onMoveToMarketplace(target.item, marketplaceFolderId) },
            )
        }
    }

    if (caps.canCreateLink && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_create_link)) },
            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
            modifier = Modifier
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_create_link"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onCreateLink(target.item) },
        )
    }

    InventoryClipboardActionSection(
        host = host,
        inv = inv,
        target = target,
        isConnected = uiState.isConnected,
        mutationBusy = mutationBusy,
        onCopyToClipboard = onCopyToClipboard,
        onPasteIntoFolder = onPasteIntoFolder,
        onPasteLinkIntoFolder = onPasteLinkIntoFolder,
    )

    if (caps.canRestoreFromTrash) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_restore_from_trash)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.RestoreTrash, contentDescription = null) },
            modifier = Modifier
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_restore_from_trash"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onRestoreFromTrash(target) },
        )
    }

    if (caps.canCreateSubfolder) {
        val parentForNew = when (target) {
            is InventoryTarget.Folder -> target.folder.id
            is InventoryTarget.Item -> target.item.parentId
        }
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_new_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
            modifier = Modifier.themedEnabledState(canMutate),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onCreateSubfolder(parentForNew) },
        )
    }

    if (target is InventoryTarget.Folder && caps.canToggleProtection) {
        val protectNext = !caps.isUserProtectedFolder
        SafeListItem(
            headlineContent = {
                Text(
                    stringResource(
                        if (caps.isUserProtectedFolder) {
                            FeatureInventoryR.string.inventory_unprotect_folder
                        } else {
                            FeatureInventoryR.string.inventory_protect_folder
                        },
                    ),
                )
            },
            leadingContent = {
                Icon(
                    imageVector = if (caps.isUserProtectedFolder) {
                        LinkpointIcons.System.Unlocked
                    } else {
                        LinkpointIcons.System.Locked
                    },
                    contentDescription = null,
                )
            },
            modifier = Modifier
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_toggle_protection"),
            enabled = canMutate,
            role = Role.Button,
            onClick = {
                onToggleProtection(target.folder, protectNext)
            },
        )
    }

    if (uiState.itemEligibility?.isRenameEligible ?: caps.canRename) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_rename)) },
            leadingContent = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
            modifier = Modifier.themedEnabledState(canMutate),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onRename(target) },
        )
    }

    if (caps.canMove) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_move_to_folder)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
            modifier = Modifier.themedEnabledState(canMutate),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onMove(target) },
        )
    }

    if (target is InventoryTarget.Folder && caps.canUngroup) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_ungroup_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_ungroup_folder"),
            enabled = canMutate,
            role = Role.Button,
            onClick = {
                onUngroupFolder(target.folder)
            },
        )
    }

    if (otherPaneTarget != null) {
        val destFolder = otherPaneTarget.folder
        val destLabel = otherPaneTarget.displayLabel.ifBlank {
            destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory")) }
        }
        val destFolderName = destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory")) }
        val crossPaneEligibility = InventoryActionLogic.crossPaneEligibilityFor(
            state = inv,
            target = target,
            destFolderId = destFolder.id,
            capabilities = caps,
        )
        if (crossPaneEligibility.canMove && onMoveToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_move_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_move_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onMoveToOtherPane(target, otherPaneTarget)
                },
            )
        }
        if (crossPaneEligibility.canCopy && target is InventoryTarget.Item && onCopyToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_copy_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_copy_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onCopyToOtherPane(target.item, otherPaneTarget)
                },
            )
        }
        if (crossPaneEligibility.canLink && target is InventoryTarget.Item && onPasteLinkToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_link_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_link_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = {
                    onPasteLinkToOtherPane(target.item, otherPaneTarget)
                },
            )
        }
    }

    val destructiveCaps = if (uiState.itemEligibility != null && caps.canMoveToTrash && !uiState.itemEligibility.isTrashEligible) {
        caps.copy(canMoveToTrash = false)
    } else {
        caps
    }
    InventoryActionSheetDestructiveActions(
        caps = destructiveCaps,
        target = target,
        onMoveToTrash = onMoveToTrash,
        onDeletePermanentlyRequest = onDeletePermanentlyRequest,
        onEmptyTrashRequest = onEmptyTrashRequest,
        onEmptyLostAndFoundRequest = onEmptyLostAndFoundRequest,
    )
}
