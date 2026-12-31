package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun InventoryActionSheetShareRow(
    inv: InventoryState,
    target: InventoryTarget,
    caps: InventoryActionCapabilities,
    rlvaAllowsShare: Boolean,
    onShare: (InventoryTarget) -> Unit,
    activeWornItemIds: Set<UUID> = emptySet(),
) {
    val showShareRow = (target is InventoryTarget.Item && !inv.isLibraryItem(target.item)) ||
        caps.canShare ||
        (!rlvaAllowsShare && InventoryActionLogic.capabilitiesFor(inv, target, rlvaAllowsShare = true, activeWornItemIds = activeWornItemIds).canShare)
    if (!showShareRow) return
    val shareSubtitle = when {
        caps.canShare -> stringResource(InventoryR.string.inventory_action_share_subtitle)

        !rlvaAllowsShare -> stringResource(ViewerHostR.string.core_notice_rlva_share_restricted)

        target is InventoryTarget.Item && inv.isItemInTrash(target.item) ->
            stringResource(InventoryR.string.inventory_action_share_disabled_trash)

        target is InventoryTarget.Item && target.item.isLink ->
            stringResource(InventoryR.string.inventory_action_share_disabled_link)

        target is InventoryTarget.Item && !target.item.canOwnerCopy && target.item.id in activeWornItemIds ->
            stringResource(ViewerHostR.string.inventory_share_blocked_worn_no_copy_item)

        else -> stringResource(InventoryR.string.inventory_action_share_disabled_no_transfer)
    }
    SafeListItem(
        enabled = caps.canShare,
        headlineContent = {
            Text(
                text = stringResource(InventoryR.string.inventory_action_share),
                color = if (!caps.canShare) LocalContentColor.current else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            Text(
                text = shareSubtitle,
                color = if (!caps.canShare) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(
                LinkpointIcons.Avatar.AddFriend,
                contentDescription = null,
                tint = if (!caps.canShare) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_share"),
        role = Role.Button,
        onClick = { onShare(target) },
    )
}

@Composable
fun InventoryActionSheetLinkItems(
    caps: InventoryActionCapabilities,
    target: InventoryTarget,
    onFindOriginal: (InventoryItem) -> Unit,
    onFindAllLinks: (InventoryTarget) -> Unit,
    onReplaceLinks: (InventoryItem) -> Unit,
    onCleanupBrokenLinks: () -> Unit,
) {
    if (caps.canFindOriginal && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(UiComponentsR.string.inventory_action_find_original)) },
            supportingContent = { Text(stringResource(InventoryR.string.inventory_action_find_original_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_find_original"),
            role = Role.Button,
            onClick = { onFindOriginal(target.item) },
        )
    }

    if (caps.canFindAllLinks) {
        SafeListItem(
            headlineContent = { Text(stringResource(InventoryR.string.inventory_action_find_all_links)) },
            supportingContent = { Text(stringResource(InventoryR.string.inventory_action_find_all_links_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_find_all_links"),
            role = Role.Button,
            onClick = { onFindAllLinks(target) },
        )
    }

    if (caps.canReplaceLinks && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(InventoryR.string.inventory_action_replace_links)) },
            supportingContent = { Text(stringResource(InventoryR.string.inventory_action_replace_links_subtitle)) },
            leadingContent = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_replace_links"),
            role = Role.Button,
            onClick = { onReplaceLinks(target.item) },
        )
    }

    if (caps.canCleanupBrokenLinks) {
        SafeListItem(
            headlineContent = { Text(stringResource(InventoryR.string.inventory_action_cleanup_broken_links)) },
            supportingContent = { Text(stringResource(InventoryR.string.inventory_action_cleanup_broken_links_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_cleanup_broken_links"),
            role = Role.Button,
            onClick = { onCleanupBrokenLinks() },
        )
    }
}

@Composable
fun InventoryWornWearableActions(
    itemName: String,
    wornEntry: WornWearable,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    onEdit: () -> Unit,
    onTakeOff: () -> Unit,
) {
    val editLabel = stringResource(UiComponentsR.string.social_info_edit)
    val isMandatory = wornEntry.isMandatoryBodyPart
    val canEdit = InventoryActionLogic.canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitSwapBusy,
    )
    val canTakeOff = InventoryActionLogic.canTakeOffWearable(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitSwapBusy,
        isMandatory = isMandatory,
    )
    val stateTokens = rememberThemedControlStateTokens()
    SafeListItem(
        headlineContent = {
            Text(
                text = editLabel,
                color = if (canEdit) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    stateTokens.listRowDisabledTitleColor
                },
            )
        },
        leadingContent = {
            Icon(
                LinkpointIcons.Action.Edit,
                contentDescription = null,
                tint = if (canEdit) {
                    MaterialTheme.colorScheme.primary
                } else {
                    stateTokens.listRowDisabledIconColor
                },
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(editLabel, itemName)
            }
            .testTag("inventory_sheet_edit_wearable"),
        enabled = canEdit,
        role = Role.Button,
        onClick = onEdit,
    )
    SafeListItem(
        headlineContent = {
            Text(
                text = stringResource(InventoryR.string.social_info_take_off),
                color = if (canTakeOff) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    stateTokens.listRowDisabledTitleColor
                },
            )
        },
        supportingContent = if (isMandatory) {
            {
                Text(
                    text = stringResource(InventoryR.string.social_info_required_body_part_cannot_be),
                    color = if (canTakeOff) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        stateTokens.listRowDisabledIconColor
                    },
                )
            }
        } else {
            {
                Text(
                    text = stringResource(InventoryR.string.social_info_remove_from_layer, stringResource(wornEntry.wearableType.labelRes())),
                    color = if (canTakeOff) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        stateTokens.listRowDisabledIconColor
                    },
                )
            }
        },
        leadingContent = {
            Icon(
                LinkpointIcons.Action.RemoveCircle,
                contentDescription = null,
                tint = if (canTakeOff) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    stateTokens.listRowDisabledIconColor
                },
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_takeoff_item"),
        enabled = canTakeOff,
        role = Role.Button,
        onClick = onTakeOff,
    )
}

@Composable
fun InventoryLinkedFolderOutfitActions(
    linkedFolder: InventoryFolder,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
) {
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitSwapBusy,
    )
    SafeListItem(
        enabled = canMutateOutfit,
        headlineContent = { Text(stringResource(InventoryR.string.social_info_wear_add_outfit_items)) },
        supportingContent = { Text(stringResource(InventoryR.string.social_info_attach_wear_clothing_body_parts)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_wear_folder"),
        role = Role.Button,
        onClick = { onWearFolderOutfit(linkedFolder, true) },
    )
    SafeListItem(
        enabled = canMutateOutfit,
        headlineContent = { Text(stringResource(InventoryR.string.social_info_add_to_outfit)) },
        supportingContent = { Text(stringResource(InventoryR.string.social_info_add_to_outfit_desc)) },
        leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_add_folder"),
        role = Role.Button,
        onClick = { onWearFolderOutfit(linkedFolder, false) },
    )
    val removeLinkedFolderLabel = stringResource(InventoryR.string.social_info_remove_from_current_outfit)
    SafeListItem(
        enabled = canMutateOutfit,
        headlineContent = { Text(removeLinkedFolderLabel) },
        supportingContent = { Text(stringResource(InventoryR.string.social_info_remove_from_current_outfit_desc)) },
        leadingContent = { Icon(LinkpointIcons.Action.RemoveCircle, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                    removeLinkedFolderLabel,
                    linkedFolder.name,
                )
            }
            .testTag("inventory_sheet_remove_folder"),
        role = Role.Button,
        onClick = { onRemoveFolderOutfit(linkedFolder) },
    )
}

@Composable
fun InventoryActionFolderCreateRows(
    folderId: UUID,
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit,
    onNewGesture: (UUID) -> Unit = {},
    canCreateMaterial: Boolean = false,
    onNewMaterial: (UUID) -> Unit = {},
    onNewClothes: (UUID) -> Unit,
    onNewBodyParts: (UUID) -> Unit,
    onNewSettings: (UUID) -> Unit = {},
) {
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.social_info_new_notecard_here)) },
        leadingContent = { Icon(LinkpointIcons.Inventory.NoteAdd, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_notecard"),
        role = Role.Button,
        onClick = { onNewNotecard(folderId) },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_script)) },
        leadingContent = { Icon(LinkpointIcons.Inventory.LslScript, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_script"),
        role = Role.Button,
        onClick = { onNewScript(folderId) },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_gesture)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.GestureHand, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_gesture"),
        role = Role.Button,
        onClick = { onNewGesture(folderId) },
    )
    if (canCreateMaterial) {
        SafeListItem(
            headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_material)) },
            leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_new_material"),
            role = Role.Button,
            onClick = { onNewMaterial(folderId) },
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_clothes)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_clothes"),
        role = Role.Button,
        onClick = { onNewClothes(folderId) },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_body_parts)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.Face, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_body_parts"),
        role = Role.Button,
        onClick = { onNewBodyParts(folderId) },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_create_new_settings)) },
        leadingContent = { Icon(LinkpointIcons.World.EnvironmentSun, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_new_settings"),
        role = Role.Button,
        onClick = { onNewSettings(folderId) },
    )
}

