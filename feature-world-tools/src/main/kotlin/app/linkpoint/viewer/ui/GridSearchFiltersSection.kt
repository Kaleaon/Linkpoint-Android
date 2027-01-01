package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GridSearchCategories
import app.linkpoint.core.model.GridSearchDirectory
import app.linkpoint.core.model.GridSearchEventDateMode
import app.linkpoint.core.model.GridSearchFilter
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchPlaceCategory
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun GridSearchScreenState.FilterControlsSection(
    isConnected: Boolean,
    searchState: GridSearchState,
    localizedTabLabel: String,
    supportsAdvancedFilters: Boolean,
    activeAdvancedFilterCount: Int,
) {
    val density = LocalDensity.current
    var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
    val stackControls = shouldStackGridSearchControls(
        measuredWidthDp = measuredWidthDp,
        fontScale = currentEffectiveFontScale(),
        supportsAdvancedFilters = supportsAdvancedFilters,
    )

    if (tab == GridSearchTab.PEOPLE) {
        val selectedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_selected", "Selected"))
        val notSelectedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_not_selected", "Not selected"))
        val scopeOptions = listOf(
            ThemedSegmentedOption(
                value = GridSearchPeopleScope.FRIENDS,
                label = stringResource(GridSearchPeopleScope.FRIENDS.labelRes()),
                stateDescription = if (peopleScope == GridSearchPeopleScope.FRIENDS) selectedStateLabel else notSelectedStateLabel,
                testTag = "grid_search_people_scope_friends",
            ),
            ThemedSegmentedOption(
                value = GridSearchPeopleScope.NEARBY,
                label = stringResource(GridSearchPeopleScope.NEARBY.labelRes()),
                stateDescription = if (peopleScope == GridSearchPeopleScope.NEARBY) selectedStateLabel else notSelectedStateLabel,
                testTag = "grid_search_people_scope_nearby",
            ),
            ThemedSegmentedOption(
                value = GridSearchPeopleScope.GRID,
                label = stringResource(GridSearchPeopleScope.GRID.labelRes()),
                stateDescription = if (peopleScope == GridSearchPeopleScope.GRID) selectedStateLabel else notSelectedStateLabel,
                testTag = "grid_search_people_scope_grid",
            ),
        )
        ThemedSegmentedSelector(
            options = scopeOptions,
            selectedValue = peopleScope,
            onSelect = { nextScope ->
                peopleScope = nextScope
                statusMessage = null
            },
            role = Role.Tab,
            fillMaxWidth = true,
            scrollable = false,
            minTouchTargetHeight = 48.dp,
            containerTestTag = "grid_search_people_scope_bar",
            modifier = Modifier.fillMaxWidth(),
        )
    }

    // Measure panel width with onSizeChanged rather than BoxWithConstraints (SubcomposeLayout)
    // so IntrinsicSize.Min parents such as LCARS PanelSpineContainer can measure safely.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.width > 0) {
                    val widthDp = with(density) { size.width.toDp() }
                    if (measuredWidthDp != widthDp) {
                        measuredWidthDp = widthDp
                    }
                }
            },
    ) {
        if (stackControls) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SearchQueryTextField(
                    searchState = searchState,
                    localizedTabLabel = localizedTabLabel,
                    modifier = Modifier.fillMaxWidth(),
                )
                ThemedFlowActionRow {
                    SearchActionButtons(
                        isConnected = isConnected,
                        searchState = searchState,
                        supportsAdvancedFilters = supportsAdvancedFilters,
                        activeAdvancedFilterCount = activeAdvancedFilterCount,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                SearchQueryTextField(
                    searchState = searchState,
                    localizedTabLabel = localizedTabLabel,
                    modifier = Modifier.weight(1f),
                )
                SearchActionButtons(
                    isConnected = isConnected,
                    searchState = searchState,
                    supportsAdvancedFilters = supportsAdvancedFilters,
                    activeAdvancedFilterCount = activeAdvancedFilterCount,
                )
            }
        }
    }

    val motion = rememberEffectiveLinkpointMotion()
    AnimatedVisibility(
        visible = filtersExpanded && supportsAdvancedFilters,
        enter = motion.expandEnterTransition(),
        exit = motion.shrinkExitTransition(),
    ) {
        ThemedSurface(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("grid_search_filter_drawer"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val density = LocalLinkpointLook.current.densityTokens
                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.commerce_grid_search_land_type),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        for (lt in GridSearchLandType.entries) {
                            ThemedChip(
                                label = stringResource(lt.labelRes()),
                                selected = landType == lt,
                                role = Role.RadioButton,
                                onClick = { landType = lt },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_filter_land_type_${lt.name.lowercase()}"),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedTextField(
                        value = maxPriceText,
                        onValueChange = { maxPriceText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_max_price)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_search_filter_max_price"),
                    )
                    ThemedTextField(
                        value = minAreaText,
                        onValueChange = { minAreaText = it.filter(Char::isDigit) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_min_area)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_search_filter_min_area"),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.commerce_grid_search_sort),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        val landSorts = listOf(
                            GridSearchSortOrder.DEFAULT,
                            GridSearchSortOrder.PRICE_ASC,
                            GridSearchSortOrder.PRICE_DESC,
                            GridSearchSortOrder.PER_METER_ASC,
                            GridSearchSortOrder.AREA_DESC,
                            GridSearchSortOrder.NAME_ASC,
                        )
                        for (order in landSorts) {
                            ThemedChip(
                                label = stringResource(order.labelRes()),
                                selected = sortOrder == order,
                                role = Role.RadioButton,
                                onClick = { sortOrder = order },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_filter_sort_${order.name.lowercase()}"),
                            )
                        }
                    }
                }
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                    verticalSpacing = density.listSpacing,
                ) {
                    ThemedButton(
                        onClick = {
                            landType = GridSearchLandType.ALL
                            maxPriceText = ""
                            minAreaText = ""
                            sortOrder = GridSearchSortOrder.DEFAULT
                            submitSearch(
                                targetTab = GridSearchTab.LAND_SALES,
                                targetQueryStart = 0,
                                targetLandType = GridSearchLandType.ALL,
                                targetMaxPrice = null,
                                targetMinArea = null,
                                targetSortOrder = GridSearchSortOrder.DEFAULT,
                            )
                        },
                        enabled = !searchState.searching &&
                            (activeAdvancedFilterCount > 0 || maxPriceText.isNotEmpty() || minAreaText.isNotEmpty()),
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_filter_reset"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_reset_filters", "Reset")))
                    }
                    ThemedButton(
                        onClick = {
                            filtersExpanded = false
                            submitSearch(
                                targetTab = GridSearchTab.LAND_SALES,
                                targetQueryStart = 0,
                            )
                        },
                        enabled = isConnected && !searchState.searching,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_filter_apply"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.commerce_grid_search_apply_filters))
                    }
                }
            }
        }
    }

    if (tab != GridSearchTab.PEOPLE) {
        val anyLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_category_any)
        ThemedFlowActionRow(
            modifier = Modifier.testTag("grid_search_filter_row"),
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_maturity_g_short", "G")),
                checked = includeGeneral,
                accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_maturity_general", "General (G)")),
                onClick = {
                    val next = updateMaturity(!includeGeneral, includeModerate, includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_g"),
            )
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_maturity_m_short", "M")),
                checked = includeModerate && moderateAllowed,
                enabled = moderateAllowed,
                accessibilityLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_maturity_moderate),
                onClick = {
                    val next = updateMaturity(includeGeneral, !includeModerate, includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_m"),
            )
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_maturity_a_short", "A")),
                checked = includeAdult && adultAllowed,
                enabled = adultAllowed,
                accessibilityLabel = stringResource(FeatureWorldToolsR.string.commerce_grid_search_maturity_adult),
                onClick = {
                    val next = updateMaturity(includeGeneral, includeModerate, !includeAdult)
                    if (query.isNotBlank() || searchState.hasSearched || tab == GridSearchTab.LAND_SALES) {
                        submitSearch(
                            targetQueryStart = 0,
                            general = next.includeGeneral,
                            moderate = next.includeModerate,
                            adult = next.includeAdult,
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_maturity_a"),
            )

            if (tab == GridSearchTab.PLACES || tab == GridSearchTab.EVENTS || tab == GridSearchTab.CLASSIFIEDS) {
                val selectedCategoryLabel = when (tab) {
                    GridSearchTab.PLACES -> stringResource(GridSearchPlaceCategory.fromId(placeCategory).labelRes())

                    GridSearchTab.EVENTS -> {
                        if (eventCategory == GridSearchFilter.EVENT_CATEGORY_ALL) {
                            anyLabel
                        } else {
                            GridSearchCategories.EVENTS
                                .firstOrNull { it.id == eventCategory }
                                ?.label
                                ?: anyLabel
                        }
                    }

                    else -> {
                        if (classifiedCategory.toLong() == GridSearchDirectory.CLASSIFIED_CATEGORY_ANY) {
                            anyLabel
                        } else {
                            stringResource(ClassifiedCategory.fromId(classifiedCategory).labelRes)
                        }
                    }
                }
                val isCategoryFiltered = when (tab) {
                    GridSearchTab.PLACES -> placeCategory != GridSearchDirectory.PLACE_CATEGORY_ANY
                    GridSearchTab.EVENTS -> eventCategory != GridSearchFilter.EVENT_CATEGORY_ALL
                    else -> classifiedCategory.toLong() != GridSearchDirectory.CLASSIFIED_CATEGORY_ANY
                }
                Box {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.commerce_grid_search_category_chip, selectedCategoryLabel),
                        active = isCategoryFiltered,
                        stateDescription = selectedCategoryLabel,
                        onClick = { categoryMenuOpen = true },
                        trailingContent = {
                            Icon(
                                imageVector = LinkpointIcons.Nav.ArrowDropDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_category_chip"),
                    )
                    ThemedDropdownMenu(
                        expanded = categoryMenuOpen,
                        onDismissRequest = { categoryMenuOpen = false },
                    ) {
                        when (tab) {
                            GridSearchTab.PLACES -> {
                                for (cat in GridSearchPlaceCategory.entries) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(cat.labelRes())) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            placeCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(targetQueryStart = 0, placesCat = cat.id)
                                            }
                                        },
                                    )
                                }
                            }

                            GridSearchTab.EVENTS -> {
                                for (cat in GridSearchCategories.EVENTS) {
                                    val optionLabel = if (cat.id == GridSearchFilter.EVENT_CATEGORY_ALL) {
                                        anyLabel
                                    } else {
                                        cat.label
                                    }
                                    ThemedDropdownMenuItem(
                                        text = { Text(optionLabel) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            eventCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(targetQueryStart = 0, eventsCat = cat.id)
                                            }
                                        },
                                    )
                                }
                            }

                            else -> {
                                ThemedDropdownMenuItem(
                                    text = { Text(anyLabel) },
                                    onClick = {
                                        categoryMenuOpen = false
                                        classifiedCategory = GridSearchFilter.CLASSIFIED_CATEGORY_ALL
                                        if (query.isNotBlank() || searchState.hasSearched) {
                                            submitSearch(
                                                targetQueryStart = 0,
                                                classifiedsCat = GridSearchFilter.CLASSIFIED_CATEGORY_ALL,
                                            )
                                        }
                                    },
                                )
                                for (cat in ClassifiedCategory.entries) {
                                    ThemedDropdownMenuItem(
                                        text = { Text(stringResource(cat.labelRes)) },
                                        onClick = {
                                            categoryMenuOpen = false
                                            classifiedCategory = cat.id
                                            if (query.isNotBlank() || searchState.hasSearched) {
                                                submitSearch(
                                                    targetQueryStart = 0,
                                                    classifiedsCat = cat.id,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (tab == GridSearchTab.PLACES) {
                val regionLabel = regionFilter.ifBlank { anyLabel }
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_region_chip", "Region: %1\$s"), regionLabel),
                    active = regionFilter.isNotBlank(),
                    stateDescription = regionLabel,
                    onClick = {
                        regionDraft = regionFilter
                        regionDialogOpen = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_chip"),
                )
            }

            if (tab == GridSearchTab.PLACES || tab == GridSearchTab.EVENTS || tab == GridSearchTab.GROUPS || tab == GridSearchTab.CLASSIFIEDS) {
                InlineDirectorySortChip(searchState = searchState)
            }
        }

        if (tab == GridSearchTab.EVENTS) {
            val eventDateSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grid_search_event_date_controls"),
                verticalArrangement = Arrangement.spacedBy(eventDateSpacing),
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(eventDateSpacing),
                    verticalArrangement = Arrangement.spacedBy(eventDateSpacing, Alignment.CenterVertically),
                ) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.commerce_grid_search_event_date_mode_upcoming),
                        selected = eventDateMode == GridSearchEventDateMode.UPCOMING,
                        role = Role.RadioButton,
                        enabled = !searchState.searching,
                        onClick = {
                            val changed = eventDateMode != GridSearchEventDateMode.UPCOMING
                            eventDateMode = GridSearchEventDateMode.UPCOMING
                            if (changed && isConnected) {
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.UPCOMING,
                                    targetEventDayOffset = eventDayOffset,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_date_mode_upcoming"),
                    )
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.commerce_grid_search_event_date_mode_by_date),
                        selected = eventDateMode == GridSearchEventDateMode.BY_DATE,
                        role = Role.RadioButton,
                        enabled = !searchState.searching,
                        onClick = {
                            val changed = eventDateMode != GridSearchEventDateMode.BY_DATE
                            eventDateMode = GridSearchEventDateMode.BY_DATE
                            if (changed && isConnected) {
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = eventDayOffset,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_date_mode_by_date"),
                    )
                    if (eventDateMode == GridSearchEventDateMode.BY_DATE) {
                        val sltDateText = remember(eventDayOffset) {
                            formatEventSearchDateSlt(eventDayOffset)
                        }
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.commerce_grid_search_event_date_slt,
                                LocaleFormatters.isolateBidi(sltDateText),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("grid_search_event_date_readout"),
                        )
                    }
                }

                if (eventDateMode == GridSearchEventDateMode.BY_DATE) {
                    val canStepDays = isConnected && !searchState.searching
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grid_search_event_day_row"),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedActionChip(
                            label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_event_day_previous", "Previous day")),
                            enabled = canStepDays && eventDayOffset > GridSearchFilter.EVENT_DAY_OFFSET_MIN,
                            onClick = {
                                val nextOffset = stepEventDayOffset(eventDayOffset, -1)
                                eventDayOffset = nextOffset
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = nextOffset,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_previous"),
                        )
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.commerce_grid_search_event_day_today),
                            selected = eventDayOffset == 0,
                            enabled = canStepDays,
                            onClick = {
                                eventDayOffset = 0
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = 0,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_today"),
                        )
                        ThemedActionChip(
                            label = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_event_day_next", "Next day")),
                            enabled = canStepDays && eventDayOffset < GridSearchFilter.EVENT_DAY_OFFSET_MAX,
                            onClick = {
                                val nextOffset = stepEventDayOffset(eventDayOffset, 1)
                                eventDayOffset = nextOffset
                                submitSearch(
                                    targetQueryStart = 0,
                                    targetEventDateMode = GridSearchEventDateMode.BY_DATE,
                                    targetEventDayOffset = nextOffset,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_day_next"),
                        )
                    }
                }
            }
        }
    }

    statusMessage?.let { msg ->
        ThemedInlineStatusBanner(
            message = msg,
            tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
            icon = if (statusIsError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.Status.Confirm,
            textStyle = MaterialTheme.typography.labelMedium,
            modifier = Modifier.testTag("grid_search_status_message"),
            bottomAction = if (showExactAlarmSettingsAction) {
                {
                    ThemedButton(
                        onClick = { val _ = EventReminderScheduler.openExactAlarmSettings(ctx) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_exact_alarm_settings_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_exact_alarm_settings_action", "Allow Exact Alarms")))
                    }
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun GridSearchScreenState.InlineDirectorySortChip(
    searchState: GridSearchState,
) {
    val selectedSortLabel = when (tab) {
        GridSearchTab.PLACES -> stringResource(placesSortOrder.labelRes())
        GridSearchTab.EVENTS -> stringResource(eventsSortOrder.labelRes())
        GridSearchTab.GROUPS -> stringResource(groupsSortOrder.labelRes())
        GridSearchTab.CLASSIFIEDS -> stringResource(classifiedsSortOrder.labelRes())
        else -> return
    }
    val isNonDefaultSort = when (tab) {
        GridSearchTab.PLACES -> placesSortOrder != GridSearchSortOrder.DWELL_DESC && placesSortOrder != GridSearchSortOrder.DEFAULT
        GridSearchTab.EVENTS -> eventsSortOrder != GridSearchEventsSortOrder.SOONEST
        GridSearchTab.GROUPS -> groupsSortOrder != GridSearchGroupsSortOrder.MEMBERS_DESC
        GridSearchTab.CLASSIFIEDS -> classifiedsSortOrder != GridSearchClassifiedsSortOrder.LISTING_FEE_DESC
        else -> false
    }
    val selectedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_selected", "Selected"))
    val notSelectedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_not_selected", "Not selected"))
    Box {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.commerce_grid_search_sort_chip, selectedSortLabel),
            icon = LinkpointIcons.Action.Sort,
            active = isNonDefaultSort,
            stateDescription = selectedSortLabel,
            onClick = { sortMenuOpen = true },
            trailingContent = {
                Icon(
                    imageVector = LinkpointIcons.Nav.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("grid_search_sort_chip"),
        )
        ThemedDropdownMenu(
            expanded = sortMenuOpen,
            onDismissRequest = { sortMenuOpen = false },
            modifier = Modifier.testTag("grid_search_sort_menu"),
        ) {
            when (tab) {
                GridSearchTab.PLACES -> {
                    for (order in PLACES_SORT_OPTIONS) {
                        val isSelected = placesSortOrder == order ||
                            (placesSortOrder == GridSearchSortOrder.DEFAULT && order == GridSearchSortOrder.DWELL_DESC)
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes())) },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                sortMenuOpen = false
                                val changed = placesSortOrder != order
                                placesSortOrder = order
                                if (changed && (query.isNotBlank() || searchState.hasSearched)) {
                                    submitSearch(
                                        targetTab = GridSearchTab.PLACES,
                                        targetQueryStart = 0,
                                        targetSortOrder = order,
                                    )
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    stateDescription = if (isSelected) selectedStateLabel else notSelectedStateLabel
                                }
                                .testTag("grid_search_sort_option_places_${order.name.lowercase()}"),
                        )
                    }
                }

                GridSearchTab.EVENTS -> {
                    for (order in GridSearchEventsSortOrder.entries) {
                        val isSelected = eventsSortOrder == order
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes())) },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                sortMenuOpen = false
                                eventsSortOrder = order
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    stateDescription = if (isSelected) selectedStateLabel else notSelectedStateLabel
                                }
                                .testTag("grid_search_sort_option_events_${order.name.lowercase()}"),
                        )
                    }
                }

                GridSearchTab.GROUPS -> {
                    for (order in GridSearchGroupsSortOrder.entries) {
                        val isSelected = groupsSortOrder == order
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes())) },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                sortMenuOpen = false
                                groupsSortOrder = order
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    stateDescription = if (isSelected) selectedStateLabel else notSelectedStateLabel
                                }
                                .testTag("grid_search_sort_option_groups_${order.name.lowercase()}"),
                        )
                    }
                }

                GridSearchTab.CLASSIFIEDS -> {
                    for (order in GridSearchClassifiedsSortOrder.entries) {
                        val isSelected = classifiedsSortOrder == order
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes())) },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                sortMenuOpen = false
                                classifiedsSortOrder = order
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics {
                                    stateDescription = if (isSelected) selectedStateLabel else notSelectedStateLabel
                                }
                                .testTag("grid_search_sort_option_classifieds_${order.name.lowercase()}"),
                        )
                    }
                }

                else -> Unit
            }
        }
    }
}
