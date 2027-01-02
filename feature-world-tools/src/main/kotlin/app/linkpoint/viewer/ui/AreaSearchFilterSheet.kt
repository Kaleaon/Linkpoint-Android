package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class AreaSearchFilterSection(
    val contractId: String,
    val testTag: String,
    val activeBadgeTestTag: String,
) {
    DISPLAY("display", "area_filter_section_display", "area_filter_section_display_badge"),
    RANGE("range", "area_filter_section_range", "area_filter_section_range_badge"),
    SORT("sort", "area_filter_section_sort", "area_filter_section_sort_badge"),
    OBJECT_FLAGS("objectFlags", "area_filter_section_object_flags", "area_filter_section_object_flags_badge"),
    CLICK_ACTION("clickAction", "area_filter_section_click_action", "area_filter_section_click_action_badge"),
    DISTANCE("distance", "area_filter_section_distance", "area_filter_section_distance_badge"),
    EXCLUDE("exclude", "area_filter_section_exclude", "area_filter_section_exclude_badge"),
    PERMISSIONS("permissions", "area_filter_section_permissions", "area_filter_section_permissions_badge"),
    FOR_SALE("forSale", "area_filter_section_for_sale", "area_filter_section_for_sale_badge"),
}

fun isAreaSearchSectionDefaultExpanded(section: AreaSearchFilterSection): Boolean = when (section) {
    AreaSearchFilterSection.DISPLAY,
    AreaSearchFilterSection.RANGE,
    AreaSearchFilterSection.SORT,
    -> true

    AreaSearchFilterSection.OBJECT_FLAGS,
    AreaSearchFilterSection.CLICK_ACTION,
    AreaSearchFilterSection.DISTANCE,
    AreaSearchFilterSection.EXCLUDE,
    AreaSearchFilterSection.PERMISSIONS,
    AreaSearchFilterSection.FOR_SALE,
    -> false
}

fun resolveAreaSearchSectionExpanded(
    section: AreaSearchFilterSection,
    hasActiveFilter: Boolean,
    manualOverrides: Map<AreaSearchFilterSection, Boolean>,
): Boolean {
    manualOverrides[section]?.let { return it }
    if (hasActiveFilter) return true
    return isAreaSearchSectionDefaultExpanded(section)
}

fun countActiveAreaSearchFiltersForSection(
    section: AreaSearchFilterSection,
    draft: AreaSearchFilterDraft,
    includeObjects: Boolean = true,
    includeAvatars: Boolean = true,
    onlyHoverText: Boolean = false,
    onlyLights: Boolean = false,
    freezeOrder: Boolean = false,
    selectedRange: AreaSearchRange = AreaSearchRange.REGION,
): Int = when (section) {
    AreaSearchFilterSection.DISPLAY -> {
        var count = 0
        if (!includeObjects) count++
        if (!includeAvatars) count++
        if (onlyHoverText) count++
        if (onlyLights) count++
        if (freezeOrder) count++
        if (draft.onlyMine) count++
        if (draft.onlyAttachments) count++
        count
    }

    AreaSearchFilterSection.RANGE -> if (selectedRange != AreaSearchRange.REGION) 1 else 0

    AreaSearchFilterSection.SORT -> if (!draft.sortByDistance) 1 else 0

    AreaSearchFilterSection.OBJECT_FLAGS -> listOf(
        draft.onlyPhysical,
        draft.onlyTemporary,
        draft.onlyPhantom,
        draft.onlyLocked,
    ).count { it }

    AreaSearchFilterSection.CLICK_ACTION -> if (draft.clickActionFilter != null) 1 else 0

    AreaSearchFilterSection.DISTANCE -> listOf(
        draft.minDistanceText.isNotBlank(),
        draft.maxDistanceText.isNotBlank(),
    ).count { it }

    AreaSearchFilterSection.EXCLUDE -> listOf(
        draft.excludePhysical,
        draft.excludeTemporary,
        draft.excludeAttachments,
    ).count { it }

    AreaSearchFilterSection.PERMISSIONS -> listOf(
        draft.requireCopy,
        draft.requireModify,
        draft.requireTransfer,
        draft.descriptionQuery.isNotBlank(),
        draft.ownerQuery.isNotBlank(),
        draft.creatorQuery.isNotBlank(),
        draft.groupQuery.isNotBlank(),
    ).count { it }

    AreaSearchFilterSection.FOR_SALE -> listOf(
        draft.onlyForSale,
        draft.minSalePriceText.isNotBlank(),
        draft.maxSalePriceText.isNotBlank(),
    ).count { it }
}

