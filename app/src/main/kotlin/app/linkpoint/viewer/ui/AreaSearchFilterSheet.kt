package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

internal data class AreaSearchFilterDraft(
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
            accessibilityLabel = stringResource(R.string.world_build_studio_click_action_section),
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
internal fun AreaSearchQueryField(
    queryText: String,
    onQueryChange: (String) -> Unit,
    host: ViewerHost,
) {
    ThemedSearchTextField(
        value = queryText,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.world_area_search_search_nearby_objects_avatars)) },
        placeholder = { Text(stringResource(R.string.world_area_search_search_name_hover_text_owner)) },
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
                    Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(R.string.radar_search_clear_cd))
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
internal fun AreaSearchEmptyState(
    isConnected: Boolean,
    hasActiveSearchOrFilters: Boolean,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
) {
    when {
        !isConnected -> {
            LinkpointStateBlock(
                kind = StateBlockKind.OFFLINE,
                message = stringResource(R.string.world_area_search_empty_offline),
                actionLabel = if (hasActiveSearchOrFilters) {
                    stringResource(R.string.world_area_search_filter_reset)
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
                message = stringResource(R.string.world_area_search_no_matching_objects_or_residents),
                actionLabel = stringResource(R.string.world_area_search_filter_reset),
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
                message = stringResource(R.string.world_area_search_empty_region),
                actionLabel = stringResource(R.string.world_area_search_refresh),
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
internal fun AreaSearchFilterSheet(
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

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.world_area_search_filters_title),
        subtitle = stringResource(R.string.world_area_search_filters_subtitle),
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
                        onReset()
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_reset"),
                ) {
                    Text(stringResource(R.string.world_area_search_filter_reset))
                }
                ThemedButton(
                    onClick = { onApply(draft) },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_apply"),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_apply))
                }
            }
        },
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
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
            Text(
                text = stringResource(R.string.world_area_search_filter_display_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    selected = includeObjects,
                    onClick = onToggleIncludeObjects,
                    label = { Text(stringResource(R.string.world_area_search_objects)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_objects"),
                )
                ThemedChip(
                    selected = includeAvatars && canShowNearby,
                    enabled = canShowNearby,
                    onClick = onToggleIncludeAvatars,
                    label = { Text(stringResource(R.string.world_area_search_avatars)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_avatars"),
                )
                ThemedChip(
                    selected = canShowHoverText && onlyHoverText,
                    enabled = canShowHoverText,
                    onClick = onToggleOnlyHoverText,
                    label = { Text(stringResource(R.string.world_area_search_hover_text)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_hover"),
                )
                ThemedChip(
                    selected = onlyLights,
                    onClick = onToggleOnlyLights,
                    label = { Text(stringResource(R.string.world_area_search_lights)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_lights"),
                )
                ThemedChip(
                    selected = freezeOrder,
                    onClick = onToggleFreezeOrder,
                    label = { Text(stringResource(R.string.world_area_search_freeze_order)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_freeze_order"),
                )
                ThemedChip(
                    selected = selectedRange == AreaSearchRange.REGION,
                    onClick = { onSelectRange(AreaSearchRange.REGION) },
                    label = { Text(stringResource(InventoryR.string.world_area_search_range_region)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(AreaSearchRange.REGION.testTag),
                )
                ThemedChip(
                    selected = selectedRange == AreaSearchRange.RANGE_256M,
                    onClick = { onSelectRange(AreaSearchRange.RANGE_256M) },
                    label = { Text(stringResource(R.string.world_area_search_range_256m)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(AreaSearchRange.RANGE_256M.testTag),
                )
                ThemedChip(
                    selected = selectedRange == AreaSearchRange.RANGE_512M,
                    onClick = { onSelectRange(AreaSearchRange.RANGE_512M) },
                    label = { Text(stringResource(R.string.world_area_search_range_512m)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(AreaSearchRange.RANGE_512M.testTag),
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    selected = draft.onlyMine,
                    onClick = { draft = draft.copy(onlyMine = !draft.onlyMine) },
                    label = { Text(stringResource(R.string.world_area_search_filter_my_objects)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_only_mine"),
                )
                ThemedChip(
                    selected = draft.onlyAttachments,
                    onClick = {
                        val next = !draft.onlyAttachments
                        draft = draft.copy(
                            onlyAttachments = next,
                            excludeAttachments = if (next) false else draft.excludeAttachments,
                        )
                    },
                    label = { Text(stringResource(R.string.radar_filter_attachments)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_attachments"),
                )
                ThemedChip(
                    selected = draft.sortByDistance,
                    onClick = { draft = draft.copy(sortByDistance = true) },
                    label = { Text(stringResource(R.string.world_area_search_sort_distance)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_sort_distance"),
                )
                ThemedChip(
                    selected = !draft.sortByDistance,
                    onClick = { draft = draft.copy(sortByDistance = false) },
                    label = { Text(stringResource(R.string.world_area_search_sort_name)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_sort_name"),
                )
            }

            Text(
                text = stringResource(R.string.world_area_search_filter_object_flags_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    selected = draft.onlyPhysical,
                    onClick = {
                        val next = !draft.onlyPhysical
                        draft = draft.copy(
                            onlyPhysical = next,
                            excludePhysical = if (next) false else draft.excludePhysical,
                        )
                    },
                    label = { Text(stringResource(R.string.world_build_studio_flag_physical)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_flag_physical"),
                )
                ThemedChip(
                    selected = draft.onlyTemporary,
                    onClick = {
                        val next = !draft.onlyTemporary
                        draft = draft.copy(
                            onlyTemporary = next,
                            excludeTemporary = if (next) false else draft.excludeTemporary,
                        )
                    },
                    label = { Text(stringResource(R.string.world_build_studio_flag_temporary)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_flag_temporary"),
                )
                ThemedChip(
                    selected = draft.onlyPhantom,
                    onClick = { draft = draft.copy(onlyPhantom = !draft.onlyPhantom) },
                    label = { Text(stringResource(R.string.world_build_studio_flag_phantom)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_flag_phantom"),
                )
                ThemedChip(
                    selected = draft.onlyLocked,
                    onClick = { draft = draft.copy(onlyLocked = !draft.onlyLocked) },
                    label = { Text(stringResource(R.string.world_build_studio_flag_locked)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_flag_locked"),
                )
            }

            Text(
                text = stringResource(R.string.world_build_studio_click_action_section),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            AreaSearchClickActionSelector(
                selectedClickAction = draft.clickActionFilter,
                onSelect = { draft = draft.copy(clickActionFilter = it) },
            )

            Text(
                text = stringResource(R.string.world_area_search_filter_distance_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = draft.minDistanceText,
                    onValueChange = { draft = draft.copy(minDistanceText = sanitizeDistanceInput(it, activeLocale)) },
                    label = { Text(stringResource(R.string.world_area_search_filter_min_distance)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_min_distance"),
                )
                ThemedTextField(
                    value = draft.maxDistanceText,
                    onValueChange = { draft = draft.copy(maxDistanceText = sanitizeDistanceInput(it, activeLocale)) },
                    label = { Text(stringResource(R.string.world_area_search_filter_max_distance)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_max_distance"),
                )
            }

            Text(
                text = stringResource(R.string.world_area_search_filter_exclude_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    selected = draft.excludePhysical,
                    onClick = {
                        val next = !draft.excludePhysical
                        draft = draft.copy(
                            excludePhysical = next,
                            onlyPhysical = if (next) false else draft.onlyPhysical,
                        )
                    },
                    label = { Text(stringResource(R.string.world_build_studio_flag_physical)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_exclude_physical"),
                )
                ThemedChip(
                    selected = draft.excludeTemporary,
                    onClick = {
                        val next = !draft.excludeTemporary
                        draft = draft.copy(
                            excludeTemporary = next,
                            onlyTemporary = if (next) false else draft.onlyTemporary,
                        )
                    },
                    label = { Text(stringResource(R.string.world_build_studio_flag_temporary)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_exclude_temporary"),
                )
                ThemedChip(
                    selected = draft.excludeAttachments,
                    onClick = {
                        val next = !draft.excludeAttachments
                        draft = draft.copy(
                            excludeAttachments = next,
                            onlyAttachments = if (next) false else draft.onlyAttachments,
                        )
                    },
                    label = { Text(stringResource(R.string.radar_filter_attachments)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_exclude_attachments"),
                )
            }

            Text(
                text = stringResource(ViewerHostR.string.world_area_search_filter_permissions_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    selected = draft.requireCopy,
                    onClick = { draft = draft.copy(requireCopy = !draft.requireCopy) },
                    label = { Text(stringResource(R.string.world_build_studio_perm_copy)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_perm_copy"),
                )
                ThemedChip(
                    selected = draft.requireModify,
                    onClick = { draft = draft.copy(requireModify = !draft.requireModify) },
                    label = { Text(stringResource(R.string.world_build_studio_perm_modify)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_perm_modify"),
                )
                ThemedChip(
                    selected = draft.requireTransfer,
                    onClick = { draft = draft.copy(requireTransfer = !draft.requireTransfer) },
                    label = { Text(stringResource(R.string.world_build_studio_perm_transfer)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_filter_perm_transfer"),
                )
            }

            ThemedSearchTextField(
                value = draft.descriptionQuery,
                onValueChange = { draft = draft.copy(descriptionQuery = it) },
                label = { Text(stringResource(UiComponentsR.string.world_build_studio_description)) },
                placeholder = { Text(stringResource(R.string.world_area_search_filter_description_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("area_filter_description"),
            )
            ThemedSearchTextField(
                value = draft.ownerQuery,
                onValueChange = { draft = draft.copy(ownerQuery = it) },
                label = { Text(stringResource(R.string.inventory_properties_owner)) },
                placeholder = { Text(stringResource(R.string.world_area_search_filter_owner_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("area_filter_owner"),
            )
            ThemedSearchTextField(
                value = draft.creatorQuery,
                onValueChange = { draft = draft.copy(creatorQuery = it) },
                label = { Text(stringResource(InventoryR.string.inventory_properties_creator)) },
                placeholder = { Text(stringResource(R.string.world_area_search_filter_creator_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("area_filter_creator"),
            )
            ThemedSearchTextField(
                value = draft.groupQuery,
                onValueChange = { draft = draft.copy(groupQuery = it) },
                label = { Text(stringResource(WorldToolsR.string.world_build_studio_perms_group)) },
                placeholder = { Text(stringResource(R.string.world_area_search_filter_group_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("area_filter_group"),
            )

            Text(
                text = stringResource(R.string.commerce_area_search_filter_sale_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            ThemedChip(
                selected = draft.onlyForSale,
                onClick = { draft = draft.copy(onlyForSale = !draft.onlyForSale) },
                label = { Text(stringResource(R.string.inventory_properties_for_sale)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("area_filter_for_sale"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = draft.minSalePriceText,
                    onValueChange = { draft = draft.copy(minSalePriceText = it.filter(Char::isDigit)) },
                    label = { Text(stringResource(R.string.commerce_area_search_filter_min_price)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_min_price"),
                )
                ThemedTextField(
                    value = draft.maxSalePriceText,
                    onValueChange = { draft = draft.copy(maxSalePriceText = it.filter(Char::isDigit)) },
                    label = { Text(stringResource(R.string.commerce_area_search_filter_max_price)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("area_filter_max_price"),
                )
            }
        }
    }
}
