package app.linkpoint.viewer.ui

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import java.util.Locale
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryFilterSheet(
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
            InventoryAssetFilter.ALL to FeatureInventoryR.string.social_info_filter_all,
            InventoryAssetFilter.CLOTHING to FeatureInventoryR.string.inventory_filter_clothing,
            InventoryAssetFilter.OBJECTS to FeatureInventoryR.string.inventory_filter_objects,
            InventoryAssetFilter.LANDMARKS to FeatureInventoryR.string.inventory_filter_landmarks,
            InventoryAssetFilter.NOTECARDS to FeatureInventoryR.string.inventory_filter_notecards,
            InventoryAssetFilter.TEXTURES to FeatureInventoryR.string.inventory_filter_textures,
            InventoryAssetFilter.ANIMATIONS to FeatureInventoryR.string.inventory_filter_animations,
            InventoryAssetFilter.SETTINGS to FeatureInventoryR.string.inventory_filter_settings,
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
            InventoryPermissionFilter.TRANSFERABLE to FeatureInventoryR.string.inventory_filter_transfer,
            InventoryPermissionFilter.COPYABLE to FeatureInventoryR.string.inventory_filter_copy,
            InventoryPermissionFilter.MODIFIABLE to FeatureInventoryR.string.inventory_filter_modify,
        )
    }
    val emptyFolderChipItems = remember {
        listOf(
            EmptyFolderVisibility.HIDE_EMPTY to FeatureInventoryR.string.inventory_filter_empty_folders_hide_empty,
            EmptyFolderVisibility.SHOW_EMPTY_SYSTEM to FeatureInventoryR.string.inventory_filter_empty_folders_show_empty_system,
            EmptyFolderVisibility.ALWAYS_SHOW to FeatureInventoryR.string.inventory_filter_empty_folders_always_show,
        )
    }
    val linkChipItems = remember {
        listOf(
            InventoryLinkFilter.SHOW_LINKS to FeatureInventoryR.string.inventory_filter_links_show,
            InventoryLinkFilter.HIDE_LINKS to FeatureInventoryR.string.inventory_filter_links_hide,
            InventoryLinkFilter.ONLY_LINKS to FeatureInventoryR.string.inventory_filter_links_only,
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
                        Text(stringResource(FeatureInventoryR.string.inventory_smart_collection_save_preset_button))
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
                    Text(stringResource(FeatureInventoryR.string.commerce_grid_search_reset_filters))
                }
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filter_sheet_done"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.theme_studio_color_picker_done))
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
                        title = stringResource(FeatureInventoryR.string.inventory_smart_collections_section_title),
                        fillMaxWidth = true,
                    )
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_smart_collections_helper),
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
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_tags_and_labels),
                    fillMaxWidth = true,
                )
                ThemedSingleSelectChipGroup(
                    options = InventoryColorLabel.entries,
                    isSelected = { label -> filterState.colorLabelFilter == label },
                    onSelect = onSelectColorLabelFilter,
                    enabled = enabled,
                    optionLeadingIcon = { label, _ ->
                        {
                            val swatch = label.swatchColor(cs)
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                    .background(swatch),
                            )
                        }
                    },
                    optionLabel = { label ->
                        Text(
                            text = stringResource(label.labelRes()),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    optionModifier = { label ->
                        Modifier.testTag("inventory_filter_color_${label.name.lowercase(Locale.ROOT)}")
                    },
                    modifier = Modifier.testTag("inventory_filter_color_group"),
                )
                if (availableTags.isNotEmpty()) {
                    ThemedSingleSelectChipGroup(
                        options = availableTags,
                        isSelected = { tag -> filterState.normalizedTagFilter == tag },
                        onSelect = onSelectTagFilter,
                        enabled = enabled,
                        optionLabel = { tag ->
                            Text(
                                text = "#$tag",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        optionLeadingIcon = { _, selected ->
                            if (selected) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            }
                        },
                        optionModifier = { tag -> Modifier.testTag("inventory_filter_tag_$tag") },
                        modifier = Modifier.testTag("inventory_filter_tag_group"),
                    )
                }
            }
            ThemedHorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_folder_sorting),
                    fillMaxWidth = true,
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_system_folders_to_top),
                    summary = stringResource(FeatureInventoryR.string.inventory_filter_system_folders_to_top_summary),
                    checked = sortSystemFoldersToTop,
                    onCheckedChange = onToggleSortSystemFoldersToTop,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_system_folders_to_top"),
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_always_sort_folders_by_name),
                    summary = stringResource(FeatureInventoryR.string.inventory_filter_always_sort_folders_by_name_summary),
                    checked = alwaysSortFoldersByName,
                    onCheckedChange = onToggleAlwaysSortFoldersByName,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_always_sort_folders_by_name"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_empty_folders),
                    fillMaxWidth = true,
                )
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_filter_empty_folders_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedSingleSelectChipGroup(
                    options = emptyFolderChipItems,
                    isSelected = { (visibility, _) -> emptyFolderVisibility == visibility },
                    onSelect = { (visibility, _) -> onSelectEmptyFolderVisibility(visibility) },
                    enabled = enabled,
                    optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
                    optionLeadingIcon = { _, selected ->
                        if (selected) {
                            { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        }
                    },
                    optionModifier = { (visibility, _) ->
                        Modifier.testTag("inventory_filter_empty_folders_${visibility.prefValue}")
                    },
                    modifier = Modifier.testTag("inventory_filter_empty_folders_group"),
                )
            }
            ThemedHorizontalDivider()
            val dateFilter = filterState.dateFilter
            val relativeDateEnabled = enabled && !dateFilter.sinceLogoff
            val dateDirectionItems = remember {
                listOf(
                    InventoryDateDirection.NEWER_THAN to FeatureInventoryR.string.inventory_filter_date_newer_than,
                    InventoryDateDirection.OLDER_THAN to FeatureInventoryR.string.inventory_filter_date_older_than,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_date),
                    fillMaxWidth = true,
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_since_logoff),
                    summary = stringResource(
                        if (hasPersistedLastLogoff) {
                            FeatureInventoryR.string.inventory_filter_since_logoff_summary
                        } else {
                            FeatureInventoryR.string.inventory_filter_since_logoff_fallback_summary
                        },
                    ),
                    checked = dateFilter.sinceLogoff,
                    onCheckedChange = onToggleSinceLogoff,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_since_logoff"),
                )
                ThemedSingleSelectChipGroup(
                    options = dateDirectionItems,
                    isSelected = { (direction, _) -> dateFilter.direction == direction },
                    onSelect = { (direction, _) -> onSelectDateDirection(direction) },
                    enabled = relativeDateEnabled,
                    optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
                    optionLeadingIcon = { _, selected ->
                        if (selected) {
                            { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        }
                    },
                    optionModifier = { (direction, _) ->
                        Modifier.testTag("inventory_filter_date_${direction.name.lowercase(Locale.ROOT)}")
                    },
                    modifier = Modifier.testTag("inventory_filter_date_direction_group"),
                )
                val dateFieldSlots = remember { listOf(0, 1) }
                AdaptiveTwoColumnGrid(
                    items = dateFieldSlots,
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { fieldIndex, itemModifier ->
                    if (fieldIndex == 0) {
                        ThemedTextField(
                            value = if (dateFilter.sanitizedHoursAgo > 0) dateFilter.sanitizedHoursAgo.toString() else "",
                            onValueChange = { raw -> onHoursAgoChange(InventoryDateFilter.parseAgeInput(raw)) },
                            enabled = relativeDateEnabled,
                            singleLine = true,
                            label = { Text(stringResource(FeatureInventoryR.string.inventory_filter_date_hours)) },
                            placeholder = { Text("0") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_date_hours"),
                        )
                    } else {
                        ThemedTextField(
                            value = if (dateFilter.sanitizedDaysAgo > 0) dateFilter.sanitizedDaysAgo.toString() else "",
                            onValueChange = { raw -> onDaysAgoChange(InventoryDateFilter.parseAgeInput(raw)) },
                            enabled = relativeDateEnabled,
                            singleLine = true,
                            label = { Text(stringResource(FeatureInventoryR.string.inventory_filter_date_days)) },
                            placeholder = { Text("0") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_filter_date_days"),
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_category),
                    fillMaxWidth = true,
                )
                ThemedSingleSelectChipGroup(
                    options = assetChipItems,
                    isSelected = { (assetFilter, _) ->
                        filterState.assetFilter == assetFilter &&
                            (assetFilter != InventoryAssetFilter.ALL || selectedAssetTypes.isEmpty())
                    },
                    onSelect = { (assetFilter, _) -> onSelectAssetFilter(assetFilter) },
                    enabled = enabled,
                    optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
                    optionLeadingIcon = { (assetFilter, _), selected ->
                        if (selected && assetFilter != InventoryAssetFilter.ALL) {
                            { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        }
                    },
                    optionModifier = { (assetFilter, _) ->
                        Modifier.testTag("inventory_filter_${assetFilter.name.lowercase(Locale.ROOT)}")
                    },
                    modifier = Modifier.testTag("inventory_filter_category_group"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_more_types),
                    fillMaxWidth = true,
                )
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_filter_more_types_helper),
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
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_permissions),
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
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_links),
                    fillMaxWidth = true,
                )
                ThemedSingleSelectChipGroup(
                    options = linkChipItems,
                    isSelected = { (linkFilter, _) -> filterState.effectiveLinkFilter == linkFilter },
                    onSelect = { (linkFilter, _) -> onSelectLinkFilter(linkFilter) },
                    enabled = enabled,
                    optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
                    optionLeadingIcon = { _, selected ->
                        if (selected) {
                            { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        }
                    },
                    optionModifier = { (linkFilter, _) ->
                        Modifier.testTag("inventory_filter_link_${linkFilter.name.lowercase(Locale.ROOT)}")
                    },
                    modifier = Modifier.testTag("inventory_filter_link_group"),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.inventory_filter_section_scope),
                    fillMaxWidth = true,
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureInventoryR.string.inventory_demo_filter_toggle),
                    checked = filterState.demosOnly,
                    onCheckedChange = onToggleDemosOnly,
                    enabled = enabled && filterState.tab != InventoryTab.LIBRARY,
                    modifier = Modifier.testTag("inventory_filter_demos_only"),
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureInventoryR.string.social_info_include_trash),
                    checked = filterState.includeTrash,
                    onCheckedChange = onToggleIncludeTrash,
                    enabled = enabled,
                    modifier = Modifier.testTag("inventory_filter_include_trash"),
                )
            }
        }
    }
}