data class AreaSearchFilterDraft(
    val onlyMine: Boolean = false,
    val onlyAttachments: Boolean = false,
    val onlyPhysical: Boolean = false,
    val onlyTemporary: Boolean = false,
    val onlyPhantom: Boolean = false,
    val onlyLocked: Boolean = false,
    val clickActionFilter: Int? = null,
    val minDistanceText: String = "",
    val maxDistanceText: String = "",
    val excludePhysical: Boolean = false,
    val excludeTemporary: Boolean = false,
    val excludeAttachments: Boolean = false,
    val sortByDistance: Boolean = true,
    val descriptionQuery: String = "",
    val ownerQuery: String = "",
    val creatorQuery: String = "",
    val groupQuery: String = "",
    val requireCopy: Boolean = false,
    val requireModify: Boolean = false,
    val requireTransfer: Boolean = false,
    val onlyForSale: Boolean = false,
    val minSalePriceText: String = "",
    val maxSalePriceText: String = "",
) {
    companion object {
        val Saver = listSaver<AreaSearchFilterDraft, Any?>(
            save = { d ->
                listOf(
                    d.onlyMine,
                    d.onlyAttachments,
                    d.onlyPhysical,
                    d.onlyTemporary,
                    d.onlyPhantom,
                    d.onlyLocked,
                    d.clickActionFilter,
                    d.minDistanceText,
                    d.maxDistanceText,
                    d.excludePhysical,
                    d.excludeTemporary,
                    d.excludeAttachments,
                    d.sortByDistance,
                    d.descriptionQuery,
                    d.ownerQuery,
                    d.creatorQuery,
                    d.groupQuery,
                    d.requireCopy,
                    d.requireModify,
                    d.requireTransfer,
                    d.onlyForSale,
                    d.minSalePriceText,
                    d.maxSalePriceText,
                )
            },
            restore = { list ->
                AreaSearchFilterDraft(
                    onlyMine = list[0] as Boolean,
                    onlyAttachments = list[1] as Boolean,
                    onlyPhysical = list[2] as Boolean,
                    onlyTemporary = list[3] as Boolean,
                    onlyPhantom = list[4] as Boolean,
                    onlyLocked = list[5] as Boolean,
                    clickActionFilter = list[6] as Int?,
                    minDistanceText = list[7] as String,
                    maxDistanceText = list[8] as String,
                    excludePhysical = list[9] as Boolean,
                    excludeTemporary = list[10] as Boolean,
                    excludeAttachments = list[11] as Boolean,
                    sortByDistance = list[12] as Boolean,
                    descriptionQuery = list[13] as String,
                    ownerQuery = list[14] as String,
                    creatorQuery = list[15] as String,
                    groupQuery = list[16] as String,
                    requireCopy = list[17] as Boolean,
                    requireModify = list[18] as Boolean,
                    requireTransfer = list[19] as Boolean,
                    onlyForSale = list[20] as Boolean,
                    minSalePriceText = list[21] as String,
                    maxSalePriceText = list[22] as String,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AreaSearchClickActionSelector(
    selectedClickAction: Int?,
    onSelect: (Int?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedOption = AREA_SEARCH_CLICK_ACTION_OPTIONS.firstOrNull { it.value == selectedClickAction }
        ?: AREA_SEARCH_CLICK_ACTION_OPTIONS.first()
    ThemedExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedTextField(
            value = stringResource(selectedOption.labelRes),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_section),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_click_action"),
        )
        ThemedExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            for (option in AREA_SEARCH_CLICK_ACTION_OPTIONS) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    onClick = {
                        onSelect(option.value)
                        expanded = false
                    },
                    modifier = Modifier.testTag(option.testTag),
                )
            }
        }
    }
}

@Composable
fun AreaSearchQueryField(
    queryText: String,
    onQueryChange: (String) -> Unit,
    host: ViewerHost,
) {
    ThemedSearchTextField(
        value = queryText,
        onValueChange = onQueryChange,
        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_search_nearby_objects_avatars)) },
        placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_search_name_hover_text_owner)) },
        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
        trailingIcon = {
            if (queryText.isNotEmpty()) {
                ThemedIconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                            minHeight = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                        )
                        .testTag("area_search_input_clear"),
                ) {
                    Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(UiComponentsR.string.radar_search_clear_cd))
                }
            }
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("area_search_input"),
    )
}

