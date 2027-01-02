package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InventoryActionQuickActionsStrip(
    target: InventoryTarget,
    inv: InventoryState,
    uiState: InventoryActionSheetUiState,
    onProperties: (InventoryItem) -> Unit,
    onRename: (InventoryTarget) -> Unit,
    onMove: (InventoryTarget) -> Unit,
    onShare: (InventoryTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val caps = uiState.caps
    val canMutate = uiState.mutationGate.canMutate
    val itemTarget = target as? InventoryTarget.Item
    val showProperties = caps.canViewProperties && itemTarget != null
    val showRename = uiState.itemEligibility?.isRenameEligible ?: caps.canRename
    val showMove = caps.canMove
    val showShare = shouldShowInventoryShareRow(
        inv = inv,
        target = target,
        caps = caps,
        rlvaAllowsShare = uiState.rlvaAllowsShare,
        activeWornItemIds = uiState.activeWornItemIds,
    )

    if (!showProperties && !showRename && !showMove && !showShare) return

    val density = LocalLinkpointDensity.current
    val stripCd = stringResource(FeatureInventoryR.string.inventory_sheet_quick_actions_cd)
    val shareDisabledReason = if (showShare && !caps.canShare) {
        inventoryShareSubtitle(
            inv = inv,
            target = target,
            caps = caps,
            rlvaAllowsShare = uiState.rlvaAllowsShare,
            activeWornItemIds = uiState.activeWornItemIds,
        )
    } else {
        null
    }

    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = density.sectionSpacing,
                vertical = density.compactSpacing,
            )
            .semantics { contentDescription = stripCd }
            .testTag("inventory_sheet_quick_actions"),
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        if (caps.canViewProperties && itemTarget != null) {
            ThemedActionChip(
                onClick = { onProperties(itemTarget.item) },
                label = { Text(stringResource(FeatureInventoryR.string.inventory_action_properties)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Status.Info,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.testTag("inventory_sheet_quick_properties"),
            )
        }
        if (showRename) {
            ThemedActionChip(
                onClick = { onRename(target) },
                enabled = canMutate,
                label = { Text(stringResource(FeatureInventoryR.string.social_info_rename)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.testTag("inventory_sheet_quick_rename"),
            )
        }
        if (showMove) {
            ThemedActionChip(
                onClick = { onMove(target) },
                enabled = canMutate,
                label = { Text(stringResource(FeatureInventoryR.string.inventory_sheet_quick_move)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.FolderImport,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier.testTag("inventory_sheet_quick_move"),
            )
        }
        if (showShare) {
            ThemedActionChip(
                onClick = { onShare(target) },
                enabled = caps.canShare,
                label = { Text(stringResource(FeatureInventoryR.string.inventory_sheet_quick_share)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.AddFriend,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                stateDescription = shareDisabledReason,
                modifier = Modifier.testTag("inventory_sheet_quick_share"),
            )
        }
    }
}
