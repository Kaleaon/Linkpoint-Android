package app.linkpoint.viewer.ui

import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryFilterSheet(
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    enabled: Boolean,
    hasPersistedLastLogoff: Boolean = true,
    sortSystemFoldersToTop: Boolean = true,
    alwaysSortFoldersByName: Boolean = true,
    emptyFolderVisibility: EmptyFolderVisibility = filterState.emptyFolderVisibility,
    onToggleSortSystemFoldersToTop: (Boolean) -> Unit = {},
    onToggleAlwaysSortFoldersByName: (Boolean) -> Unit = {},
    onSelectEmptyFolderVisibility: (EmptyFolderVisibility) -> Unit = {},
    onSelectAssetFilter: (InventoryAssetFilter) -> Unit,
    onToggleExtraAssetType: (AssetTypeFilterChip) -> Unit,
    onTogglePermissionFilter: (InventoryPermissionFilter) -> Unit,
    onToggleIncludeTrash: (Boolean) -> Unit,
    onToggleDemosOnly: (Boolean) -> Unit,
    onToggleSinceLogoff: (Boolean) -> Unit = {},
    onSelectDateDirection: (InventoryDateDirection) -> Unit = {},
    onHoursAgoChange: (Int) -> Unit = {},
    onDaysAgoChange: (Int) -> Unit = {},
    onSelectLinkFilter: (InventoryLinkFilter) -> Unit = {},
    smartCollections: List<InventorySmartCollection> = emptyList(),
    activeSmartCollectionId: String? = null,
    availableTags: List<String> = emptyList(),
    onToggleSmartCollection: (InventorySmartCollection) -> Unit = {},
    onManageSmartCollection: (InventorySmartCollection) -> Unit = {},
    onRequestSavePreset: (() -> Unit)? = null,
    onSelectTagFilter: (String?) -> Unit = {},
    onSelectColorLabelFilter: (InventoryColorLabel?) -> Unit = {},
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selection = remember(filterState, emptyFolderVisibility, selectedAssetTypes) {
        InventoryChipFilterSelection(
            filterState = filterState.copy(emptyFolderVisibility = emptyFolderVisibility),
            selectedAssetTypes = selectedAssetTypes,
        )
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
    val emptyFolderChipItems = remember {
        listOf(
            EmptyFolderVisibility.HIDE_EMPTY to R.string.inventory_filter_empty_folders_hide_empty,
            EmptyFolderVisibility.SHOW_EMPTY_SYSTEM to R.string.inventory_filter_empty_folders_show_empty_system,
            EmptyFolderVisibility.ALWAYS_SHOW to R.string.inventory_filter_empty_folders_always_show,
        )
    }
    val linkChipItems = remember {
        listOf(
            InventoryLinkFilter.SHOW_LINKS to R.string.inventory_filter_links_show,
            InventoryLinkFilter.HIDE_LINKS to R.string.inventory_filter_links_hide,
            InventoryLinkFilter.ONLY_LINKS to R.string.inventory_filter_links_only,
        )
    }

    val filterSheetTitle = stringResource(UiComponentsR.string.commerce_grid_search_filters)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = filterSheetTitle,
        paneTitleText = filterSheetTitle,
        sheetState = sheetState,
        scrollableBody = true,
        modifier = Modifier.testTag("inventory_filter_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                horizontalArrangement = Arrangement.End,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (onRequestSavePreset != null && activeFilterCount > 0) {
                    ThemedButton(
                        onClick = onRequestSavePreset,
                        enabled = enabled,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filter_sheet_save_preset"),
                    ) {
                        Text(stringResource(R.string.inventory_smart_collection_save_preset_button))
                    }
                }
                ThemedButton(
                    onClick = onReset,
                    enabled = enabled && activeFilterCount > 0,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_sheet_reset"),
                ) {
                    Text(stringResource(SocialR.string.commerce_grid_search_reset_filters))
                }
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_sheet_done"),
                ) {
                    Text(stringResource(WorldToolsR.string.theme_studio_color_picker_done))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            if (smartCollections.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    ThemedSectionTitle(
                        title = stringResource(R.string.inventory_smart_collections_section_title),
                        fillMaxWidth = true,
                    )
                    Text(
                        text = stringResource(R.string.inventory_smart_collections_helper),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    InventorySmartCollectionsStrip(
                        presets = smartCollections,
                        activePresetId = activeSmartCollectionId,
                        enabled = enabled,
                        horizontalPadding = 0.dp,
                        onTogglePreset = onToggleSmartCollection,
                        onManagePreset = onManageSmartCollection,
                    )
                }
                ThemedHorizontalDivider()
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                val cs = MaterialTheme.colorScheme
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_tags_and_labels),
                    fillMaxWidth = true,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                ) {
                    InventoryColorLabel.entries.forEach { label ->
                        val selected = filterState.colorLabelFilter == label
                        val swatch = label.swatchColor(cs)
                        ThemedChip(
                            selected = selected,
                            enabled = enabled,
                            onClick = { onSelectColorLabelFilter(label) },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                        .background(swatch),
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(label.labelRes()),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_color_${label.name.lowercase()}"),
                        )
                    }
                }
                if (availableTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        availableTags.forEach { tag ->
                            val selected = filterState.normalizedTagFilter == tag
                            ThemedChip(
                                selected = selected,
                                enabled = enabled,
                                onClick = { onSelectTagFilter(tag) },
                                label = {
                                    Text(
                                        text = "#$tag",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon = if (selected) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_filter_tag_$tag"),
                            )
                        }
                    }
                }
            }
            ThemedHorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_folder_sorting),
                    fillMaxWidth = true,
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.inventory_filter_system_folders_to_top),
                    summary = stringResource(R.string.inventory_filter_system_folders_to_top_summary),
                    checked = sortSystemFoldersToTop,
                    onCheckedChange = onToggleSortSystemFoldersToTop,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_system_folders_to_top"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.inventory_filter_always_sort_folders_by_name),
                    summary = stringResource(R.string.inventory_filter_always_sort_folders_by_name_summary),
                    checked = alwaysSortFoldersByName,
                    onCheckedChange = onToggleAlwaysSortFoldersByName,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_always_sort_folders_by_name"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_empty_folders),
                    fillMaxWidth = true,
                )
                Text(
                    text = stringResource(R.string.inventory_filter_empty_folders_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                ) {
                    emptyFolderChipItems.forEach { (visibility, labelRes) ->
                        val selected = emptyFolderVisibility == visibility
                        ThemedChip(
                            selected = selected,
                            enabled = enabled,
                            onClick = { onSelectEmptyFolderVisibility(visibility) },
                            label = { Text(stringResource(labelRes)) },
                            leadingIcon = if (selected) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_empty_folders_${visibility.prefValue}"),
                        )
                    }
                }
            }
            ThemedHorizontalDivider()
            val dateFilter = filterState.dateFilter
            val relativeDateEnabled = enabled && !dateFilter.sinceLogoff
            val dateDirectionItems = remember {
                listOf(
                    InventoryDateDirection.NEWER_THAN to R.string.inventory_filter_date_newer_than,
                    InventoryDateDirection.OLDER_THAN to R.string.inventory_filter_date_older_than,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_date),
                    fillMaxWidth = true,
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.inventory_filter_since_logoff),
                    summary = stringResource(
                        if (hasPersistedLastLogoff) {
                            R.string.inventory_filter_since_logoff_summary
                        } else {
                            R.string.inventory_filter_since_logoff_fallback_summary
                        },
                    ),
                    checked = dateFilter.sinceLogoff,
                    onCheckedChange = onToggleSinceLogoff,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_since_logoff"),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                ) {
                    dateDirectionItems.forEach { (direction, labelRes) ->
                        val selected = dateFilter.direction == direction
                        ThemedChip(
                            selected = selected,
                            enabled = relativeDateEnabled,
                            onClick = { onSelectDateDirection(direction) },
                            label = { Text(stringResource(labelRes)) },
                            leadingIcon = if (selected) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_date_${direction.name.lowercase()}"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedTextField(
                        value = if (dateFilter.sanitizedHoursAgo > 0) dateFilter.sanitizedHoursAgo.toString() else "",
                        onValueChange = { raw -> onHoursAgoChange(InventoryDateFilter.parseAgeInput(raw)) },
                        enabled = relativeDateEnabled,
                        singleLine = true,
                        label = { Text(stringResource(R.string.inventory_filter_date_hours)) },
                        placeholder = { Text("0") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filter_date_hours"),
                    )
                    ThemedTextField(
                        value = if (dateFilter.sanitizedDaysAgo > 0) dateFilter.sanitizedDaysAgo.toString() else "",
                        onValueChange = { raw -> onDaysAgoChange(InventoryDateFilter.parseAgeInput(raw)) },
                        enabled = relativeDateEnabled,
                        singleLine = true,
                        label = { Text(stringResource(R.string.inventory_filter_date_days)) },
                        placeholder = { Text("0") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filter_date_days"),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_category),
                    fillMaxWidth = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_more_types),
                    fillMaxWidth = true,
                )
                Text(
                    text = stringResource(R.string.inventory_filter_more_types_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_permissions),
                    fillMaxWidth = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_links),
                    fillMaxWidth = true,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                ) {
                    linkChipItems.forEach { (linkFilter, labelRes) ->
                        val selected = filterState.effectiveLinkFilter == linkFilter
                        ThemedChip(
                            selected = selected,
                            enabled = enabled,
                            onClick = { onSelectLinkFilter(linkFilter) },
                            label = { Text(stringResource(labelRes)) },
                            leadingIcon = if (selected) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_link_${linkFilter.name.lowercase()}"),
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(R.string.inventory_filter_section_scope),
                    fillMaxWidth = true,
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
