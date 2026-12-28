package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Face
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import java.util.UUID

@Composable
internal fun InventoryActionSheetShareRow(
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
        caps.canShare -> stringResource(R.string.inventory_action_share_subtitle)

        !rlvaAllowsShare -> stringResource(R.string.core_notice_rlva_share_restricted)

        target is InventoryTarget.Item && inv.isItemInTrash(target.item) ->
            stringResource(R.string.inventory_action_share_disabled_trash)

        target is InventoryTarget.Item && target.item.isLink ->
            stringResource(R.string.inventory_action_share_disabled_link)

        target is InventoryTarget.Item && !target.item.canOwnerCopy && target.item.id in activeWornItemIds ->
            stringResource(R.string.inventory_share_blocked_worn_no_copy_item)

        else -> stringResource(R.string.inventory_action_share_disabled_no_transfer)
    }
    SafeListItem(
        enabled = caps.canShare,
        headlineContent = {
            Text(
                text = stringResource(R.string.inventory_action_share),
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
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(enabled = caps.canShare, role = Role.Button) { onShare(target) }
            .testTag("inventory_sheet_share"),
    )
}

@Composable
internal fun InventoryActionSheetLinkItems(
    caps: InventoryActionCapabilities,
    target: InventoryTarget,
    onFindOriginal: (InventoryItem) -> Unit,
    onFindAllLinks: (InventoryTarget) -> Unit,
    onReplaceLinks: (InventoryItem) -> Unit,
    onCleanupBrokenLinks: () -> Unit,
) {
    if (caps.canFindOriginal && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(R.string.inventory_action_find_original)) },
            supportingContent = { Text(stringResource(R.string.inventory_action_find_original_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onFindOriginal(target.item) }
                .testTag("inventory_sheet_find_original"),
        )
    }

    if (caps.canFindAllLinks) {
        SafeListItem(
            headlineContent = { Text(stringResource(R.string.inventory_action_find_all_links)) },
            supportingContent = { Text(stringResource(R.string.inventory_action_find_all_links_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onFindAllLinks(target) }
                .testTag("inventory_sheet_find_all_links"),
        )
    }

    if (caps.canReplaceLinks && target is InventoryTarget.Item) {
        SafeListItem(
            headlineContent = { Text(stringResource(R.string.inventory_action_replace_links)) },
            supportingContent = { Text(stringResource(R.string.inventory_action_replace_links_subtitle)) },
            leadingContent = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onReplaceLinks(target.item) }
                .testTag("inventory_sheet_replace_links"),
        )
    }

    if (caps.canCleanupBrokenLinks) {
        SafeListItem(
            headlineContent = { Text(stringResource(R.string.inventory_action_cleanup_broken_links)) },
            supportingContent = { Text(stringResource(R.string.inventory_action_cleanup_broken_links_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onCleanupBrokenLinks() }
                .testTag("inventory_sheet_cleanup_broken_links"),
        )
    }
}

@Composable
internal fun InventoryWornWearableActions(
    itemName: String,
    wornEntry: WornWearable,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    onEdit: () -> Unit,
    onTakeOff: () -> Unit,
) {
    val editLabel = stringResource(R.string.social_info_edit)
    val isMandatory = wornEntry.isMandatoryBodyPart
    val canTakeOff = InventoryActionLogic.canTakeOffWearable(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitSwapBusy,
        isMandatory = isMandatory,
    )
    SafeListItem(
        headlineContent = { Text(editLabel) },
        leadingContent = {
            Icon(
                LinkpointIcons.Action.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(editLabel, itemName)
            }
            .audioClickable(role = Role.Button, onClick = onEdit)
            .testTag("inventory_sheet_edit_wearable"),
    )
    val stateTokens = rememberThemedControlStateTokens()
    SafeListItem(
        headlineContent = {
            Text(
                text = stringResource(R.string.social_info_take_off),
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
                    text = stringResource(R.string.social_info_required_body_part_cannot_be),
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
                    text = stringResource(R.string.social_info_remove_from_layer, stringResource(wornEntry.wearableType.labelRes())),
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
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(enabled = canTakeOff, role = Role.Button, onClick = onTakeOff)
            .testTag("inventory_sheet_takeoff_item"),
    )
}

@Composable
internal fun InventoryLinkedFolderOutfitActions(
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
        headlineContent = { Text(stringResource(R.string.social_info_wear_add_outfit_items)) },
        supportingContent = { Text(stringResource(R.string.social_info_attach_wear_clothing_body_parts)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(enabled = canMutateOutfit, role = Role.Button) { onWearFolderOutfit(linkedFolder, true) }
            .testTag("inventory_sheet_wear_folder"),
    )
    SafeListItem(
        enabled = canMutateOutfit,
        headlineContent = { Text(stringResource(R.string.social_info_add_to_outfit)) },
        supportingContent = { Text(stringResource(R.string.social_info_add_to_outfit_desc)) },
        leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(enabled = canMutateOutfit, role = Role.Button) { onWearFolderOutfit(linkedFolder, false) }
            .testTag("inventory_sheet_add_folder"),
    )
    val removeLinkedFolderLabel = stringResource(R.string.social_info_remove_from_current_outfit)
    SafeListItem(
        enabled = canMutateOutfit,
        headlineContent = { Text(removeLinkedFolderLabel) },
        supportingContent = { Text(stringResource(R.string.social_info_remove_from_current_outfit_desc)) },
        leadingContent = { Icon(LinkpointIcons.Action.RemoveCircle, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                    removeLinkedFolderLabel,
                    linkedFolder.name,
                )
            }
            .audioClickable(enabled = canMutateOutfit, role = Role.Button) { onRemoveFolderOutfit(linkedFolder) }
            .testTag("inventory_sheet_remove_folder"),
    )
}

@Composable
internal fun InventoryActionFolderCreateRows(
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
        headlineContent = { Text(stringResource(R.string.social_info_new_notecard_here)) },
        leadingContent = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewNotecard(folderId) }
            .testTag("inventory_sheet_new_notecard"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_create_new_script)) },
        leadingContent = { Icon(LinkpointIcons.Inventory.LslScript, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewScript(folderId) }
            .testTag("inventory_sheet_new_script"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_create_new_gesture)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.GestureHand, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewGesture(folderId) }
            .testTag("inventory_sheet_new_gesture"),
    )
    if (canCreateMaterial) {
        SafeListItem(
            headlineContent = { Text(stringResource(R.string.inventory_create_new_material)) },
            leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onNewMaterial(folderId) }
                .testTag("inventory_sheet_new_material"),
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_create_new_clothes)) },
        leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewClothes(folderId) }
            .testTag("inventory_sheet_new_clothes"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_create_new_body_parts)) },
        leadingContent = { Icon(Icons.Filled.Face, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewBodyParts(folderId) }
            .testTag("inventory_sheet_new_body_parts"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_create_new_settings)) },
        leadingContent = { Icon(LinkpointIcons.World.EnvironmentSun, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button) { onNewSettings(folderId) }
            .testTag("inventory_sheet_new_settings"),
    )
}

