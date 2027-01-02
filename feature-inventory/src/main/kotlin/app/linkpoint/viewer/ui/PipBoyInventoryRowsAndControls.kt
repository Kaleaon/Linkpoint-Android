package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun InventorySearchInputAndUtilityRow(
    host: ViewerHost,
    uiState: InventoryUiState,
    inv: InventoryState,
    isConnected: Boolean,
    crawlProgress: InventoryCrawlProgress,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    filterState: InventoryFilterState,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    visible: InventoryVisibleEntries,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var isSearchFocused by remember { mutableStateOf(false) }
    with(uiState) {
        ThemedTextField(
            value = filterQuery,
            onValueChange = {
                clearActiveSelection()
                onFilterQueryChange(it)
            },
            enabled = !mutationBusy,
            accessibilityLabel = stringResource(FeatureInventoryR.string.offline_hub_inventory_search_label),
            placeholder = {
                val allFoldersIndexed = !crawlProgress.isCrawling &&
                    crawlProgress.totalFolders > 0 &&
                    crawlProgress.loadedFolders >= crawlProgress.totalFolders
                val placeholderRes = if (allFoldersIndexed) {
                    FeatureInventoryR.string.inventory_search_placeholder
                } else {
                    FeatureInventoryR.string.social_info_search_loaded_folders_items
                }
                Text(
                    text = stringResource(placeholderRes),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (filterQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { clearSearchAndFilters() },
                        enabled = !mutationBusy,
                    ) {
                        Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(FeatureInventoryR.string.inventory_share_clear_search_cd))
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                .onFocusChanged { isSearchFocused = it.hasFocus }
                .worldTextInputFocus(host.worldInput)
                .testTag("inventory_search_input"),
        )
        if (isSearchFocused || filterQuery.isNotEmpty() || filterState.searchScope != InventorySearchScope.ALL) {
            InventorySearchScopeChipStrip(
                selectedScope = filterState.searchScope,
                enabled = !mutationBusy,
                onSelectScope = { scope ->
                    clearActiveSelection()
                    baseFilterState = baseFilterState.copy(searchScope = scope)
                },
            )
        }
        InventoryUtilityChipRow(
            uiState = uiState,
            inv = inv,
            isConnected = isConnected,
            filterState = filterState,
            clearActiveSelection = clearActiveSelection,
            clearSearchAndFilters = clearSearchAndFilters,
            visible = visible,
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }
}

@Composable
fun InventoryUtilityChipRow(
    uiState: InventoryUiState,
    inv: InventoryState,
    isConnected: Boolean,
    filterState: InventoryFilterState,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    visible: InventoryVisibleEntries,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp,
) {
    with(uiState) {
        // Compact utility row: Time window chips (in Recent mode) + Sort toggle + badged Filters + Clear
        val chipFilterSelection = remember(filterState, selectedAssetTypes) {
            InventoryChipFilterSelection(filterState = filterState, selectedAssetTypes = selectedAssetTypes)
        }
        val activeFilterCount = chipFilterSelection.activeFilterCount
        val filtersLabel = stringResource(UiComponentsR.string.commerce_grid_search_filters)
        val filtersBadgeAnnouncement = if (activeFilterCount > 0) {
            pluralStringResource(FeatureInventoryR.plurals.inventory_filters_active_cd, activeFilterCount, activeFilterCount)
        } else {
            filtersLabel
        }
        ThemedFlowActionRow(
            modifier = Modifier
                .padding(horizontal = horizontalPadding, vertical = 2.dp)
                .testTag("inventory_utility_row"),
        ) {
            if (visible.isRecentView) {
                for (window in RecentTimeWindow.entries) {
                    val selected = recentWindow == window
                    ThemedChip(
                        selected = selected,
                        enabled = !mutationBusy,
                        onClick = {
                            clearActiveSelection()
                            recentWindow = window
                        },
                        label = { Text(stringResource(window.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shape = LocalLinkpointLook.current.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_recent_window_${window.name.lowercase()}"),
                    )
                }
            }
            ThemedChip(
                selected = sortOrder == InventorySortOrder.NEWEST_FIRST,
                enabled = !mutationBusy,
                onClick = {
                    sortOrder = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                        InventorySortOrder.NAME_ASC
                    } else {
                        InventorySortOrder.NEWEST_FIRST
                    }
                },
                label = {
                    Text(
                        text = stringResource(
                            if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                                FeatureInventoryR.string.social_info_inventory_sort_newest
                            } else {
                                FeatureInventoryR.string.social_info_inventory_sort_alpha
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                            LinkpointIcons.Nav.ArrowDownward
                        } else {
                            LinkpointIcons.Action.SortAlpha
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = LocalLinkpointLook.current.badgeShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sort_toggle"),
            )
            if (filterState.tab != InventoryTab.LIBRARY) {
                ThemedChip(
                    selected = filterState.demosOnly,
                    enabled = !mutationBusy,
                    onClick = {
                        clearActiveSelection()
                        val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                            .toggleDemosOnly()
                        baseFilterState = next.filterState
                        selectedAssetTypes = next.selectedAssetTypes
                    },
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_demo_filter_chip), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = if (filterState.demosOnly) {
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
                    shape = LocalLinkpointLook.current.badgeShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_demo_filter_chip"),
                )
            }
            if (InventoryActionLogic.shouldShowBulkDemoTrashAction(filterState, isConnected)) {
                val demoTrashPlan = remember(inv, visible.folders, visible.items, wornWearables, wornAttachmentIds) {
                    val visibleTargets = buildList<InventoryTarget>(visible.folders.size + visible.items.size) {
                        visible.folders.forEach { add(InventoryTarget.Folder(it)) }
                        visible.items.forEach { add(InventoryTarget.Item(it)) }
                    }
                    InventoryActionLogic.planBulkDemoTrash(
                        state = inv,
                        targets = visibleTargets,
                        activeWornItemIds = inv.activeWornItemIds(
                            wornWearables = wornWearables,
                            wornAttachmentIds = wornAttachmentIds,
                        ),
                    )
                }
                if (!demoTrashPlan.isEmpty) {
                    ThemedActionChip(
                        enabled = !mutationBusy,
                        onClick = { pendingDemoTrashPlan = demoTrashPlan },
                        label = {
                            Text(
                                text = stringResource(FeatureInventoryR.string.inventory_demo_trash_action, demoTrashPlan.totalTrashableCount),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        shape = LocalLinkpointLook.current.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_demo_trash_action"),
                    )
                }
            }
            ThemedChip(
                selected = activeFilterCount > 0,
                enabled = !mutationBusy,
                onClick = { showFilterSheet = true },
                label = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(text = filtersLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (activeFilterCount > 0) {
                            LinkpointBadge(
                                count = activeFilterCount,
                                contentDescription = filtersBadgeAnnouncement,
                                tag = "inventory_filters_badge",
                            )
                        }
                    }
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.SlidersHorizontal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = LocalLinkpointLook.current.badgeShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = filtersBadgeAnnouncement
                    }
                    .testTag("inventory_filters_button"),
                playInteractionSound = false,
            )
            if (activeFilterCount > 0) {
                ThemedActionChip(
                    enabled = !mutationBusy,
                    onClick = { clearSearchAndFilters() },
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_multi_select_clear), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    shape = LocalLinkpointLook.current.badgeShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filters_clear"),
                )
            }
        }
    }
}

@Composable
fun PipBoyFolderRow(
    folder: InventoryFolder,
    parentPath: String?,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    isPipBoyInverted: Boolean,
    busy: Boolean,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
    highlightedName: AnnotatedString = AnnotatedString(folder.name),
    isUserProtected: Boolean = false,
    showSuitcaseBadge: Boolean = false,
    tagEntry: InventoryItemTagEntry? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = LocalLinkpointLook.current.highContrast,
    )
    val fgColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurface
    val secondaryColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurfaceVariant
    val accentColor = if (isPipBoyInverted) cs.onPrimary else cs.primary
    val folderIcon = if (showSuitcaseBadge) {
        LinkpointIcons.Inventory.FolderFavorites
    } else {
        LinkpointIcons.Inventory.Folder
    }
    SafeListItem(
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = highlightedName,
                    color = fgColor,
                    fontWeight = if (isPipBoyInverted) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showSuitcaseBadge) {
                    val badgeContentColor = if (isPipBoyInverted) contrastTokens.invertedBadgeContent else accentColor
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = if (isPipBoyInverted) {
                            contrastTokens.invertedBadgeFill
                        } else {
                            cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
                        },
                        contentColor = badgeContentColor,
                        borderColor = if (isPipBoyInverted) contrastTokens.invertedBadgeBorder else contrastTokens.badgeBorder,
                        modifier = Modifier.testTag("inventory_suitcase_badge_${folder.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = density.compactSpacing,
                                vertical = 2.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.Package,
                                contentDescription = stringResource(FeatureInventoryR.string.inventory_suitcase_badge_cd),
                                tint = badgeContentColor,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(FeatureInventoryR.string.inventory_suitcase_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeContentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        supportingContent = if (parentPath != null || (tagEntry != null && !tagEntry.isEmpty)) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                    if (parentPath != null) {
                        Text(
                            text = parentPath,
                            color = secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (tagEntry != null && !tagEntry.isEmpty) {
                        InventoryItemTagBadgesRow(
                            entry = tagEntry,
                            invertedOnPrimary = isPipBoyInverted,
                        )
                    }
                }
            }
        } else {
            null
        },
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                PipBoyTerminalPromptPrefix(
                    glyph = if (isPipBoyInverted) ">" else " ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    testTagValue = if (isPipBoyInverted) "inventory_pipboy_cursor" else null,
                )
                if (isMultiSelectMode) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
                Icon(
                    imageVector = folderIcon,
                    contentDescription = stringResource(FeatureInventoryR.string.notecard_asset_type_folder),
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        trailingContent = if (isMultiSelectMode) {
            if (isUserProtected) {
                {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd),
                        tint = accentColor,
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("inventory_folder_protected_icon_${folder.id}"),
                    )
                }
            } else {
                null
            }
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    if (isUserProtected) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd),
                            tint = accentColor,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag("inventory_folder_protected_icon_${folder.id}"),
                        )
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(FeatureInventoryR.string.social_info_folder_actions),
                        entityName = folder.name,
                        enabled = !busy,
                        tint = fgColor,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = if (isPipBoyInverted) cs.primary else Color.Transparent,
        contentColor = fgColor,
        verticalPadding = 4.dp,
        minHeight = PIP_BOY_MIN_TOUCH_TARGET,
        modifier = modifier,
    )
}

@Composable
fun PipBoyItemRow(
    item: InventoryItem,
    subtitle: String,
    leadingIcon: ImageVector?,
    isWorn: Boolean,
    isAttached: Boolean,
    hasWornWearable: Boolean,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    isPipBoyInverted: Boolean,
    busy: Boolean,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
    highlightedName: AnnotatedString = AnnotatedString(item.name),
    highlightedSubtitle: AnnotatedString = AnnotatedString(subtitle),
    tagEntry: InventoryItemTagEntry? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = LocalLinkpointLook.current.highContrast,
    )
    val fgColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurface
    val secondaryColor = when {
        isPipBoyInverted -> cs.onPrimary
        isWorn -> cs.primary
        else -> cs.onSurfaceVariant
    }
    SafeListItem(
        headlineContent = {
            Text(
                text = highlightedName,
                color = fgColor,
                fontWeight = if (isPipBoyInverted) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            if (tagEntry != null && !tagEntry.isEmpty) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = highlightedSubtitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = secondaryColor,
                    )
                    InventoryItemTagBadgesRow(
                        entry = tagEntry,
                        invertedOnPrimary = isPipBoyInverted,
                    )
                }
            } else {
                Text(
                    text = highlightedSubtitle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = secondaryColor,
                )
            }
        },
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                PipBoyTerminalPromptPrefix(
                    glyph = if (isPipBoyInverted) ">" else " ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    testTagValue = if (isPipBoyInverted) "inventory_pipboy_cursor" else null,
                )
                if (isMultiSelectMode) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
                if (leadingIcon != null) {
                    Icon(
                        leadingIcon,
                        contentDescription = null,
                        tint = secondaryColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        trailingContent = if (isMultiSelectMode) {
            null
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (isAttached && !hasWornWearable) {
                        val badgeContentColor = if (isPipBoyInverted) contrastTokens.invertedBadgeContent else cs.primary
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = LocalLinkpointLook.current.badgeShape,
                            containerColor = if (isPipBoyInverted) {
                                contrastTokens.invertedBadgeFill
                            } else {
                                cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
                            },
                            contentColor = badgeContentColor,
                            borderColor = if (isPipBoyInverted) contrastTokens.invertedBadgeBorder else contrastTokens.badgeBorder,
                            modifier = Modifier.testTag("inventory_item_attached_badge"),
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.social_info_attached_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeContentColor,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                            )
                        }
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(FeatureInventoryR.string.social_info_item_actions),
                        entityName = item.name,
                        enabled = !busy,
                        tint = fgColor,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = if (isPipBoyInverted) cs.primary else Color.Transparent,
        contentColor = fgColor,
        verticalPadding = 4.dp,
        minHeight = PIP_BOY_MIN_TOUCH_TARGET,
        modifier = modifier,
    )
}
