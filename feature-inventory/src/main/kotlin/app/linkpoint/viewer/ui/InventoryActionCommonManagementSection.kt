package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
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
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit,
    onNewGesture: (UUID) -> Unit,
    onNewMaterial: (UUID) -> Unit,
    onNewClothes: (UUID) -> Unit,
    onNewBodyParts: (UUID) -> Unit,
    onNewSettings: (UUID) -> Unit,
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
    val density = LocalLinkpointDensity.current

    val inventoryClipboard by host.inventoryClipboard.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val activeAgentId = host.session.selfId

    val canEditThumbnail = rememberCanEditInventoryThumbnail(
        host = host,
        inv = inv,
        target = target,
        onChangeThumbnail = onChangeThumbnail,
        aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
        rlvaEnabled = uiState.rlvaEnabled,
        rlvaRestrictions = uiState.rlvaRestrictions,
    )
    val canCopyToClipboard = target is InventoryTarget.Item &&
        InventoryClipboardPolicy.canCopyToClipboard(inv, target.item)
    val folderClipboardProjection = if (target is InventoryTarget.Folder) {
        InventoryClipboardPolicy.project(
            state = inv,
            clipboard = inventoryClipboard,
            targetFolderId = target.folder.id,
            activeGridCacheKey = activeGridCacheKey,
            activeAgentId = activeAgentId,
        )
    } else {
        null
    }
    val canRename = uiState.itemEligibility?.isRenameEligible ?: caps.canRename
    val showShareRow = shouldShowInventoryShareRow(
        inv = inv,
        target = target,
        caps = caps,
        rlvaAllowsShare = uiState.rlvaAllowsShare,
        activeWornItemIds = uiState.activeWornItemIds,
    )

    val suitcaseFolderId = uiState.suitcaseFolderId
    val canUseSuitcase = uiState.isOpenSimGrid &&
        suitcaseFolderId != null &&
        target is InventoryTarget.Item &&
        !inv.isLibraryItem(target.item) &&
        !inv.isItemInSuitcase(target.item) &&
        target.item.hasExportPermission
    val showCopyToSuitcase = canUseSuitcase && caps.canCopy
    val showMoveToSuitcase = canUseSuitcase && caps.canMove

    val marketplaceFolderId = uiState.marketplaceListingsFolderId
    val canUseMarketplace = uiState.isMarketplaceMerchantEligible &&
        marketplaceFolderId != null &&
        target is InventoryTarget.Item &&
        !inv.isLibraryItem(target.item) &&
        !inv.isItemInMarketplaceListings(target.item) &&
        !target.item.isLink &&
        target.item.canOwnerTransfer
    val showCopyToMarketplace = canUseMarketplace && caps.canCopy
    val showMoveToMarketplace = canUseMarketplace && caps.canMove

    val crossPaneEligibility = otherPaneTarget?.let { otherPane ->
        InventoryActionLogic.crossPaneEligibilityFor(
            state = inv,
            target = target,
            destFolderId = otherPane.folder.id,
            capabilities = caps,
        )
    }
    val showMoveToOtherPane = otherPaneTarget != null &&
        crossPaneEligibility?.canMove == true &&
        onMoveToOtherPane != null
    val showCopyToOtherPane = otherPaneTarget != null &&
        crossPaneEligibility?.canCopy == true &&
        target is InventoryTarget.Item &&
        onCopyToOtherPane != null
    val showLinkToOtherPane = otherPaneTarget != null &&
        crossPaneEligibility?.canLink == true &&
        target is InventoryTarget.Item &&
        onPasteLinkToOtherPane != null

    val showCopyAssetUuid = target is InventoryTarget.Item &&
        target.item.assetType != InventoryActionLogic.ASSET_LINK_FOLDER &&
        onCopyAssetUuid != null

    val sectionCounts = InventoryActionSheetDeclutterLogic.computeSectionCounts(
        isFolderTarget = target is InventoryTarget.Folder,
        isItemTarget = target is InventoryTarget.Item,
        canCreateSubfolder = caps.canCreateSubfolder,
        canCreateMaterial = uiState.hasUpdateMaterialCap,
        canViewProperties = caps.canViewProperties,
        showCopyAssetUuid = showCopyAssetUuid,
        canManageTags = onManageTags != null,
        canEditThumbnail = canEditThumbnail,
        canCopyItem = caps.canCopy,
        canCopyToClipboard = canCopyToClipboard,
        canPasteIntoFolder = folderClipboardProjection?.canPaste == true,
        canPasteLinkIntoFolder = folderClipboardProjection?.canPasteAsLink == true,
        canToggleProtection = caps.canToggleProtection,
        canRename = canRename,
        canMove = caps.canMove,
        canUngroupFolder = caps.canUngroup,
        showShareRow = showShareRow,
        canFindOriginal = caps.canFindOriginal,
        canFindAllLinks = caps.canFindAllLinks,
        canReplaceLinks = caps.canReplaceLinks,
        canCleanupBrokenLinks = caps.canCleanupBrokenLinks,
        canCreateLink = caps.canCreateLink,
        showCopyToSuitcase = showCopyToSuitcase,
        showMoveToSuitcase = showMoveToSuitcase,
        showCopyToMarketplace = showCopyToMarketplace,
        showMoveToMarketplace = showMoveToMarketplace,
        showMoveToOtherPane = showMoveToOtherPane,
        showCopyToOtherPane = showCopyToOtherPane,
        showLinkToOtherPane = showLinkToOtherPane,
    )

    var createExpanded by remember(target) {
        mutableStateOf(
            InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(
                InventoryActionSheetDeclutterLogic.SECTION_CREATE,
            ),
        )
    }
    var organizeExpanded by remember(target) {
        mutableStateOf(
            InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(
                InventoryActionSheetDeclutterLogic.SECTION_ORGANIZE,
            ),
        )
    }
    var shareAndLinksExpanded by remember(target) {
        mutableStateOf(
            InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(
                InventoryActionSheetDeclutterLogic.SECTION_SHARE_AND_LINKS,
            ),
        )
    }
    var gridAndDualPaneExpanded by remember(target) {
        mutableStateOf(
            InventoryActionSheetDeclutterLogic.isSectionDefaultExpanded(
                InventoryActionSheetDeclutterLogic.SECTION_GRID_AND_DUAL_PANE,
            ),
        )
    }

    if (sectionCounts.nonEmptyAccordionCount > 0) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = density.sectionSpacing,
                    vertical = density.compactSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (sectionCounts.create > 0 && target is InventoryTarget.Folder) {
                ThemedAccordionSection(
                    title = stringResource(FeatureInventoryR.string.inventory_sheet_section_create),
                    expanded = createExpanded,
                    onToggle = { createExpanded = !createExpanded },
                    icon = LinkpointIcons.Inventory.NoteAdd,
                    count = sectionCounts.create,
                    countBadgeTestTag = "inventory_sheet_accordion_create_count",
                    modifier = Modifier.testTag("inventory_sheet_accordion_create"),
                ) {
                    InventoryActionFolderCreateRows(
                        folderId = target.folder.id,
                        actionsEnabled = canMutate,
                        onNewNotecard = onNewNotecard,
                        onNewScript = onNewScript,
                        onNewGesture = onNewGesture,
                        canCreateMaterial = uiState.hasUpdateMaterialCap,
                        onNewMaterial = onNewMaterial,
                        onNewClothes = onNewClothes,
                        onNewBodyParts = onNewBodyParts,
                        onNewSettings = onNewSettings,
                    )
                }
            }

            if (sectionCounts.organize > 0) {
                ThemedAccordionSection(
                    title = stringResource(FeatureInventoryR.string.inventory_sheet_section_organize),
                    expanded = organizeExpanded,
                    onToggle = { organizeExpanded = !organizeExpanded },
                    icon = LinkpointIcons.Inventory.FolderOpen,
                    count = sectionCounts.organize,
                    countBadgeTestTag = "inventory_sheet_accordion_organize_count",
                    modifier = Modifier.testTag("inventory_sheet_accordion_organize"),
                ) {
                    InventoryActionOrganizeRows(
                        target = target,
                        inv = inv,
                        host = host,
                        uiState = uiState,
                        mutationBusy = mutationBusy,
                        aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
                        canRename = canRename,
                        onProperties = onProperties,
                        onCopyAssetUuid = onCopyAssetUuid,
                        onManageTags = onManageTags,
                        onChangeThumbnail = onChangeThumbnail,
                        onCopy = onCopy,
                        onCopyToClipboard = onCopyToClipboard,
                        onPasteIntoFolder = onPasteIntoFolder,
                        onPasteLinkIntoFolder = onPasteLinkIntoFolder,
                        onCreateSubfolder = onCreateSubfolder,
                        onToggleProtection = onToggleProtection,
                        onRename = onRename,
                        onMove = onMove,
                        onUngroupFolder = onUngroupFolder,
                    )
                }
            }

            if (sectionCounts.shareAndLinks > 0) {
                ThemedAccordionSection(
                    title = stringResource(FeatureInventoryR.string.inventory_sheet_section_share_and_links),
                    expanded = shareAndLinksExpanded,
                    onToggle = { shareAndLinksExpanded = !shareAndLinksExpanded },
                    icon = LinkpointIcons.Action.LinkSlurl,
                    count = sectionCounts.shareAndLinks,
                    countBadgeTestTag = "inventory_sheet_accordion_share_and_links_count",
                    modifier = Modifier.testTag("inventory_sheet_accordion_share_and_links"),
                ) {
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
                    if (caps.canCreateLink && target is InventoryTarget.Item) {
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_create_link)) },
                            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(canMutate)
                                .testTag("inventory_sheet_create_link"),
                            enabled = canMutate,
                            role = Role.Button,
                            onClick = { onCreateLink(target.item) },
                        )
                    }
                }
            }

            if (sectionCounts.gridAndDualPane > 0) {
                ThemedAccordionSection(
                    title = stringResource(FeatureInventoryR.string.inventory_sheet_section_grid_and_dual_pane),
                    expanded = gridAndDualPaneExpanded,
                    onToggle = { gridAndDualPaneExpanded = !gridAndDualPaneExpanded },
                    icon = LinkpointIcons.Inventory.Package,
                    count = sectionCounts.gridAndDualPane,
                    countBadgeTestTag = "inventory_sheet_accordion_grid_and_dual_pane_count",
                    modifier = Modifier.testTag("inventory_sheet_accordion_grid_and_dual_pane"),
                ) {
                    InventoryActionGridAndDualPaneRows(
                        target = target,
                        uiState = uiState,
                        mutationBusy = mutationBusy,
                        suitcaseFolderId = suitcaseFolderId,
                        showCopyToSuitcase = showCopyToSuitcase,
                        showMoveToSuitcase = showMoveToSuitcase,
                        marketplaceFolderId = marketplaceFolderId,
                        showCopyToMarketplace = showCopyToMarketplace,
                        showMoveToMarketplace = showMoveToMarketplace,
                        otherPaneTarget = otherPaneTarget,
                        showMoveToOtherPane = showMoveToOtherPane,
                        showCopyToOtherPane = showCopyToOtherPane,
                        showLinkToOtherPane = showLinkToOtherPane,
                        onCopyToSuitcase = onCopyToSuitcase,
                        onMoveToSuitcase = onMoveToSuitcase,
                        onCopyToMarketplace = onCopyToMarketplace,
                        onMoveToMarketplace = onMoveToMarketplace,
                        onMoveToOtherPane = onMoveToOtherPane,
                        onCopyToOtherPane = onCopyToOtherPane,
                        onPasteLinkToOtherPane = onPasteLinkToOtherPane,
                    )
                }
            }
        }
    }

    val destructiveCaps = if (uiState.itemEligibility != null && caps.canMoveToTrash && !uiState.itemEligibility.isTrashEligible) {
        caps.copy(canMoveToTrash = false)
    } else {
        caps
    }
    val hasBottomSection = caps.canRestoreFromTrash ||
        destructiveCaps.canMoveToTrash ||
        destructiveCaps.canDeletePermanentlyWithConfirm ||
        destructiveCaps.canEmptyTrashWithConfirm ||
        destructiveCaps.canEmptyLostAndFoundWithConfirm ||
        (destructiveCaps.isProtectedSystemFolder && !destructiveCaps.isTrashRootFolder)

    if (hasBottomSection) {
        ThemedHorizontalDivider(
            modifier = Modifier
                .padding(vertical = density.microSpacing)
                .testTag("inventory_sheet_destructive_divider"),
        )
        if (caps.canRestoreFromTrash) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_restore_from_trash)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.RestoreTrash, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_restore_from_trash"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onRestoreFromTrash(target) },
            )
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
}