@Composable
fun InventoryActionLandmarkRows(
    item: InventoryItem,
    inv: InventoryState,
    favoriteLandmarks: List<InventoryItem>,
    canUseItemActions: Boolean,
    onTeleport: () -> Unit,
    onAbout: () -> Unit,
    onShowOnMap: () -> Unit,
    onCopySlurl: () -> Unit,
    onToggleFavorite: (currentlyPinned: Boolean) -> Unit,
) {
    val isPinned = remember(item, favoriteLandmarks, inv) {
        PlacesUiLogic.isLandmarkPinned(item, favoriteLandmarks, inv)
    }
    val canToggleFavorite = remember(item, inv) {
        PlacesUiLogic.canToggleLandmarkFavorite(item, inv)
    }
    if (canUseItemActions) {
        SafeListItem(
            headlineContent = { Text(stringResource(InventoryR.string.social_info_teleport_to_landmark_2)) },
            leadingContent = { Icon(LinkpointIcons.World.LocationPlace, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_landmark_teleport"),
            role = Role.Button,
            onClick = onTeleport,
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(InventoryR.string.inventory_landmark_about_title)) },
        leadingContent = { Icon(LinkpointIcons.Status.Info, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_landmark_about"),
        role = Role.Button,
        onClick = onAbout,
    )
    SafeListItem(
        headlineContent = { Text(stringResource(UiComponentsR.string.world_places_action_show_on_map)) },
        leadingContent = { Icon(LinkpointIcons.Nav.WorldMap, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_landmark_show_on_map"),
        role = Role.Button,
        onClick = onShowOnMap,
    )
    SafeListItem(
        headlineContent = { Text(stringResource(UiComponentsR.string.world_places_action_copy_slurl)) },
        leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_landmark_copy_slurl"),
        role = Role.Button,
        onClick = onCopySlurl,
    )
    if (canUseItemActions && canToggleFavorite) {
        SafeListItem(
            headlineContent = {
                Text(
                    stringResource(
                        if (isPinned) {
                            InventoryR.string.inventory_landmark_unpin_from_favorites
                        } else {
                            UiComponentsR.string.world_map_bookmark_pin_to_favorites
                        },
                    ),
                )
            },
            leadingContent = {
                Icon(
                    imageVector = LinkpointIcons.Action.Favorite,
                    contentDescription = null,
                    tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_landmark_favorite"),
            role = Role.Button,
            onClick = { onToggleFavorite(isPinned) },
        )
    }
}

@Composable
fun InventoryActionFavoriteWearableRow(
    isFavorited: Boolean,
    enabled: Boolean,
    onToggleFavorite: (currentlyFavorited: Boolean) -> Unit,
) {
    SafeListItem(
        headlineContent = {
            Text(
                stringResource(
                    if (isFavorited) {
                        InventoryR.string.inventory_favorite_wearable_remove
                    } else {
                        InventoryR.string.inventory_favorite_wearable_add
                    },
                ),
            )
        },
        leadingContent = {
            Icon(
                imageVector = LinkpointIcons.Action.Favorite,
                contentDescription = null,
                tint = if (isFavorited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .themedEnabledState(enabled)
            .testTag("inventory_sheet_favorite_wearable"),
        enabled = enabled,
        role = Role.Button,
        onClick = { onToggleFavorite(isFavorited) },
    )
}

@Composable
fun InventoryActionSheetWornBadge(layerLabel: String) {
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = LocalLinkpointLook.current.badgeShape,
        containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.2f),
        borderColor = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(top = 6.dp)
            .testTag("inventory_sheet_worn_badge"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, LocalLinkpointLook.current.badgeShape),
            )
            Text(
                text = stringResource(InventoryR.string.social_info_currently_worn_on_layer, layerLabel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
