package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import java.util.UUID

/**
 * Payload emitted when the user confirms a bulk permission update in [InventoryBulkPermissionsSheet].
 */
internal data class BulkPermissionsApplyRequest(
    val itemIds: List<UUID>,
    val nextOwnerMask: Long,
    val groupMask: Long,
    val everyoneMask: Long,
    val groupEditableBits: Long = InventoryPermissions.PERM_COPY,
    val everyoneEditableBits: Long = InventoryPermissions.PERM_COPY,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryBulkPermissionsSheet(
    resolution: BulkPermissionsResolution,
    loadingSubtrees: Boolean,
    subtreeLoadError: String?,
    applying: Boolean,
    applyProgress: Pair<Int, Int>?,
    onRetrySubtreeLoad: (() -> Unit)? = null,
    onApply: (BulkPermissionsApplyRequest) -> Unit,
    onCancelApply: () -> Unit,
    onDismiss: () -> Unit,
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    var selectedCategories by remember { mutableStateOf<Set<BulkPermissionAssetCategory>>(emptySet()) }
    var nextOwnerMask by remember {
        mutableLongStateOf(InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY)
    }
    var groupMask by remember { mutableLongStateOf(0L) }
    var everyoneMask by remember { mutableLongStateOf(0L) }

    val matchedItems = remember(resolution.editableItems, selectedCategories) {
        InventoryActionLogic.filterBulkPermissionItems(
            items = resolution.editableItems,
            selectedCategories = selectedCategories,
        )
    }
    val hasValidNextOwner =
        (nextOwnerMask and (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER)) != 0L
    val controlsInteractive = !loadingSubtrees && !applying
    val canApply = mutationGate.canMutate &&
        controlsInteractive &&
        subtreeLoadError == null &&
        !resolution.hasUnloadedSubtree &&
        matchedItems.isNotEmpty() &&
        hasValidNextOwner

    val latestApplying by rememberUpdatedState(applying)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !(targetValue == SheetValue.Hidden && latestApplying)
        },
    )

    val totalFoundCount = resolution.editableItems.size + resolution.skippedReadOnlyCount
    val folderSummaryPart = if (resolution.selectedFolderCount > 0) {
        pluralStringResource(
            R.plurals.inventory_bulk_permissions_folders_count,
            resolution.selectedFolderCount,
            resolution.selectedFolderCount,
        )
    } else {
        null
    }
    val itemsFoundPart = pluralStringResource(
        R.plurals.inventory_bulk_permissions_items_found,
        totalFoundCount,
        totalFoundCount,
    )
    val skippedPart = if (resolution.skippedReadOnlyCount > 0) {
        pluralStringResource(
            R.plurals.inventory_bulk_permissions_readonly_skipped,
            resolution.skippedReadOnlyCount,
            resolution.skippedReadOnlyCount,
        )
    } else {
        null
    }
    val filteredPart = if (selectedCategories.isNotEmpty()) {
        pluralStringResource(
            R.plurals.inventory_bulk_permissions_items_matched,
            matchedItems.size,
            matchedItems.size,
        )
    } else {
        null
    }
    val primarySummary = if (folderSummaryPart != null) {
        "$folderSummaryPart, $itemsFoundPart"
    } else {
        itemsFoundPart
    }
    val summaryText = listOfNotNull(primarySummary, skippedPart, filteredPart).joinToString(" · ")

    ThemedBottomSheet(
        onDismissRequest = { if (!applying) onDismiss() },
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.inventory_bulk_permissions_title),
        canDismiss = !applying,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("inventory_bulk_permissions_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val densityTokens = LocalLinkpointLook.current.densityTokens
        val compactGap = (densityTokens.listSpacing / 2).coerceAtMost(4.dp)
        Column(modifier = Modifier.fillMaxWidth()) {
            // Sheet Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding)
                    .padding(top = 4.dp, bottom = LocalLinkpointDensity.current.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.inventory_bulk_permissions_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("inventory_bulk_permissions_summary"),
                )
            }

            // Scrollable Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                if (loadingSubtrees) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 16.dp,
                        label = stringResource(R.string.inventory_bulk_permissions_loading_subfolders),
                        modifier = Modifier.testTag("inventory_bulk_permissions_loading"),
                    )
                }

                if (!mutationGate.isConnected || (!applying && mutationGate.isBusy)) {
                    InventoryMutationGateNotice(gateState = mutationGate)
                }

                if (subtreeLoadError != null) {
                    ThemedSurface(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        useDefaultBorder = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inventory_bulk_permissions_subtree_error"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = subtreeLoadError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            if (onRetrySubtreeLoad != null) {
                                ThemedButton(
                                    onClick = onRetrySubtreeLoad,
                                    enabled = mutationGate.isConnected && !loadingSubtrees && !applying,
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("inventory_bulk_permissions_retry"),
                                ) {
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }
                }

                // Asset Types Filter Chips
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_bulk_permissions_asset_types),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        val allSelected = selectedCategories.isEmpty()
                        ThemedChip(
                            selected = allSelected,
                            enabled = controlsInteractive,
                            onClick = { selectedCategories = emptySet() },
                            leadingIcon = if (allSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(stringResource(R.string.inventory_bulk_permissions_asset_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_perms_chip_all"),
                        )
                        BulkPermissionAssetCategory.entries.forEach { category ->
                            val isSelected = category in selectedCategories
                            ThemedChip(
                                selected = isSelected,
                                enabled = controlsInteractive,
                                onClick = {
                                    selectedCategories = if (isSelected) {
                                        selectedCategories - category
                                    } else {
                                        selectedCategories + category
                                    }
                                },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = LinkpointIcons.Status.Confirm,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                label = { Text(stringResource(category.labelResId)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_bulk_perms_chip_${category.name.lowercase()}"),
                            )
                        }
                    }
                }

                ThemedHorizontalDivider()

                // Next Owner Section
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_bulk_permissions_next_owner),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_properties_perm_copy),
                        checked = (nextOwnerMask and InventoryPermissions.PERM_COPY) != 0L,
                        enabled = controlsInteractive,
                        onCheckedChange = { checked ->
                            nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                                currentMask = nextOwnerMask,
                                allowedMask = InventoryPermissions.PERM_CMT,
                                bit = InventoryPermissions.PERM_COPY,
                                enabled = checked,
                            )
                        },
                        modifier = Modifier.testTag("inventory_bulk_perms_next_copy"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_properties_perm_modify),
                        checked = (nextOwnerMask and InventoryPermissions.PERM_MODIFY) != 0L,
                        enabled = controlsInteractive,
                        onCheckedChange = { checked ->
                            nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                                currentMask = nextOwnerMask,
                                allowedMask = InventoryPermissions.PERM_CMT,
                                bit = InventoryPermissions.PERM_MODIFY,
                                enabled = checked,
                            )
                        },
                        modifier = Modifier.testTag("inventory_bulk_perms_next_modify"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_properties_perm_transfer),
                        checked = (nextOwnerMask and InventoryPermissions.PERM_TRANSFER) != 0L,
                        enabled = controlsInteractive,
                        onCheckedChange = { checked ->
                            nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                                currentMask = nextOwnerMask,
                                allowedMask = InventoryPermissions.PERM_CMT,
                                bit = InventoryPermissions.PERM_TRANSFER,
                                enabled = checked,
                            )
                        },
                        modifier = Modifier.testTag("inventory_bulk_perms_next_transfer"),
                    )
                    Text(
                        text = stringResource(R.string.inventory_bulk_permissions_copy_or_transfer_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }

                ThemedHorizontalDivider()

                // Group & Everyone Section
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_bulk_permissions_group_everyone),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_bulk_permissions_share_with_group),
                        checked = (groupMask and InventoryPermissions.PERM_COPY) != 0L,
                        enabled = controlsInteractive,
                        onCheckedChange = { checked ->
                            groupMask = if (checked) {
                                groupMask or InventoryPermissions.PERM_COPY
                            } else {
                                groupMask and InventoryPermissions.PERM_COPY.inv()
                            }
                        },
                        modifier = Modifier.testTag("inventory_bulk_perms_group_copy"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_bulk_permissions_everyone_copy),
                        checked = (everyoneMask and InventoryPermissions.PERM_COPY) != 0L,
                        enabled = controlsInteractive,
                        onCheckedChange = { checked ->
                            everyoneMask = if (checked) {
                                everyoneMask or InventoryPermissions.PERM_COPY
                            } else {
                                everyoneMask and InventoryPermissions.PERM_COPY.inv()
                            }
                        },
                        modifier = Modifier.testTag("inventory_bulk_perms_everyone_copy"),
                    )
                }

                if (applying && applyProgress != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inventory_bulk_permissions_progress"),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        val (done, total) = applyProgress
                        Text(
                            text = stringResource(
                                R.string.inventory_bulk_permissions_progress,
                                done,
                                total,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (total > 0) {
                            ThemedLinearProgressIndicator(
                                progress = { (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            ThemedLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.itemSpacing))
            }

            // Pinned Footer Bar
            ThemedHorizontalDivider()
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = {
                        if (applying) {
                            onCancelApply()
                        } else {
                            onDismiss()
                        }
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_bulk_permissions_cancel"),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                val applyLabel = if (matchedItems.isEmpty()) {
                    stringResource(R.string.inventory_bulk_permissions_apply_none)
                } else {
                    pluralStringResource(
                        R.plurals.inventory_bulk_permissions_apply,
                        matchedItems.size,
                        matchedItems.size,
                    )
                }
                ThemedButton(
                    onClick = {
                        if (!canApply) return@ThemedButton
                        onApply(
                            BulkPermissionsApplyRequest(
                                itemIds = matchedItems.map { it.id },
                                nextOwnerMask = nextOwnerMask,
                                groupMask = groupMask,
                                everyoneMask = everyoneMask,
                                groupEditableBits = InventoryPermissions.PERM_COPY,
                                everyoneEditableBits = InventoryPermissions.PERM_COPY,
                            ),
                        )
                    },
                    enabled = canApply,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_bulk_permissions_apply"),
                ) {
                    Text(applyLabel)
                }
            }
        }
    }
}
