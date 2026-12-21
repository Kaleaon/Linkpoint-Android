package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.Locale
import java.util.UUID

internal val PIPBOY_TERMINAL_WIDE_MIN_WIDTH = 600.dp

internal fun resolveLiveFocusedTarget(
    focusedTarget: InventoryTarget?,
    inv: InventoryState,
): InventoryTarget? = when (focusedTarget) {
    null -> null
    is InventoryTarget.Folder -> inv.folders[focusedTarget.folder.id]?.let { InventoryTarget.Folder(it) }
    is InventoryTarget.Item -> inv.findItem(focusedTarget.item.id)?.let { InventoryTarget.Item(it) }
}

@Composable
internal fun PipBoyInventoryCommandBar(
    host: ViewerHost,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    current: UUID,
    currentFolder: InventoryFolder?,
    activePath: List<UUID>,
    libraryMissing: Boolean,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    baseFilterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    recentWindow: RecentTimeWindow,
    sortOrder: InventorySortOrder,
    layoutMode: InventoryLayoutMode,
    filterQuery: String,
    hasActiveSearch: Boolean,
    visible: InventoryVisibleEntries,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    totalCount: Int,
    indexedCount: Int,
    isLoaded: Boolean,
    isConnected: Boolean,
    loading: Boolean,
    mutationBusy: Boolean,
    searchExpanded: Boolean,
    filtersExpanded: Boolean,
    folderActionsMenuExpanded: Boolean,
    onToggleSearch: () -> Unit,
    onToggleFilters: () -> Unit,
    onToggleSort: () -> Unit,
    onNavigateBack: () -> Unit,
    onFilterQueryChange: (String) -> Unit,
    onRecentWindowChange: (RecentTimeWindow) -> Unit,
    onToggleDemosOnly: () -> Unit,
    onRequestDemoTrash: (InventoryActionLogic.DemoTrashPlan) -> Unit,
    onOpenFilterSheet: () -> Unit,
    onClearSearchAndFilters: () -> Unit,
    onFolderActionsMenuExpandedChange: (Boolean) -> Unit,
    onEnterMultiSelect: () -> Unit,
    onToggleLayoutMode: () -> Unit,
    onNewFolder: (UUID) -> Unit,
    onOpenCreateMenu: (UUID) -> Unit,
    onNewNotecard: (UUID) -> Unit,
    onUploadAsset: (UUID) -> Unit,
    onCleanupBrokenLinks: () -> Unit,
    onEmptyTrash: () -> Unit,
    onEmptyLostAndFound: () -> Unit,
    onManualRefresh: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val canNavigateBack = hasActiveSearch ||
        ((filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && activePath.isNotEmpty())
    val chipFilterSelection = remember(filterState, selectedAssetTypes) {
        InventoryChipFilterSelection(filterState = filterState, selectedAssetTypes = selectedAssetTypes)
    }
    val activeFilterCount = chipFilterSelection.activeFilterCount
    val pathText = remember(inv, current, libraryMissing, filterState.tab, visible.isGlobalSearch, visible.isRecentView, currentFolder) {
        when {
            visible.isRecentView -> null

            visible.isGlobalSearch && filterQuery.isNotBlank() -> null

            (filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && !libraryMissing ->
                inv.folderBreadcrumb(current).ifBlank { currentFolder?.name }

            else -> currentFolder?.name
        }
    }
    val fallbackTitle = when {
        visible.isRecentView -> stringResource(R.string.social_info_recent_items)
        visible.isGlobalSearch && filterQuery.isNotBlank() -> stringResource(R.string.social_info_search_results)
        filterState.tab == InventoryTab.WORN -> stringResource(R.string.inventory_section_worn)
        filterState.tab == InventoryTab.INBOX -> stringResource(R.string.inventory_section_received_items)
        filterState.tab == InventoryTab.LIBRARY -> stringResource(R.string.inventory_section_library)
        else -> stringResource(R.string.social_info_inventory_title)
    }
    val displayPath = (pathText ?: fallbackTitle).uppercase(Locale.getDefault())
    val countBadge = when {
        loading || mutationBusy -> "…"

        !isLibraryTab && crawlProgress.isCrawling && crawlProgress.totalFolders > 0 ->
            "${crawlProgress.loadedFolders}/${crawlProgress.totalFolders}"

        isLoaded -> totalCount.toString()

        else -> "—"
    }
    val countAnnouncement = if (isLoaded) {
        val baseCount = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
        val indexedLabel = pluralStringResource(R.plurals.inventory_indexed_count, indexedCount, indexedCount)
        if (visible.isGlobalSearch && filterQuery.isNotBlank()) {
            "$baseCount · $indexedLabel"
        } else {
            baseCount
        }
    } else {
        displayPath
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("inventory_pipboy_command_bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (canNavigateBack) {
                ThemedIconButton(
                    onClick = onNavigateBack,
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_pipboy_back"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (hasActiveSearch) {
                            stringResource(R.string.inventory_share_clear_search_cd)
                        } else {
                            stringResource(R.string.world_world_up)
                        },
                        tint = cs.primary,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (canNavigateBack) 0.dp else 6.dp, end = 2.dp)
                    .semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "$displayPath, $countAnnouncement"
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = displayPath,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = "[$countBadge]",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            val findActive = searchExpanded || filterQuery.isNotBlank()
            PipBoyCommandButton(
                label = stringResource(R.string.inventory_pipboy_cmd_find),
                active = findActive,
                enabled = !mutationBusy,
                onClick = onToggleSearch,
                modifier = Modifier.testTag("inventory_pipboy_find_toggle"),
            )

            PipBoyCommandButton(
                label = stringResource(
                    if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                        R.string.inventory_pipboy_cmd_sort_newest
                    } else {
                        R.string.inventory_pipboy_cmd_sort_alpha
                    },
                ),
                active = sortOrder == InventorySortOrder.NEWEST_FIRST,
                enabled = !mutationBusy,
                onClick = onToggleSort,
                modifier = Modifier.testTag("inventory_sort_toggle"),
            )

            val filterButtonLabel = if (activeFilterCount > 0) {
                stringResource(R.string.inventory_pipboy_cmd_filter_active, activeFilterCount)
            } else {
                stringResource(R.string.inventory_pipboy_cmd_filter)
            }
            PipBoyCommandButton(
                label = filterButtonLabel,
                active = filtersExpanded || activeFilterCount > 0,
                enabled = !mutationBusy,
                onClick = onToggleFilters,
                modifier = Modifier.testTag("inventory_pipboy_filter_toggle"),
            )

            Box {
                ThemedIconButton(
                    onClick = { onFolderActionsMenuExpandedChange(true) },
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_folder_actions_menu"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.inventory_preview_more_actions),
                        tint = cs.primary,
                    )
                }
                val actionFolderId = tabContext.actionFolderId
                val manualRefreshFolderId = tabContext.manualRefreshFolderId
                val isGridMode = layoutMode == InventoryLayoutMode.GRID
                ThemedDropdownMenu(
                    expanded = folderActionsMenuExpanded,
                    onDismissRequest = { onFolderActionsMenuExpandedChange(false) },
                ) {
                    if (!isLibraryTab) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_multi_select_toggle)) },
                            leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null) },
                            enabled = !mutationBusy && (folders.isNotEmpty() || items.isNotEmpty()),
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onEnterMultiSelect()
                            },
                            modifier = Modifier.testTag("inventory_multi_select_toggle"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (isGridMode) {
                                        R.string.inventory_layout_switch_to_list
                                    } else {
                                        R.string.inventory_layout_switch_to_grid
                                    },
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isGridMode) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                                contentDescription = null,
                            )
                        },
                        enabled = !mutationBusy,
                        onClick = {
                            onFolderActionsMenuExpandedChange(false)
                            onToggleLayoutMode()
                        },
                        modifier = Modifier.testTag("inventory_layout_mode_toggle"),
                    )
                    if (tabContext.canCreateInFolder && actionFolderId != null) {
                        ThemedHorizontalDivider()
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_info_new_folder)) },
                            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onNewFolder(actionFolderId)
                            },
                            modifier = Modifier.testTag("inventory_new_folder"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_create_menu)) },
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onOpenCreateMenu(actionFolderId)
                            },
                            modifier = Modifier.testTag("inventory_create_menu"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_new_notecard)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onNewNotecard(actionFolderId)
                            },
                            modifier = Modifier.testTag("inventory_new_notecard"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_upload_local_asset)) },
                            leadingIcon = { Icon(Icons.Filled.CloudUpload, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onUploadAsset(actionFolderId)
                            },
                            modifier = Modifier.testTag("inventory_upload_asset"),
                        )
                        ThemedHorizontalDivider()
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_cleanup_broken_links)) },
                            leadingIcon = { Icon(Icons.Filled.LinkOff, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onCleanupBrokenLinks()
                            },
                            modifier = Modifier.testTag("inventory_menu_broken_links"),
                        )
                    }
                    if (tabContext.canEmptyLostAndFound) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_info_empty_lost_and_found_2)) },
                            leadingIcon = { Icon(Icons.Filled.DeleteSweep, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onEmptyLostAndFound()
                            },
                            modifier = Modifier.testTag("inventory_empty_lost_and_found"),
                        )
                    }
                    if (tabContext.canEmptyTrash) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_info_empty_trash_2)) },
                            leadingIcon = { Icon(Icons.Filled.DeleteSweep, contentDescription = null) },
                            onClick = {
                                onFolderActionsMenuExpandedChange(false)
                                onEmptyTrash()
                            },
                            modifier = Modifier.testTag("inventory_empty_trash"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.commerce_linden_payment_modal_refresh)) },
                        leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                        enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                        onClick = {
                            onFolderActionsMenuExpandedChange(false)
                            if (manualRefreshFolderId != null) {
                                onManualRefresh(manualRefreshFolderId)
                            }
                        },
                        modifier = Modifier.testTag("inventory_refresh"),
                    )
                }
            }
        }

        if (searchExpanded || filterQuery.isNotBlank()) {
            ThemedTextField(
                value = filterQuery,
                onValueChange = onFilterQueryChange,
                enabled = !mutationBusy,
                placeholder = {
                    val allFoldersIndexed = !crawlProgress.isCrawling &&
                        crawlProgress.totalFolders > 0 &&
                        crawlProgress.loadedFolders >= crawlProgress.totalFolders
                    val placeholderRes = if (allFoldersIndexed) {
                        R.string.inventory_search_placeholder
                    } else {
                        R.string.social_info_search_loaded_folders_items
                    }
                    Text(
                        text = stringResource(placeholderRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (filterQuery.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = onClearSearchAndFilters,
                            enabled = !mutationBusy,
                        ) {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.inventory_share_clear_search_cd),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("inventory_search_input"),
            )
        }

        if (filtersExpanded) {
            val filtersLabel = stringResource(R.string.commerce_grid_search_filters)
            val filtersBadgeAnnouncement = if (activeFilterCount > 0) {
                pluralStringResource(R.plurals.inventory_filters_active_cd, activeFilterCount, activeFilterCount)
            } else {
                filtersLabel
            }
            ThemedFlowActionRow(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .testTag("inventory_utility_row"),
            ) {
                if (visible.isRecentView) {
                    for (window in RecentTimeWindow.entries) {
                        ThemedChip(
                            selected = recentWindow == window,
                            enabled = !mutationBusy,
                            onClick = { onRecentWindowChange(window) },
                            label = { Text(stringResource(window.labelRes), maxLines = 1) },
                            shape = look.badgeShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_recent_window_${window.name.lowercase()}"),
                        )
                    }
                }
                if (filterState.tab != InventoryTab.LIBRARY) {
                    ThemedChip(
                        selected = filterState.demosOnly,
                        enabled = !mutationBusy,
                        onClick = onToggleDemosOnly,
                        label = { Text(stringResource(R.string.inventory_demo_filter_chip), maxLines = 1) },
                        leadingIcon = if (filterState.demosOnly) {
                            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_demo_filter_chip"),
                    )
                }
                if (filterState.demosOnly && filterState.tab != InventoryTab.LIBRARY && isConnected) {
                    val demoTrashPlan = remember(inv, visible.folders, visible.items) {
                        val visibleTargets = buildList<InventoryTarget>(visible.folders.size + visible.items.size) {
                            visible.folders.forEach { add(InventoryTarget.Folder(it)) }
                            visible.items.forEach { add(InventoryTarget.Item(it)) }
                        }
                        InventoryActionLogic.planBulkDemoTrash(inv, visibleTargets)
                    }
                    if (!demoTrashPlan.isEmpty) {
                        ThemedChip(
                            selected = false,
                            enabled = !mutationBusy,
                            onClick = { onRequestDemoTrash(demoTrashPlan) },
                            label = {
                                Text(
                                    text = stringResource(R.string.inventory_demo_trash_action, demoTrashPlan.totalTrashableCount),
                                    maxLines = 1,
                                )
                            },
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            shape = look.badgeShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_demo_trash_action"),
                        )
                    }
                }
                ThemedChip(
                    selected = activeFilterCount > 0,
                    enabled = !mutationBusy,
                    onClick = onOpenFilterSheet,
                    label = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            Text(text = filtersLabel, maxLines = 1)
                            if (activeFilterCount > 0) {
                                LinkpointBadge(
                                    count = activeFilterCount,
                                    contentDescription = filtersBadgeAnnouncement,
                                    tag = "inventory_filters_badge",
                                )
                            }
                        }
                    },
                    leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    shape = look.badgeShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = filtersBadgeAnnouncement
                        }
                        .testTag("inventory_filters_button"),
                )
                if (activeFilterCount > 0 || baseFilterState.hasActiveItemFilter || filterQuery.isNotBlank()) {
                    ThemedChip(
                        selected = false,
                        enabled = !mutationBusy,
                        onClick = onClearSearchAndFilters,
                        label = { Text(stringResource(R.string.inventory_multi_select_clear), maxLines = 1) },
                        leadingIcon = { Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filters_clear"),
                    )
                }
            }
        }

        ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.7f))
    }
}