@Composable
private fun InventoryActionOrganizeRows(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    aisThumbnailSupportedOverride: Boolean?,
    canRename: Boolean,
    onProperties: (InventoryItem) -> Unit,
    onCopyAssetUuid: ((InventoryItem) -> Unit)? = null,
    onManageTags: ((InventoryTarget) -> Unit)?,
    onChangeThumbnail: ((InventoryTarget) -> Unit)?,
    onCopy: (InventoryItem) -> Unit,
    onCopyToClipboard: (InventoryItem) -> Unit,
    onPasteIntoFolder: (InventoryFolder) -> Unit,
    onPasteLinkIntoFolder: (InventoryFolder) -> Unit,
    onCreateSubfolder: (UUID) -> Unit,
    onToggleProtection: (InventoryFolder, Boolean) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onUngroupFolder: (InventoryFolder) -> Unit,
) {
    val caps = uiState.caps
    val canMutate = uiState.mutationGate.canMutate

    if (caps.canViewProperties && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Status.Info, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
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

    if (caps.canCreateSubfolder) {
        val parentForNew = when (target) {
            is InventoryTarget.Folder -> target.folder.id
            is InventoryTarget.Item -> target.item.parentId
        }
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_new_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_new_folder"),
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
                .defaultMinSize(minHeight = 48.dp)
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_toggle_protection"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onToggleProtection(target.folder, protectNext) },
        )
    }

    if (canRename) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_rename)) },
            leadingContent = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_rename"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onRename(target) },
        )
    }

    if (caps.canMove) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_move_to_folder)) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .themedEnabledState(canMutate)
                .testTag("inventory_sheet_move"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onMove(target) },
        )
    }

    if (target is InventoryTarget.Folder && caps.canUngroup) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_ungroup_folder"))) },
            leadingContent = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_ungroup_folder"),
            enabled = canMutate,
            role = Role.Button,
            onClick = { onUngroupFolder(target.folder) },
        )
    }
}

