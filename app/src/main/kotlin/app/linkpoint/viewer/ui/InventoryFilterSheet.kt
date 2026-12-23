package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.linkpointHeading

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryFilterSheet(
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    enabled: Boolean,
    onSelectAssetFilter: (InventoryAssetFilter) -> Unit,
    onToggleExtraAssetType: (AssetTypeFilterChip) -> Unit,
    onTogglePermissionFilter: (InventoryPermissionFilter) -> Unit,
    onToggleIncludeTrash: (Boolean) -> Unit,
    onToggleDemosOnly: (Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selection = remember(filterState, selectedAssetTypes) {
        InventoryChipFilterSelection(filterState = filterState, selectedAssetTypes = selectedAssetTypes)
    }
    val activeFilterCount = selection.activeFilterCount
    val assetChipItems = remember {
        listOf(
            InventoryAssetFilter.ALL to R.string.social_info_filter_all,
            InventoryAssetFilter.CLOTHING to R.string.inventory_filter_clothing,
            InventoryAssetFilter.OBJECTS to R.string.inventory_filter_objects,
            InventoryAssetFilter.LANDMARKS to R.string.inventory_filter_landmarks,
            InventoryAssetFilter.NOTECARDS to R.string.inventory_filter_notecards,
            InventoryAssetFilter.TEXTURES to R.string.inventory_filter_textures,
            InventoryAssetFilter.ANIMATIONS to R.string.inventory_filter_animations,
            InventoryAssetFilter.SETTINGS to R.string.inventory_filter_settings,
        )
    }
    val extraTypeChips = remember {
        InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.filter {
            it.assetType == InventoryActionLogic.ASSET_GESTURE ||
                it.assetType == InventoryActionLogic.ASSET_SCRIPT ||
                it.assetType == InventoryActionLogic.ASSET_SOUND
        }
    }
    val permChipItems = remember {
        listOf(
            InventoryPermissionFilter.TRANSFERABLE to R.string.inventory_filter_transfer,
            InventoryPermissionFilter.COPYABLE to R.string.inventory_filter_copy,
            InventoryPermissionFilter.MODIFIABLE to R.string.inventory_filter_modify,
        )
    }

    val filterSheetTitle = stringResource(R.string.commerce_grid_search_filters)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = filterSheetTitle,
        sheetState = sheetState,
        delegateHeaderFocus = true,
        modifier = Modifier.testTag("inventory_filter_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val filterHeaderFocusRequester = LocalPanelHeaderFocusRequester.current
                Text(
                    text = filterSheetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (filterHeaderFocusRequester != null) {
                                Modifier.linkpointFocusableHeader(filterHeaderFocusRequester)
                            } else {
                                Modifier.linkpointHeading()
                            },
                        ),
                )
                ThemedButton(
                    onClick = onReset,
                    enabled = enabled && activeFilterCount > 0,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_sheet_reset"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_reset_filters))
                }
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_sheet_done"),
                ) {
                    Text(stringResource(R.string.theme_studio_color_picker_done))
                }
            }
            ThemedHorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_filter_section_category),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing),
                    ) {
                        assetChipItems.forEach { (assetFilter, labelRes) ->
                            val selected = filterState.assetFilter == assetFilter &&
                                (assetFilter != InventoryAssetFilter.ALL || selectedAssetTypes.isEmpty())
                            ThemedChip(
                                selected = selected,
                                enabled = enabled,
                                onClick = { onSelectAssetFilter(assetFilter) },
                                label = { Text(stringResource(labelRes)) },
                                leadingIcon = if (selected && assetFilter != InventoryAssetFilter.ALL) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_filter_${assetFilter.name.lowercase()}"),
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_filter_section_more_types),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.inventory_filter_more_types_helper),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing),
                    ) {
                        extraTypeChips.forEach { chip ->
                            val selected = chip.assetType in selectedAssetTypes
                            ThemedChip(
                                selected = selected,
                                enabled = enabled,
                                onClick = { onToggleExtraAssetType(chip) },
                                label = { Text(stringResource(chip.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = if (selected) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_type_chip_${chip.label.lowercase()}"),
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_filter_section_permissions),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing),
                    ) {
                        permChipItems.forEach { (permFilter, labelRes) ->
                            val selected = permFilter in filterState.permissionFilters
                            ThemedChip(
                                selected = selected,
                                enabled = enabled,
                                onClick = { onTogglePermissionFilter(permFilter) },
                                label = { Text(stringResource(labelRes)) },
                                leadingIcon = if (selected) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_perm_${permFilter.name.lowercase()}"),
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing)) {
                    Text(
                        text = stringResource(R.string.inventory_filter_section_scope),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() },
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.inventory_demo_filter_toggle),
                        checked = filterState.demosOnly,
                        onCheckedChange = onToggleDemosOnly,
                        enabled = enabled && filterState.tab != InventoryTab.LIBRARY,
                        modifier = Modifier.testTag("inventory_filter_demos_only"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.social_info_include_trash),
                        checked = filterState.includeTrash,
                        onCheckedChange = onToggleIncludeTrash,
                        enabled = enabled,
                        modifier = Modifier.testTag("inventory_filter_include_trash"),
                    )
                }
            }
        }
    }
}