@Composable
internal fun InventoryActionLandmarkRows(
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
            headlineContent = { Text(stringResource(R.string.social_info_teleport_to_landmark_2)) },
            leadingContent = { Icon(LinkpointIcons.World.LocationPlace, contentDescription = null) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button, onClick = onTeleport)
                .testTag("inventory_sheet_landmark_teleport"),
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.inventory_landmark_about_title)) },
        leadingContent = { Icon(LinkpointIcons.Status.Info, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button, onClick = onAbout)
            .testTag("inventory_sheet_landmark_about"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.world_places_action_show_on_map)) },
        leadingContent = { Icon(LinkpointIcons.Nav.WorldMap, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button, onClick = onShowOnMap)
            .testTag("inventory_sheet_landmark_show_on_map"),
    )
    SafeListItem(
        headlineContent = { Text(stringResource(R.string.world_places_action_copy_slurl)) },
        leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button, onClick = onCopySlurl)
            .testTag("inventory_sheet_landmark_copy_slurl"),
    )
    if (canUseItemActions && canToggleFavorite) {
        SafeListItem(
            headlineContent = {
                Text(
                    stringResource(
                        if (isPinned) {
                            R.string.inventory_landmark_unpin_from_favorites
                        } else {
                            R.string.world_map_bookmark_pin_to_favorites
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
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .audioClickable(role = Role.Button) { onToggleFavorite(isPinned) }
                .testTag("inventory_sheet_landmark_favorite"),
        )
    }
}

@Composable
internal fun InventoryActionFavoriteWearableRow(
    isFavorited: Boolean,
    enabled: Boolean,
    onToggleFavorite: (currentlyFavorited: Boolean) -> Unit,
) {
    SafeListItem(
        headlineContent = {
            Text(
                stringResource(
                    if (isFavorited) {
                        R.string.inventory_favorite_wearable_remove
                    } else {
                        R.string.inventory_favorite_wearable_add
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
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .themedEnabledState(enabled)
            .audioClickable(enabled = enabled, role = Role.Button) { onToggleFavorite(isFavorited) }
            .testTag("inventory_sheet_favorite_wearable"),
    )
}

@Composable
internal fun InventoryActionSheetWornBadge(layerLabel: String) {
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
                text = stringResource(R.string.social_info_currently_worn_on_layer, layerLabel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