@Composable
fun AreaSearchEmptyState(
    isConnected: Boolean,
    hasActiveSearchOrFilters: Boolean,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
) {
    when {
        !isConnected -> {
            LinkpointStateBlock(
                kind = StateBlockKind.OFFLINE,
                message = stringResource(FeatureWorldToolsR.string.world_area_search_empty_offline),
                actionLabel = if (hasActiveSearchOrFilters) {
                    stringResource(FeatureWorldToolsR.string.world_area_search_filter_reset)
                } else {
                    null
                },
                onAction = if (hasActiveSearchOrFilters) onResetFilters else null,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }

        hasActiveSearchOrFilters -> {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                message = stringResource(FeatureWorldToolsR.string.world_area_search_no_matching_objects_or_residents),
                actionLabel = stringResource(FeatureWorldToolsR.string.world_area_search_filter_reset),
                onAction = onResetFilters,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }

        else -> {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                message = stringResource(FeatureWorldToolsR.string.world_area_search_empty_region),
                actionLabel = stringResource(FeatureWorldToolsR.string.world_area_search_refresh),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaSearchFilterSheet(
    host: ViewerHost,
    initialDraft: AreaSearchFilterDraft,
    includeObjects: Boolean,
    includeAvatars: Boolean,
    onlyHoverText: Boolean,
    onlyLights: Boolean,
    freezeOrder: Boolean,
    selectedRange: AreaSearchRange,
    onToggleIncludeObjects: () -> Unit,
    onToggleIncludeAvatars: () -> Unit,
    onToggleOnlyHoverText: () -> Unit,
    onToggleOnlyLights: () -> Unit,
    onToggleFreezeOrder: () -> Unit,
    onSelectRange: (AreaSearchRange) -> Unit,
    onApply: (AreaSearchFilterDraft) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    canShowNearby: Boolean = true,
    canShowHoverText: Boolean = true,
) {
    var draft by remember(initialDraft) { mutableStateOf(initialDraft) }
    var flagConflictStatus by remember(initialDraft) { mutableStateOf<String?>(null) }
    var manualSectionOverrides by remember(initialDraft) {
        mutableStateOf<Map<AreaSearchFilterSection, Boolean>>(emptyMap())
    }

    val attachmentsLabel = stringResource(FeatureWorldToolsR.string.radar_filter_attachments)
    val physicalLabel = stringResource(FeatureWorldToolsR.string.world_build_studio_flag_physical)
    val temporaryLabel = stringResource(FeatureWorldToolsR.string.world_build_studio_flag_temporary)
    val includeAttachmentsCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, attachmentsLabel)
    val excludeAttachmentsCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, attachmentsLabel)
    val includePhysicalCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, physicalLabel)
    val excludePhysicalCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, physicalLabel)
    val includeTemporaryCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_include_flag_cd, temporaryLabel)
    val excludeTemporaryCd = stringResource(FeatureWorldToolsR.string.world_area_search_filter_exclude_flag_cd, temporaryLabel)
    val includeClearedExcludeAttachments = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        includeAttachmentsCd,
        excludeAttachmentsCd,
    )
    val excludeClearedIncludeAttachments = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        excludeAttachmentsCd,
        includeAttachmentsCd,
    )
    val includeClearedExcludePhysical = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        includePhysicalCd,
        excludePhysicalCd,
    )
    val excludeClearedIncludePhysical = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        excludePhysicalCd,
        includePhysicalCd,
    )
    val includeClearedExcludeTemporary = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        includeTemporaryCd,
        excludeTemporaryCd,
    )
    val excludeClearedIncludeTemporary = stringResource(
        FeatureWorldToolsR.string.world_area_search_filter_conflict_cleared_status,
        excludeTemporaryCd,
        includeTemporaryCd,
    )
    val rangeOptions = remember {
        listOf(
            AreaSearchRange.REGION to FeatureWorldToolsR.string.world_area_search_range_region,
            AreaSearchRange.RANGE_256M to FeatureWorldToolsR.string.world_area_search_range_256m,
            AreaSearchRange.RANGE_512M to FeatureWorldToolsR.string.world_area_search_range_512m,
        )
    }
    val sortOptions = remember {
        listOf(
            Triple(true, FeatureWorldToolsR.string.world_area_search_sort_distance, "area_filter_sort_distance"),
            Triple(false, FeatureWorldToolsR.string.world_area_search_sort_name, "area_filter_sort_name"),
        )
    }
    val numericFieldSlots = remember { listOf(0, 1) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureWorldToolsR.string.world_area_search_filters_title),
        subtitle = stringResource(FeatureWorldToolsR.string.world_area_search_filters_subtitle),
        scrollableBody = false,
        modifier = Modifier.testTag("area_search_filter_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            AdaptiveActionButtonGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { buttonModifier ->
                ThemedButton(
                    onClick = {
                        draft = AreaSearchFilterDraft()
                        flagConflictStatus = null
                        manualSectionOverrides = emptyMap()
                        onReset()
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_reset"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_reset))
                }
                ThemedButton(
                    onClick = { onApply(draft) },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_apply"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_cache_settings_apply))
                }
            }
        },
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (unifiedScroll) {
                        Modifier
                    } else {
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    },
                )
                .padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            fun sectionActiveCount(section: AreaSearchFilterSection): Int = countActiveAreaSearchFiltersForSection(
                section = section,
                draft = draft,
                includeObjects = includeObjects,
                includeAvatars = includeAvatars,
                onlyHoverText = onlyHoverText,
                onlyLights = onlyLights,
                freezeOrder = freezeOrder,
                selectedRange = selectedRange,
            )

            fun sectionExpanded(section: AreaSearchFilterSection, activeCount: Int): Boolean = resolveAreaSearchSectionExpanded(
                section = section,
                hasActiveFilter = activeCount > 0,
                manualOverrides = manualSectionOverrides,
            )

            fun toggleSection(section: AreaSearchFilterSection, currentlyExpanded: Boolean) {
                manualSectionOverrides = manualSectionOverrides + (section to !currentlyExpanded)
            }

            val displayActiveCount = sectionActiveCount(AreaSearchFilterSection.DISPLAY)
            val displayExpanded = sectionExpanded(AreaSearchFilterSection.DISPLAY, displayActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_display_header),
                expanded = displayExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.DISPLAY, displayExpanded) },
                activeCount = displayActiveCount,
                hasActiveOverride = displayActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.DISPLAY.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.DISPLAY.testTag),
            ) {
                ThemedFlowActionRow(
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) {
                    ThemedChip(
                        selected = includeObjects,
                        onClick = onToggleIncludeObjects,
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_objects)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_objects"),
                    )
                    ThemedChip(
                        selected = includeAvatars && canShowNearby,
                        enabled = canShowNearby,
                        onClick = onToggleIncludeAvatars,
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_avatars)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_avatars"),
                    )
                    ThemedChip(
                        selected = canShowHoverText && onlyHoverText,
                        enabled = canShowHoverText,
                        onClick = onToggleOnlyHoverText,
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_hover_text)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_hover"),
                    )
                    ThemedChip(
                        selected = onlyLights,
                        onClick = onToggleOnlyLights,
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_lights)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_lights"),
                    )
                    ThemedChip(
                        selected = freezeOrder,
                        onClick = onToggleFreezeOrder,
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_freeze_order)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_freeze_order"),
                    )
                    ThemedChip(
                        selected = draft.onlyMine,
                        onClick = { draft = draft.copy(onlyMine = !draft.onlyMine) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_my_objects)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_only_mine"),
                    )
                    ThemedChip(
                        selected = draft.onlyAttachments,
                        contentDescription = includeAttachmentsCd,
                        onClick = {
                            val next = !draft.onlyAttachments
                            val clearedOpposing = next && draft.excludeAttachments
                            draft = draft.copy(
                                onlyAttachments = next,
                                excludeAttachments = if (next) false else draft.excludeAttachments,
                            )
                            flagConflictStatus = if (clearedOpposing) includeClearedExcludeAttachments else null
                        },
                        label = { Text(attachmentsLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_attachments"),
                    )
                }
            }

            val rangeActiveCount = sectionActiveCount(AreaSearchFilterSection.RANGE)
            val rangeExpanded = sectionExpanded(AreaSearchFilterSection.RANGE, rangeActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_range_header),
                expanded = rangeExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.RANGE, rangeExpanded) },
                activeCount = rangeActiveCount,
                hasActiveOverride = rangeActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.RANGE.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.RANGE.testTag),
            ) {
                ThemedSingleSelectChipGroup(
                    options = rangeOptions,
                    isSelected = { (range, _) -> selectedRange == range },
                    onSelect = { (range, _) -> onSelectRange(range) },
                    optionLabel = { (_, labelRes) -> Text(stringResource(labelRes)) },
                    optionModifier = { (range, _) -> Modifier.testTag(range.testTag) },
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                    modifier = Modifier.testTag("area_filter_range_group"),
                )
            }

            val sortActiveCount = sectionActiveCount(AreaSearchFilterSection.SORT)
            val sortExpanded = sectionExpanded(AreaSearchFilterSection.SORT, sortActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_sort_header),
                expanded = sortExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.SORT, sortExpanded) },
                activeCount = sortActiveCount,
                hasActiveOverride = sortActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.SORT.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.SORT.testTag),
            ) {
                ThemedSingleSelectChipGroup(
                    options = sortOptions,
                    isSelected = { (sortByDistance, _, _) -> draft.sortByDistance == sortByDistance },
                    onSelect = { (sortByDistance, _, _) -> draft = draft.copy(sortByDistance = sortByDistance) },
                    optionLabel = { (_, labelRes, _) -> Text(stringResource(labelRes)) },
                    optionModifier = { (_, _, tag) -> Modifier.testTag(tag) },
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                    modifier = Modifier.testTag("area_filter_sort_group"),
                )
            }

            val objectFlagsActiveCount = sectionActiveCount(AreaSearchFilterSection.OBJECT_FLAGS)
            val objectFlagsExpanded = sectionExpanded(AreaSearchFilterSection.OBJECT_FLAGS, objectFlagsActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_object_flags_header),
                expanded = objectFlagsExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.OBJECT_FLAGS, objectFlagsExpanded) },
                activeCount = objectFlagsActiveCount,
                hasActiveOverride = objectFlagsActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.OBJECT_FLAGS.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.OBJECT_FLAGS.testTag),
            ) {
                ThemedFlowActionRow(
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) {
                    ThemedChip(
                        selected = draft.onlyPhysical,
                        contentDescription = includePhysicalCd,
                        onClick = {
                            val next = !draft.onlyPhysical
                            val clearedOpposing = next && draft.excludePhysical
                            draft = draft.copy(
                                onlyPhysical = next,
                                excludePhysical = if (next) false else draft.excludePhysical,
                            )
                            flagConflictStatus = if (clearedOpposing) includeClearedExcludePhysical else null
                        },
                        label = { Text(physicalLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_flag_physical"),
                    )
                    ThemedChip(
                        selected = draft.onlyTemporary,
                        contentDescription = includeTemporaryCd,
                        onClick = {
                            val next = !draft.onlyTemporary
                            val clearedOpposing = next && draft.excludeTemporary
                            draft = draft.copy(
                                onlyTemporary = next,
                                excludeTemporary = if (next) false else draft.excludeTemporary,
                            )
                            flagConflictStatus = if (clearedOpposing) includeClearedExcludeTemporary else null
                        },
                        label = { Text(temporaryLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_flag_temporary"),
                    )
                    ThemedChip(
                        selected = draft.onlyPhantom,
                        onClick = { draft = draft.copy(onlyPhantom = !draft.onlyPhantom) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_flag_phantom)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_flag_phantom"),
                    )
                    ThemedChip(
                        selected = draft.onlyLocked,
                        onClick = { draft = draft.copy(onlyLocked = !draft.onlyLocked) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_flag_locked)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_flag_locked"),
                    )
                }
            }

            val clickActionActiveCount = sectionActiveCount(AreaSearchFilterSection.CLICK_ACTION)
            val clickActionExpanded = sectionExpanded(AreaSearchFilterSection.CLICK_ACTION, clickActionActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_section),
                expanded = clickActionExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.CLICK_ACTION, clickActionExpanded) },
                activeCount = clickActionActiveCount,
                hasActiveOverride = clickActionActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.CLICK_ACTION.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.CLICK_ACTION.testTag),
            ) {
                AreaSearchClickActionSelector(
                    selectedClickAction = draft.clickActionFilter,
                    onSelect = { draft = draft.copy(clickActionFilter = it) },
                )
            }

            val distanceActiveCount = sectionActiveCount(AreaSearchFilterSection.DISTANCE)
            val distanceExpanded = sectionExpanded(AreaSearchFilterSection.DISTANCE, distanceActiveCount)
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_distance_header),
                expanded = distanceExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.DISTANCE, distanceExpanded) },
                activeCount = distanceActiveCount,
                hasActiveOverride = distanceActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.DISTANCE.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.DISTANCE.testTag),
            ) {
                AdaptiveTwoColumnGrid(
                    items = numericFieldSlots,
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) { fieldIndex, itemModifier ->
                    if (fieldIndex == 0) {
                        ThemedTextField(
                            value = draft.minDistanceText,
                            onValueChange = { draft = draft.copy(minDistanceText = sanitizeDistanceInput(it, activeLocale)) },
                            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_min_distance)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = itemModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_min_distance"),
                        )
                    } else {
                        ThemedTextField(
                            value = draft.maxDistanceText,
                            onValueChange = { draft = draft.copy(maxDistanceText = sanitizeDistanceInput(it, activeLocale)) },
                            label = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_max_distance)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = itemModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_max_distance"),
                        )
                    }
                }
            }

            val excludeActiveCount = sectionActiveCount(AreaSearchFilterSection.EXCLUDE)
            val excludeExpanded = sectionExpanded(AreaSearchFilterSection.EXCLUDE, excludeActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_exclude_header),
                expanded = excludeExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.EXCLUDE, excludeExpanded) },
                activeCount = excludeActiveCount,
                hasActiveOverride = excludeActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.EXCLUDE.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.EXCLUDE.testTag),
            ) {
                ThemedFlowActionRow(
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) {
                    ThemedChip(
                        selected = draft.excludePhysical,
                        contentDescription = excludePhysicalCd,
                        onClick = {
                            val next = !draft.excludePhysical
                            val clearedOpposing = next && draft.onlyPhysical
                            draft = draft.copy(
                                excludePhysical = next,
                                onlyPhysical = if (next) false else draft.onlyPhysical,
                            )
                            flagConflictStatus = if (clearedOpposing) excludeClearedIncludePhysical else null
                        },
                        label = { Text(physicalLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_exclude_physical"),
                    )
                    ThemedChip(
                        selected = draft.excludeTemporary,
                        contentDescription = excludeTemporaryCd,
                        onClick = {
                            val next = !draft.excludeTemporary
                            val clearedOpposing = next && draft.onlyTemporary
                            draft = draft.copy(
                                excludeTemporary = next,
                                onlyTemporary = if (next) false else draft.onlyTemporary,
                            )
                            flagConflictStatus = if (clearedOpposing) excludeClearedIncludeTemporary else null
                        },
                        label = { Text(temporaryLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_exclude_temporary"),
                    )
                    ThemedChip(
                        selected = draft.excludeAttachments,
                        contentDescription = excludeAttachmentsCd,
                        onClick = {
                            val next = !draft.excludeAttachments
                            val clearedOpposing = next && draft.onlyAttachments
                            draft = draft.copy(
                                excludeAttachments = next,
                                onlyAttachments = if (next) false else draft.onlyAttachments,
                            )
                            flagConflictStatus = if (clearedOpposing) excludeClearedIncludeAttachments else null
                        },
                        label = { Text(attachmentsLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_exclude_attachments"),
                    )
                }
            }
            flagConflictStatus?.let { statusMessage ->
                ThemedInlineStatusText(
                    text = statusMessage,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("area_filter_flag_status"),
                )
            }

            val permissionsActiveCount = sectionActiveCount(AreaSearchFilterSection.PERMISSIONS)
            val permissionsExpanded = sectionExpanded(AreaSearchFilterSection.PERMISSIONS, permissionsActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.world_area_search_filter_permissions_header),
                expanded = permissionsExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.PERMISSIONS, permissionsExpanded) },
                activeCount = permissionsActiveCount,
                hasActiveOverride = permissionsActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.PERMISSIONS.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.PERMISSIONS.testTag),
            ) {
                ThemedFlowActionRow(
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) {
                    ThemedChip(
                        selected = draft.requireCopy,
                        onClick = { draft = draft.copy(requireCopy = !draft.requireCopy) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_perm_copy)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_perm_copy"),
                    )
                    ThemedChip(
                        selected = draft.requireModify,
                        onClick = { draft = draft.copy(requireModify = !draft.requireModify) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_perm_modify)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_perm_modify"),
                    )
                    ThemedChip(
                        selected = draft.requireTransfer,
                        onClick = { draft = draft.copy(requireTransfer = !draft.requireTransfer) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_perm_transfer)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_perm_transfer"),
                    )
                }

                ThemedSearchTextField(
                    value = draft.descriptionQuery,
                    onValueChange = { draft = draft.copy(descriptionQuery = it) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_description)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_description_placeholder)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_description"),
                )
                ThemedSearchTextField(
                    value = draft.ownerQuery,
                    onValueChange = { draft = draft.copy(ownerQuery = it) },
                    label = { Text(stringResource(UiComponentsR.string.inventory_properties_owner)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_owner_placeholder)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_owner"),
                )
                ThemedSearchTextField(
                    value = draft.creatorQuery,
                    onValueChange = { draft = draft.copy(creatorQuery = it) },
                    label = { Text(stringResource(UiComponentsR.string.inventory_properties_creator)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_creator_placeholder)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_creator"),
                )
                ThemedSearchTextField(
                    value = draft.groupQuery,
                    onValueChange = { draft = draft.copy(groupQuery = it) },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_perms_group)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_area_search_filter_group_placeholder)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_group"),
                )
            }

            val forSaleActiveCount = sectionActiveCount(AreaSearchFilterSection.FOR_SALE)
            val forSaleExpanded = sectionExpanded(AreaSearchFilterSection.FOR_SALE, forSaleActiveCount)
            ThemedAccordionSection(
                title = stringResource(FeatureWorldToolsR.string.commerce_area_search_filter_sale_header),
                expanded = forSaleExpanded,
                onToggle = { toggleSection(AreaSearchFilterSection.FOR_SALE, forSaleExpanded) },
                activeCount = forSaleActiveCount,
                hasActiveOverride = forSaleActiveCount > 0,
                activeBadgeTestTag = AreaSearchFilterSection.FOR_SALE.activeBadgeTestTag,
                modifier = Modifier.testTag(AreaSearchFilterSection.FOR_SALE.testTag),
            ) {
                ThemedChip(
                    selected = draft.onlyForSale,
                    onClick = { draft = draft.copy(onlyForSale = !draft.onlyForSale) },
                    label = { Text(stringResource(UiComponentsR.string.inventory_properties_for_sale)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_for_sale"),
                )
                AdaptiveTwoColumnGrid(
                    items = numericFieldSlots,
                    horizontalSpacing = listSpacing,
                    verticalSpacing = listSpacing,
                ) { fieldIndex, itemModifier ->
                    if (fieldIndex == 0) {
                        ThemedTextField(
                            value = draft.minSalePriceText,
                            onValueChange = { draft = draft.copy(minSalePriceText = it.filter(Char::isDigit)) },
                            label = { Text(stringResource(FeatureWorldToolsR.string.commerce_area_search_filter_min_price)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = itemModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_min_price"),
                        )
                    } else {
                        ThemedTextField(
                            value = draft.maxSalePriceText,
                            onValueChange = { draft = draft.copy(maxSalePriceText = it.filter(Char::isDigit)) },
                            label = { Text(stringResource(FeatureWorldToolsR.string.commerce_area_search_filter_max_price)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = itemModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_max_price"),
                        )
                    }
                }
            }
        }
    }
}
