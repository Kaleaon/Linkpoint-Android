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
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun InventoryActionClothingBodyPartSection(
    item: InventoryItem,
    resolved: InventoryItem,
    targetId: UUID,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    mutationBusy: Boolean,
    onDismiss: () -> Unit,
    onToggleWearableFavorite: (InventoryItem, Boolean) -> Unit,
) {
    val wornEntry = InventoryActionLogic.findWornWearable(inv, item, uiState.wornWearables)
    val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
    if (uiState.itemEligibility?.isWearEligible == true) {
        SafeListItem(
            enabled = uiState.canMutateOutfit,
            headlineContent = {
                Text(
                    if (wt != null) {
                        stringResource(FeatureInventoryR.string.social_info_wear_replace_slot, stringResource(wt.labelRes()))
                    } else {
                        stringResource(FeatureInventoryR.string.social_info_wear)
                    },
                )
            },
            supportingContent = wt?.let { slot ->
                { Text(stringResource(FeatureInventoryR.string.social_info_updates_wearable_layer_outfit, stringResource(slot.labelRes()))) }
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Avatar.Outfit,
                    contentDescription = null,
                    tint = if (!uiState.canMutateOutfit) {
                        LocalContentColor.current
                    } else if (wt != null && wt.allowsMultipleLayers) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_wear_item"),
            role = Role.Button,
            onClick = {
                onDismiss()
                val isLibraryItem = inv.isLibraryItem(resolved)
                uiState.routeOutfitOutcome(uiState.itemActionController.wearItem(item, replace = true, isBusy = mutationBusy)) { ok ->
                    formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("world_drop_wearing_item"), item.name)
                }
            },
        )
        if (wt == null || wt.isStackable) {
            SafeListItem(
                enabled = uiState.canMutateOutfit,
                headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_add_layer)) },
                supportingContent = wt?.let { slot ->
                    { Text(stringResource(FeatureInventoryR.string.social_info_wear_on_top_of_layers, stringResource(slot.labelRes()))) }
                },
                leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sheet_add_layer"),
                role = Role.Button,
                onClick = {
                    onDismiss()
                    val isLibraryItem = inv.isLibraryItem(resolved)
                    uiState.routeOutfitOutcome(uiState.itemActionController.wearItem(item, replace = false, isBusy = mutationBusy)) { ok ->
                        formatInventorySheetDetail(uiState.sheetCtx, ok.detail, isLibraryItem, ViewerResourceBridge.stringResByName("social_info_notice_added_item"), item.name)
                    }
                },
            )
        }
    }
    if (wornEntry != null) {
        val takeOffFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_takeoff_failed"), LocaleFormatters.isolateBidi(item.name))
        InventoryWornWearableActions(
            itemName = item.name,
            wornEntry = wornEntry,
            isConnected = uiState.isConnected,
            isOutfitSwapBusy = uiState.isOutfitSwapBusy,
            onEdit = {
                onDismiss()
                host.requestWearableEdit(wornEntry.wearableType, wornEntry.itemId)
            },
            onTakeOff = {
                onDismiss()
                uiState.routeOutfitOutcome(host.session.takeOffWearableItemResult(wornEntry.itemId), takeOffFailedMsg) {
                    "Took off ${item.name}."
                }
            },
        )
    }
    if (uiState.caps.canUseItemActions) {
        val isFavorited = resolved.id in uiState.favoriteWearablesSnapshot.favoriteTargetIds ||
            targetId in uiState.favoriteWearablesSnapshot.favoriteTargetIds
        if (isFavorited || inv.canCreateLinkTo(resolved)) {
            InventoryActionFavoriteWearableRow(
                isFavorited = isFavorited,
                enabled = uiState.isConnected && !mutationBusy,
                onToggleFavorite = { currentlyFavorited ->
                    onToggleWearableFavorite(resolved, currentlyFavorited)
                },
            )
        }
    }
}