@Composable
private fun InventoryActionGridAndDualPaneRows(
    target: InventoryTarget,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    suitcaseFolderId: UUID?,
    showCopyToSuitcase: Boolean,
    showMoveToSuitcase: Boolean,
    marketplaceFolderId: UUID?,
    showCopyToMarketplace: Boolean,
    showMoveToMarketplace: Boolean,
    otherPaneTarget: InventoryOtherPaneTarget?,
    showMoveToOtherPane: Boolean,
    showCopyToOtherPane: Boolean,
    showLinkToOtherPane: Boolean,
    onCopyToSuitcase: (InventoryItem, UUID) -> Unit,
    onMoveToSuitcase: (InventoryItem, UUID) -> Unit,
    onCopyToMarketplace: (InventoryItem, UUID) -> Unit,
    onMoveToMarketplace: (InventoryItem, UUID) -> Unit,
    onMoveToOtherPane: ((InventoryTarget, InventoryOtherPaneTarget) -> Unit)?,
    onCopyToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
    onPasteLinkToOtherPane: ((InventoryItem, InventoryOtherPaneTarget) -> Unit)?,
) {
    val canMutate = uiState.mutationGate.canMutate

    if (target is InventoryTarget.Item && suitcaseFolderId != null) {
        if (showCopyToSuitcase) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_copy_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.Package, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_copy_to_suitcase"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onCopyToSuitcase(target.item, suitcaseFolderId) },
            )
        }
        if (showMoveToSuitcase) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_move_to_suitcase)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_move_to_suitcase"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onMoveToSuitcase(target.item, suitcaseFolderId) },
            )
        }
    }

    if (target is InventoryTarget.Item && marketplaceFolderId != null) {
        if (showCopyToMarketplace) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_copy_to_marketplace)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.Package, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_copy_to_marketplace"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onCopyToMarketplace(target.item, marketplaceFolderId) },
            )
        }
        if (showMoveToMarketplace) {
            SafeListItem(
                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_move_to_marketplace)) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canMutate)
                    .testTag("inventory_sheet_move_to_marketplace"),
                enabled = canMutate,
                role = Role.Button,
                onClick = { onMoveToMarketplace(target.item, marketplaceFolderId) },
            )
        }
    }

    if (otherPaneTarget != null) {
        val destFolder = otherPaneTarget.folder
        val destLabel = otherPaneTarget.displayLabel.ifBlank {
            destFolder.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory")) }
        }
        val destFolderName = destFolder.name.ifBlank {
            stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory"))
        }
        if (showMoveToOtherPane && onMoveToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_move_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Inventory.FolderImport, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_move_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = { onMoveToOtherPane(target, otherPaneTarget) },
            )
        }
        if (showCopyToOtherPane && target is InventoryTarget.Item && onCopyToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_copy_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_copy_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = { onCopyToOtherPane(target.item, otherPaneTarget) },
            )
        }
        if (showLinkToOtherPane && target is InventoryTarget.Item && onPasteLinkToOtherPane != null) {
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_link_to_pane"), destLabel)) },
                supportingContent = { Text(destFolderName) },
                leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_link_to_other_pane"),
                enabled = !mutationBusy && uiState.isConnected,
                role = Role.Button,
                onClick = { onPasteLinkToOtherPane(target.item, otherPaneTarget) },
            )
        }
    }
}