@Composable
private fun PipBoyCommandButton(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bg = if (active) cs.primary else Color.Transparent
    val fg = if (active) cs.onPrimary else cs.primary
    val border = BorderStroke(
        width = look.panelBorder?.width ?: 1.dp,
        color = if (active) cs.primary else cs.primary.copy(alpha = 0.55f),
    )
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .audioClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
            .background(bg)
            .border(border)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "[$label]",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun PipBoyInventoryInspectorPane(
    target: InventoryTarget?,
    inv: InventoryState,
    host: ViewerHost,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    mutationBusy: Boolean,
    isWidePane: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenFolder: (InventoryFolder) -> Unit,
    onOpenItem: (InventoryItem) -> Unit,
    onTeleportLandmark: (InventoryItem) -> Unit,
    onAttachPicker: (InventoryItem) -> Unit,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
    onOpenMoreSheet: (InventoryTarget) -> Unit,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val ctx = LocalContext.current
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitSwapBusy) && !mutationBusy

    fun routeOutcome(
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ) {
        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result, fallbackErrorMessage, successMessage)
        InventoryActionLogic.dispatchOutfitActionOutcome(
            outcome = outcome,
            onNotice = onOutfitNotice,
            onError = onOutfitError,
        )
    }

    val containerModifier = modifier
        .background(cs.surface)
        .testTag(if (isWidePane) "inventory_pipboy_inspector_pane" else "inventory_pipboy_inspector_dock")

    Column(modifier = containerModifier) {
        if (!isWidePane) {
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.85f))
            val toggleCd = stringResource(
                if (expanded) {
                    R.string.inventory_pipboy_inspector_collapse_cd
                } else {
                    R.string.inventory_pipboy_inspector_expand_cd
                },
            )
            val headerTitle = target?.name?.uppercase(Locale.getDefault())
                ?: stringResource(R.string.inventory_pipboy_inspector_no_target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .background(cs.surfaceContainerLow)
                    .audioClickable(role = Role.Button, onClick = onToggleExpanded)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$toggleCd: $headerTitle"
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("inventory_pipboy_inspector_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (target != null) "> $headerTitle" else headerTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (expanded) "[-]" else "[+]",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.inventory_pipboy_inspector_heading),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = cs.primary,
                    maxLines = 1,
                )
                if (target != null) {
                    Text(
                        text = target.name.uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.7f))
        }

        if (isWidePane || expanded) {
            if (target == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isWidePane) Modifier.weight(1f) else Modifier.padding(vertical = 12.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(R.string.inventory_pipboy_inspector_empty),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                val typeValue: String
                val stateValue: String
                val permsValue: String
                val pathValue: String
                val descValue: String

                when (target) {
                    is InventoryTarget.Folder -> {
                        val folder = target.folder
                        typeValue = stringResource(R.string.inventory_pipboy_state_folder)
                        val childCount = InventoryActionLogic.directChildren(inv, folder.id).size +
                            (inv.items[folder.id]?.size ?: 0)
                        stateValue = pluralStringResource(R.plurals.inventory_folder_item_count, childCount, childCount)
                        permsValue = "—"
                        pathValue = inv.folderBreadcrumb(folder.id).ifBlank { "—" }
                        descValue = "—"
                    }

                    is InventoryTarget.Item -> {
                        val item = target.item
                        val targetId = inv.linkTargetId(item)
                        val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                        val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                        val resolvedWearableType = inv.resolveWearableType(item)
                        val attachPoint = if (isAttached) {
                            host.session.resolveAttachmentPointName(targetId)?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        typeValue = InventoryActionLogic.assetTypeLabel(inv, item)
                        stateValue = when {
                            wornEntry != null -> stringResource(
                                R.string.inventory_pipboy_state_worn,
                                stringResource(wornEntry.wearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            isAttached && attachPoint != null -> stringResource(
                                R.string.inventory_pipboy_state_attached_point,
                                attachPoint.uppercase(Locale.getDefault()),
                            )

                            isAttached -> stringResource(R.string.inventory_pipboy_state_attached)

                            resolvedWearableType != null -> stringResource(
                                R.string.inventory_pipboy_state_unequipped,
                                stringResource(resolvedWearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            else -> stringResource(R.string.inventory_pipboy_state_stored)
                        }
                        permsValue = if (item.isLink) {
                            stringResource(R.string.inventory_pipboy_state_link)
                        } else {
                            item.permissionSummary().ifBlank { "—" }
                        }
                        pathValue = inv.folderBreadcrumb(item.parentId).ifBlank { "—" }
                        descValue = item.description.trim().ifBlank { "—" }
                    }
                }

                val detailsModifier = if (isWidePane) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                }

                Column(
                    modifier = detailsModifier.testTag("inventory_pipboy_inspector_fields"),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_type),
                        value = typeValue,
                        tag = "inventory_pipboy_field_type",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_layer),
                        value = stateValue,
                        valueColor = cs.primary,
                        tag = "inventory_pipboy_field_state",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_perms),
                        value = permsValue,
                        tag = "inventory_pipboy_field_perms",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_path),
                        value = pathValue,
                        tag = "inventory_pipboy_field_path",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_desc),
                        value = descValue,
                        maxLines = if (isWidePane) 3 else 1,
                        tag = "inventory_pipboy_field_desc",
                    )
                }

                ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.45f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("inventory_pipboy_inspector_actions"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (target) {
                        is InventoryTarget.Folder -> {
                            PipBoyInspectorActionButton(
                                label = stringResource(R.string.inventory_pipboy_action_open),
                                enabled = !mutationBusy,
                                primary = true,
                                onClick = { onOpenFolder(target.folder) },
                                modifier = Modifier.testTag("inventory_pipboy_action_open"),
                            )
                            if (InventoryActionLogic.canWearFolder(inv, target.folder)) {
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_wear),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, true) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_add),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, false) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_remove),
                                    enabled = canMutateOutfit,
                                    onClick = { onRemoveFolderOutfit(target.folder) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                )
                            }
                        }

                        is InventoryTarget.Item -> {
                            val item = target.item
                            val resolved = inv.resolveItem(item)
                            val targetId = inv.linkTargetId(item)
                            val effectiveType = inv.effectiveAssetType(item)
                            val caps = remember(inv, target) {
                                InventoryActionLogic.capabilitiesFor(inv, target)
                            }
                            when (effectiveType) {
                                InventoryActionLogic.ASSET_CLOTHING,
                                InventoryActionLogic.ASSET_BODY_PART,
                                -> {
                                    val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                                    val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
                                    val takeOffFailedMsg = stringResource(
                                        R.string.inventory_takeoff_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = wornEntry == null,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                routeOutcome(host.session.wearItemResult(item, replace = true)) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.world_drop_wearing_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        if (wt == null || wt.isStackable) {
                                            PipBoyInspectorActionButton(
                                                label = stringResource(R.string.inventory_pipboy_action_add),
                                                enabled = canMutateOutfit,
                                                onClick = {
                                                    val isLibraryItem = inv.isLibraryItem(resolved)
                                                    routeOutcome(host.session.wearItemResult(item, replace = false)) { ok ->
                                                        formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_added_item, item.name)
                                                    }
                                                },
                                                modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                            )
                                        }
                                    }
                                    if (wornEntry != null) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_remove),
                                            enabled = canMutateOutfit,
                                            primary = true,
                                            onClick = {
                                                routeOutcome(
                                                    host.session.takeOffWearableItemResult(wornEntry.itemId),
                                                    takeOffFailedMsg,
                                                ) {
                                                    ctx.getString(R.string.social_info_remove_from_layer, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_OBJECT,
                                InventoryActionLogic.ASSET_MESH,
                                -> {
                                    val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                                    val attachFailedMsg = stringResource(
                                        R.string.inventory_attach_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = !isAttached,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = false)
                                                routeOutcome(res, attachFailedMsg) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_attached_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_add),
                                            enabled = canMutateOutfit,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = true)
                                                routeOutcome(res, attachFailedMsg) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_added_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_attach),
                                            enabled = canMutateOutfit,
                                            onClick = { onAttachPicker(item) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_attach"),
                                        )
                                    }
                                    if (isAttached) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_remove),
                                            enabled = canMutateOutfit,
                                            primary = true,
                                            onClick = {
                                                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                                routeOutcome(host.session.detachInventoryItemResult(targetId, pointName)) {
                                                    ctx.getString(R.string.social_info_detach)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_LANDMARK -> {
                                    PipBoyInspectorActionButton(
                                        label = stringResource(R.string.inventory_pipboy_action_teleport),
                                        enabled = !mutationBusy,
                                        primary = true,
                                        onClick = { onTeleportLandmark(resolved) },
                                        modifier = Modifier.testTag("inventory_pipboy_action_teleport"),
                                    )
                                }

                                InventoryActionLogic.ASSET_NOTECARD,
                                InventoryActionLogic.ASSET_TEXTURE,
                                InventoryActionLogic.ASSET_SCRIPT,
                                InventoryActionLogic.ASSET_SOUND,
                                InventoryActionLogic.ASSET_ANIMATION,
                                InventoryActionLogic.ASSET_LINK_FOLDER,
                                -> {
                                    PipBoyInspectorActionButton(
                                        label = stringResource(R.string.inventory_pipboy_action_open),
                                        enabled = !mutationBusy,
                                        primary = true,
                                        onClick = { onOpenItem(item) },
                                        modifier = Modifier.testTag("inventory_pipboy_action_open"),
                                    )
                                }

                                else -> Unit
                            }
                        }
                    }

                    PipBoyInspectorActionButton(
                        label = stringResource(R.string.inventory_pipboy_action_more),
                        enabled = !mutationBusy,
                        onClick = { onOpenMoreSheet(target) },
                        modifier = Modifier.testTag("inventory_pipboy_action_more"),
                    )
                }
            }
        }
    }
}

private fun formatPipBoyOutfitDetail(
    context: android.content.Context,
    detail: String?,
    isLibraryItem: Boolean,
    fallbackResId: Int,
    itemName: String,
): String = if (isLibraryItem && !detail.isNullOrBlank()) {
    detail
} else {
    context.getString(fallbackResId, itemName)
}

@Composable
private fun PipBoyTelemetryFieldRow(
    label: String,
    value: String,
    tag: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PipBoyInspectorActionButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bg = if (primary) cs.primary else Color.Transparent
    val fg = if (primary) cs.onPrimary else cs.primary
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .audioClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
            .background(bg)
            .border(BorderStroke(look.panelBorder?.width ?: 1.dp, cs.primary.copy(alpha = if (enabled) 0.85f else 0.35f)))
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun PipBoyInventoryThumbTabs(
    entries: List<SubViewEntry>,
    activeSubId: String,
    inboxCount: Int,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surface)
            .testTag("inventory_pipboy_thumb_tabs"),
    ) {
        ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.8f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .selectableGroup()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { entry ->
                val selected = entry.id == activeSubId
                val label = when (entry.id) {
                    "all" -> stringResource(R.string.inventory_tab_all)
                    "recent" -> stringResource(R.string.inventory_tab_recent)
                    "worn" -> stringResource(R.string.inventory_tab_worn)
                    "inbox" -> stringResource(R.string.inventory_tab_inbox)
                    "library" -> stringResource(R.string.inventory_tab_library)
                    else -> entry.label
                }.uppercase(Locale.getDefault())
                val badgeCount = if (entry.id == "inbox") inboxCount else 0

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.navIndicatorShape,
                    containerColor = if (selected) cs.primary else Color.Transparent,
                    contentColor = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                    border = BorderStroke(ruleWidth, if (selected) cs.primary else cs.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                        .audioSelectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(entry.id) },
                        )
                        .testTag("inventory_tab_${entry.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (selected) "> $label" else label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            letterSpacing = 0.8.sp,
                            color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (badgeCount > 0) {
                            LinkpointBadge(
                                count = badgeCount,
                                contentDescription = "$label $badgeCount",
                                tag = "inventory_tab_inbox_badge",
                            )
                        }
                    }
                }
            }
        }
    }
}
