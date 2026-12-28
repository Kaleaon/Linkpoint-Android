package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointFieldLabel
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.retroInputWell
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
internal fun InventoryHeaderAndBreadcrumbs(
    uiState: InventoryUiState,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    filterQuery: String,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    hasActiveSearch: Boolean,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    activePath: List<UUID>,
    libraryMissing: Boolean,
    current: UUID,
    currentFolder: InventoryFolder?,
    visible: InventoryVisibleEntries,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    totalCount: Int,
    indexedCount: Int,
    isLoaded: Boolean,
    isConnected: Boolean = true,
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    onNavigateBack: () -> Unit = {},
    onNavigateForward: () -> Unit = {},
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    triggerManualRefresh: (UUID) -> Unit,
) {
    with(uiState) {
        if (selectionState.isMultiSelectMode) {
            InventoryMultiSelectToolbar(
                uiState = uiState,
                inv = inv,
                folders = folders,
                items = items,
            )
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp, top = 2.dp),
            ) {
                // Toolbar can render up to 10 48dp icon buttons (480dp) plus an optional 48dp up
                // button and the title/count column; wrap below 680dp or at large font scales so
                // the title and buttons never collapse on tablet split panes.
                val isCompactHeader = rememberShouldUseCompactHeaderLayout(maxWidth)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasActiveSearch || ((filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && activePath.isNotEmpty())) {
                            ThemedIconButton(
                                onClick = {
                                    if (hasActiveSearch) {
                                        clearSearchAndFilters()
                                    } else if (isLibraryTab) {
                                        clearActiveSelection()
                                        onLibraryPathChange(libraryPath.dropLast(1))
                                    } else {
                                        clearActiveSelection()
                                        onPathChange(path.dropLast(1))
                                    }
                                },
                                enabled = !mutationBusy,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    LinkpointIcons.Nav.Back,
                                    contentDescription = if (hasActiveSearch) {
                                        stringResource(R.string.inventory_share_clear_search_cd)
                                    } else {
                                        stringResource(R.string.world_world_up)
                                    },
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, end = 4.dp)
                                .weight(1f),
                        ) {
                            Text(
                                text = when {
                                    visible.isRecentView -> stringResource(R.string.social_info_recent_items)

                                    filterState.tab == InventoryTab.LIBRARY && !visible.isGlobalSearch ->
                                        currentFolder?.name ?: stringResource(R.string.inventory_section_library)

                                    filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch && path.isNotEmpty() ->
                                        currentFolder?.name ?: stringResource(R.string.social_info_inventory_title)

                                    visible.isGlobalSearch && filterQuery.isNotBlank() ->
                                        stringResource(R.string.social_info_search_results)

                                    else -> stringResource(R.string.social_info_inventory_title)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (loading || mutationBusy) {
                                LinkpointLoadingState(
                                    layout = LinkpointLoadingLayout.Inline,
                                    size = 14.dp,
                                    label = stringResource(R.string.loading_folder_contents),
                                )
                            } else if (!isLibraryTab && crawlProgress.isCrawling && crawlProgress.totalFolders > 0) {
                                Text(
                                    text = stringResource(
                                        R.string.inventory_indexing_progress,
                                        crawlProgress.loadedFolders,
                                        crawlProgress.totalFolders,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (isLoaded) {
                                val baseCount = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
                                val indexedLabel = pluralStringResource(R.plurals.inventory_indexed_count, indexedCount, indexedCount)
                                val countAnnouncement = if (isLibraryTab) {
                                    baseCount
                                } else if (filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch) {
                                    baseCount
                                } else if (visible.isGlobalSearch && filterQuery.isNotBlank()) {
                                    "$baseCount · $indexedLabel"
                                } else {
                                    indexedLabel
                                }
                                Text(
                                    text = countAnnouncement,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = countAnnouncement
                                    },
                                )
                            }
                        }
                        if (!isCompactHeader) {
                            InventoryHeaderToolbarActions(
                                uiState = uiState,
                                isLibraryTab = isLibraryTab,
                                isConnected = isConnected,
                                canGoBack = canGoBack,
                                canGoForward = canGoForward,
                                onNavigateBack = onNavigateBack,
                                onNavigateForward = onNavigateForward,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                tabContext = tabContext,
                                folders = folders,
                                items = items,
                                triggerManualRefresh = triggerManualRefresh,
                            )
                        }
                    }
                    if (isCompactHeader) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            InventoryHeaderToolbarActions(
                                uiState = uiState,
                                isLibraryTab = isLibraryTab,
                                isConnected = isConnected,
                                canGoBack = canGoBack,
                                canGoForward = canGoForward,
                                onNavigateBack = onNavigateBack,
                                onNavigateForward = onNavigateForward,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                tabContext = tabContext,
                                folders = folders,
                                items = items,
                                triggerManualRefresh = triggerManualRefresh,
                            )
                        }
                    }
                }
            }
        }
        val breadcrumbFolders = remember(inv, current, libraryMissing) {
            if (libraryMissing) emptyList() else inv.folderBreadcrumbFolders(current)
        }
        if ((filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && breadcrumbFolders.isNotEmpty()) {
            val breadcrumbScroll = rememberScrollState()
            LaunchedEffect(current, breadcrumbFolders.size) {
                breadcrumbScroll.animateScrollTo(breadcrumbScroll.maxValue)
            }
            val breadcrumbText = remember(inv, current, libraryMissing) {
                if (libraryMissing) "" else inv.folderBreadcrumb(current)
            }
            val breadcrumbCd = stringResource(R.string.social_info_current_folder_path_cd, breadcrumbText)
            FocusableHorizontalStrip(
                scrollState = breadcrumbScroll,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = breadcrumbCd }
                    .testTag("inventory_breadcrumb_row"),
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    (LocalLinkpointLook.current.densityTokens.listSpacing / 2).coerceIn(2.dp, 6.dp),
                ),
            ) {
                breadcrumbFolders.forEachIndexed { index, folder ->
                    val isCurrentSegment = index == breadcrumbFolders.lastIndex
                    if (index > 0) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .stripFocusableItem()
                            .themedEnabledState(!mutationBusy)
                            .audioClickable(enabled = !mutationBusy, role = Role.Button) {
                                clearActiveSelection()
                                if (hasActiveSearch) {
                                    clearSearchAndFilters()
                                }
                                if (isLibraryTab) {
                                    onLibraryPathChange(inv.navigationPathTo(folder.id))
                                } else {
                                    onPathChange(inv.navigationPathTo(folder.id))
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("inventory_breadcrumb_${folder.id}"),
                    ) {
                        Text(
                            text = folder.name.ifBlank {
                                stringResource(
                                    if (isLibraryTab) {
                                        R.string.inventory_section_library
                                    } else {
                                        R.string.social_info_my_inventory
                                    },
                                )
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isCurrentSegment) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isCurrentSegment) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryHeaderToolbarActions(
    uiState: InventoryUiState,
    isLibraryTab: Boolean,
    isConnected: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    triggerManualRefresh: (UUID) -> Unit,
) {
    val inventoryHostContext = LocalInventoryHostContext.current
    with(uiState) {
        val toggleDualPane = inventoryHostContext.onToggleDualPane
        if (inventoryHostContext.canToggleDualPane && toggleDualPane != null) {
            ThemedIconButton(
                onClick = toggleDualPane,
                enabled = !mutationBusy,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_dual_pane_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Layout.Workspace,
                    contentDescription = stringResource(
                        if (inventoryHostContext.isDualPaneActive) {
                            R.string.inventory_dual_pane_disable_cd
                        } else {
                            R.string.inventory_dual_pane_enable_cd
                        },
                    ),
                    tint = if (inventoryHostContext.isDualPaneActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        LocalContentColor.current
                    },
                )
            }
        }
        ThemedIconButton(
            onClick = onNavigateBack,
            enabled = !mutationBusy && canGoBack,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("inventory_nav_back"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronLeft,
                contentDescription = stringResource(R.string.inventory_nav_back_cd),
            )
        }
        ThemedIconButton(
            onClick = onNavigateForward,
            enabled = !mutationBusy && canGoForward,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("inventory_nav_forward"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = stringResource(R.string.inventory_nav_forward_cd),
            )
        }
        if (!isLibraryTab) {
            ThemedUndoRedoHeaderActions(
                canUndo = !mutationBusy && isConnected && canUndo,
                canRedo = !mutationBusy && isConnected && canRedo,
                onUndo = onUndo,
                onRedo = onRedo,
                undoTestTag = "inventory_undo_button",
                redoTestTag = "inventory_redo_button",
            )
            ThemedIconButton(
                onClick = { showProtectedFoldersSheet = true },
                enabled = !mutationBusy,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_protected_folders_button"),
            ) {
                Icon(
                    LinkpointIcons.System.PermissionsShield,
                    contentDescription = stringResource(R.string.inventory_protected_folders_title),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            ThemedIconButton(
                onClick = { selectionState = selectionState.enterMultiSelect() },
                enabled = !mutationBusy && (folders.isNotEmpty() || items.isNotEmpty()),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_multi_select_toggle"),
            ) {
                Icon(
                    Icons.Filled.Checklist,
                    contentDescription = stringResource(R.string.inventory_multi_select_toggle),
                )
            }
        }
        val isGridMode = layoutMode == InventoryLayoutMode.GRID
        ThemedIconButton(
            onClick = {
                layoutMode = if (isGridMode) {
                    InventoryLayoutMode.LIST
                } else {
                    InventoryLayoutMode.GRID
                }
            },
            enabled = !mutationBusy,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("inventory_layout_mode_toggle"),
        ) {
            Icon(
                imageVector = if (isGridMode) {
                    LinkpointIcons.Layout.ViewList
                } else {
                    LinkpointIcons.Nav.TilesGrid
                },
                contentDescription = stringResource(
                    if (isGridMode) {
                        R.string.inventory_layout_switch_to_list
                    } else {
                        R.string.inventory_layout_switch_to_grid
                    },
                ),
            )
        }
        val manualRefreshFolderId = tabContext.manualRefreshFolderId
        if (tabContext.canEmptyLostAndFound) {
            ThemedIconButton(
                onClick = { confirmEmptyLostAndFound = true },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_empty_lost_and_found"),
            ) {
                Icon(
                    LinkpointIcons.Action.ClearList,
                    contentDescription = stringResource(R.string.social_info_empty_lost_and_found_2),
                )
            }
        }
        if (tabContext.canEmptyTrash) {
            ThemedIconButton(
                onClick = {
                    if (manualRefreshFolderId != null) {
                        triggerManualRefresh(manualRefreshFolderId)
                    }
                },
                enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_refresh"),
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh))
            }
        } else if (tabContext.canCreateInFolder) {
            val actionFolderId = tabContext.actionFolderId
            if (actionFolderId != null) {
                ThemedIconButton(
                    onClick = {
                        newFolderName = ""
                        createFolderParentId = actionFolderId
                    },
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_toolbar_new_folder"),
                ) {
                    Icon(
                        LinkpointIcons.Inventory.FolderCreate,
                        contentDescription = stringResource(R.string.social_info_new_folder),
                    )
                }
                ThemedIconButton(
                    onClick = {
                        createMenuStateHolder.value = InventoryCreateMenuState(
                            folderId = actionFolderId,
                            initialPage = InventoryCreateMenuPage.ROOT,
                        )
                    },
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_create_menu"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Add,
                        contentDescription = stringResource(R.string.inventory_create_menu),
                    )
                }
                Box {
                    ThemedIconButton(
                        onClick = { folderActionsMenuExpanded = true },
                        enabled = !mutationBusy,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_folder_actions_menu"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.MoreVertical,
                            contentDescription = stringResource(R.string.inventory_preview_more_actions),
                        )
                    }
                    ThemedDropdownMenu(
                        expanded = folderActionsMenuExpanded,
                        onDismissRequest = { folderActionsMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_info_new_folder)) },
                            leadingIcon = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                newFolderName = ""
                                createFolderParentId = actionFolderId
                            },
                            modifier = Modifier.testTag("inventory_new_folder"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_new_notecard)) },
                            leadingIcon = { Icon(LinkpointIcons.Inventory.NoteAdd, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                notecardEditorMode = NotecardEditMode.Create(actionFolderId)
                            },
                            modifier = Modifier.testTag("inventory_new_notecard"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_upload_local_asset)) },
                            leadingIcon = { Icon(LinkpointIcons.System.CloudUpload, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                uploadTargetFolderId = actionFolderId
                                showAssetUpload = true
                            },
                            modifier = Modifier.testTag("inventory_upload_asset"),
                        )
                        ThemedHorizontalDivider()
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_protected_folders_title)) },
                            leadingIcon = { Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                showProtectedFoldersSheet = true
                            },
                            modifier = Modifier.testTag("inventory_menu_protected_folders"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_hygiene_menu_item)) },
                            leadingIcon = { Icon(LinkpointIcons.Action.ClearCache, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                showInventoryHygieneSheet = true
                            },
                            modifier = Modifier.testTag("inventory_menu_hygiene"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_cleanup_broken_links)) },
                            leadingIcon = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                linkManagerRequest = LinkManagerLaunchRequest(
                                    initialTab = LinkManagerTab.BROKEN_LINKS,
                                    source = null,
                                )
                            },
                            modifier = Modifier.testTag("inventory_menu_broken_links"),
                        )
                        if (inventoryHostContext.onOpenNewWindow != null || inventoryHostContext.onCloseAllWindows != null) {
                            ThemedHorizontalDivider()
                            inventoryHostContext.onOpenNewWindow?.let { onOpenNewWindow ->
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.inventory_menu_new_window)) },
                                    leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                                    enabled = !mutationBusy && inventoryHostContext.canOpenNewWindow,
                                    onClick = {
                                        folderActionsMenuExpanded = false
                                        onOpenNewWindow()
                                    },
                                    modifier = Modifier.testTag("inventory_menu_new_window"),
                                )
                            }
                            inventoryHostContext.onCloseAllWindows?.let { onCloseAllWindows ->
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.inventory_menu_close_all_windows)) },
                                    leadingIcon = { Icon(LinkpointIcons.Action.Close, contentDescription = null) },
                                    enabled = !mutationBusy && inventoryHostContext.hasMultipleWindows,
                                    onClick = {
                                        folderActionsMenuExpanded = false
                                        onCloseAllWindows()
                                    },
                                    modifier = Modifier.testTag("inventory_menu_close_all_windows"),
                                )
                            }
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.commerce_linden_payment_modal_refresh)) },
                            leadingIcon = { Icon(LinkpointIcons.Action.Refresh, contentDescription = null) },
                            enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                            onClick = {
                                folderActionsMenuExpanded = false
                                if (manualRefreshFolderId != null) {
                                    triggerManualRefresh(manualRefreshFolderId)
                                }
                            },
                            modifier = Modifier.testTag("inventory_refresh"),
                        )
                    }
                }
            } else {
                ThemedIconButton(
                    onClick = {
                        if (manualRefreshFolderId != null) {
                            triggerManualRefresh(manualRefreshFolderId)
                        }
                    },
                    enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_refresh"),
                ) {
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh))
                }
            }
        } else {
            ThemedIconButton(
                onClick = {
                    if (manualRefreshFolderId != null) {
                        triggerManualRefresh(manualRefreshFolderId)
                    }
                },
                enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_refresh"),
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh))
            }
        }
        inventoryHostContext.onCollapseSidePane?.let { onCollapseSidePane ->
            SidePaneCollapseButton(
                onCollapse = onCollapseSidePane,
                icon = inventoryHostContext.collapseIcon ?: LinkpointIcons.Nav.ChevronRight,
            )
        }
    }
}

@Composable
private fun InventoryMultiSelectToolbar(
    uiState: InventoryUiState,
    inv: InventoryState,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
) {
    with(uiState) {
        val selectableVisibleIds = remember(inv, folders, items) {
            buildList {
                folders.forEach { folder ->
                    if (!InventoryActionLogic.isProtectedForBulkDelete(inv, folder)) {
                        add(folder.id)
                    }
                }
                items.forEach { add(it.id) }
            }
        }
        val selectAllLabel = stringResource(R.string.inventory_multi_select_select_all)
        val clearSelectionLabel = stringResource(R.string.inventory_multi_select_clear)
        val selectAllEnabled = !mutationBusy && selectableVisibleIds.isNotEmpty()
        val clearActions = if (selectionState.hasSelection) {
            listOf(
                AdaptiveActionItem(
                    label = clearSelectionLabel,
                    icon = LinkpointIcons.Action.Close,
                    enabled = !mutationBusy,
                    onClick = { selectionState = selectionState.clearSelection() },
                    testTag = "inventory_multi_select_clear",
                    inlineContent = {
                        ThemedButton(
                            onClick = { selectionState = selectionState.clearSelection() },
                            enabled = !mutationBusy,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_multi_select_clear"),
                        ) {
                            Text(
                                text = clearSelectionLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                ),
            )
        } else {
            emptyList()
        }
        AdaptiveHeaderActionBar(
            modifier = Modifier.testTag("inventory_multi_select_toolbar"),
            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 2.dp),
            leadingAction = {
                ThemedIconButton(
                    onClick = { selectionState = selectionState.exitMultiSelect() },
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_multi_select_close"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.inventory_multi_select_done),
                    )
                }
            },
            title = {
                Text(
                    text = pluralStringResource(
                        R.plurals.inventory_multi_select_count,
                        selectionState.selectedCount,
                        selectionState.selectedCount,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .testTag("inventory_multi_select_count"),
                )
            },
            primaryAction = AdaptiveActionItem(
                label = selectAllLabel,
                icon = LinkpointIcons.Action.SelectAll,
                enabled = selectAllEnabled,
                onClick = { selectionState = selectionState.selectAll(selectableVisibleIds) },
                testTag = "inventory_multi_select_select_all",
                inlineContent = {
                    ThemedButton(
                        onClick = { selectionState = selectionState.selectAll(selectableVisibleIds) },
                        enabled = selectAllEnabled,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_multi_select_select_all"),
                    ) {
                        Icon(LinkpointIcons.Action.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = selectAllLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            ),
            compactPrimaryActionContent = {
                ThemedIconButton(
                    onClick = { selectionState = selectionState.selectAll(selectableVisibleIds) },
                    enabled = selectAllEnabled,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_multi_select_select_all"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.SelectAll,
                        contentDescription = selectAllLabel,
                    )
                }
            },
            secondaryActions = clearActions,
            overflowButtonTestTag = "inventory_multi_select_more_button",
            overflowMenuTestTag = "inventory_multi_select_more_menu",
        )
    }
}

@Composable
internal fun InventoryInlineTabStrip(
    activeSubView: String,
    enabled: Boolean,
    onSelectSubView: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabEntries = listOf(
        "all" to R.string.inventory_tab_all,
        "recent" to R.string.inventory_tab_recent,
        "worn" to R.string.inventory_tab_worn,
        "inbox" to R.string.inventory_tab_inbox,
        "library" to R.string.inventory_tab_library,
    )
    val scrollState = rememberScrollState()
    val itemSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    FocusableHorizontalStrip(
        scrollState = scrollState,
        modifier = modifier
            .fillMaxWidth()
            .testTag("inventory_inline_tabs"),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((key, labelRes) in tabEntries) {
            val selected = activeSubView == key
            ThemedChip(
                label = stringResource(labelRes),
                active = selected,
                selected = selected,
                enabled = enabled,
                onClick = { onSelectSubView(key) },
                modifier = Modifier
                    .stripFocusableItem()
                    .testTag("inventory_inline_tab_$key"),
            )
        }
    }
}

@Composable
internal fun ClassicInventoryStickyToolbar(
    host: ViewerHost,
    uiState: InventoryUiState,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    hasActiveSearch: Boolean,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    activePath: List<UUID>,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    isConnected: Boolean = true,
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    onNavigateBack: () -> Unit = {},
    onNavigateForward: () -> Unit = {},
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    triggerManualRefresh: (UUID) -> Unit,
) {
    with(uiState) {
        if (selectionState.isMultiSelectMode) {
            InventoryMultiSelectToolbar(
                uiState = uiState,
                inv = inv,
                folders = folders,
                items = items,
            )
            return
        }
        val cs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val allFoldersIndexed = !crawlProgress.isCrawling &&
            crawlProgress.totalFolders > 0 &&
            crawlProgress.loadedFolders >= crawlProgress.totalFolders
        val placeholderText = stringResource(
            if (allFoldersIndexed) {
                R.string.inventory_search_placeholder
            } else {
                R.string.social_info_search_loaded_folders_items
            },
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inventory_sticky_toolbar"),
        ) {
            val toolbarMaxWidth = maxWidth
            val isCompactToolbar = toolbarMaxWidth < 460.dp
            val inventoryHostContext = LocalInventoryHostContext.current
            val compactHostActionCount =
                (if (inventoryHostContext.canToggleDualPane && inventoryHostContext.onToggleDualPane != null) 1 else 0) +
                    (if (inventoryHostContext.onCollapseSidePane != null) 1 else 0)
            val stackCompactToolbarActions = isCompactToolbar && (
                toolbarMaxWidth < 320.dp ||
                    (
                        compactHostActionCount > 0 &&
                            toolbarMaxWidth < (292.dp + 48.dp * compactHostActionCount)
                        )
                )
            val stackToolbarActions = !isCompactToolbar &&
                toolbarMaxWidth < (if (inventoryHostContext.onCollapseSidePane != null) 728.dp else 680.dp)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val showBackOrClear = hasActiveSearch ||
                        ((filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && activePath.isNotEmpty())
                    if (showBackOrClear) {
                        ThemedIconButton(
                            onClick = {
                                if (hasActiveSearch) {
                                    clearSearchAndFilters()
                                } else if (isLibraryTab) {
                                    clearActiveSelection()
                                    onLibraryPathChange(libraryPath.dropLast(1))
                                } else {
                                    clearActiveSelection()
                                    onPathChange(path.dropLast(1))
                                }
                            },
                            enabled = !mutationBusy,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("inventory_toolbar_back"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.Back,
                                contentDescription = if (hasActiveSearch) {
                                    stringResource(R.string.inventory_share_clear_search_cd)
                                } else {
                                    stringResource(R.string.world_world_up)
                                },
                            )
                        }
                    }
                    val searchInteractionSource = remember { MutableInteractionSource() }
                    val keyboardController = LocalSoftwareKeyboardController.current
                    val focusManager = LocalFocusManager.current
                    ThemedSurface(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .defaultMinSize(minHeight = 48.dp)
                            .linkpointFocusRing(
                                interactionSource = searchInteractionSource,
                                shape = look.inputShape,
                            )
                            .then(
                                if (look.retroControlBevel.enabled) {
                                    Modifier.retroInputWell(
                                        look = look,
                                        testTag = "inventory_search_input_well",
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        shape = look.inputShape,
                        containerColor = cs.surfaceContainerLow,
                        borderColor = if (filterQuery.isNotEmpty()) cs.primary else cs.outlineVariant,
                        useDefaultBorder = !look.retroControlBevel.enabled,
                        applySurfaceTreatment = false,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(start = LocalLinkpointDensity.current.listSpacing, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Search,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(look.densityTokens.listSpacing))
                            BasicTextField(
                                value = filterQuery,
                                onValueChange = {
                                    clearActiveSelection()
                                    onFilterQueryChange(it)
                                },
                                enabled = !mutationBusy,
                                singleLine = true,
                                interactionSource = searchInteractionSource,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                                cursorBrush = SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .linkpointFieldLabel(placeholderText)
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("inventory_search_input"),
                                decorationBox = { innerTextField ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        if (filterQuery.isEmpty()) {
                                            Text(
                                                text = placeholderText,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.clearAndSetSemantics {},
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                            )
                            if (filterQuery.isNotEmpty()) {
                                ThemedIconButton(
                                    onClick = { clearSearchAndFilters() },
                                    enabled = !mutationBusy,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("inventory_search_clear"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(R.string.inventory_share_clear_search_cd),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (isCompactToolbar && !stackCompactToolbarActions) {
                        CompactStickyToolbarActions(
                            uiState = uiState,
                            isLibraryTab = isLibraryTab,
                            isConnected = isConnected,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            onNavigateBack = onNavigateBack,
                            onNavigateForward = onNavigateForward,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onUndo = onUndo,
                            onRedo = onRedo,
                            tabContext = tabContext,
                            folders = folders,
                            items = items,
                            triggerManualRefresh = triggerManualRefresh,
                        )
                    } else if (!isCompactToolbar && !stackToolbarActions) {
                        val maxActionsWidth = (
                            toolbarMaxWidth - 160.dp - (if (showBackOrClear) 48.dp else 0.dp) - 16.dp
                            ).coerceAtLeast(144.dp)
                        LinkpointHorizontalScrollStrip(
                            modifier = Modifier.widthIn(max = maxActionsWidth),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            InventoryHeaderToolbarActions(
                                uiState = uiState,
                                isLibraryTab = isLibraryTab,
                                isConnected = isConnected,
                                canGoBack = canGoBack,
                                canGoForward = canGoForward,
                                onNavigateBack = onNavigateBack,
                                onNavigateForward = onNavigateForward,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                tabContext = tabContext,
                                folders = folders,
                                items = items,
                                triggerManualRefresh = triggerManualRefresh,
                            )
                        }
                    }
                }
                if (stackCompactToolbarActions) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        CompactStickyToolbarActions(
                            uiState = uiState,
                            isLibraryTab = isLibraryTab,
                            isConnected = isConnected,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            onNavigateBack = onNavigateBack,
                            onNavigateForward = onNavigateForward,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onUndo = onUndo,
                            onRedo = onRedo,
                            tabContext = tabContext,
                            folders = folders,
                            items = items,
                            triggerManualRefresh = triggerManualRefresh,
                        )
                    }
                } else if (stackToolbarActions) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        InventoryHeaderToolbarActions(
                            uiState = uiState,
                            isLibraryTab = isLibraryTab,
                            isConnected = isConnected,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            onNavigateBack = onNavigateBack,
                            onNavigateForward = onNavigateForward,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onUndo = onUndo,
                            onRedo = onRedo,
                            tabContext = tabContext,
                            folders = folders,
                            items = items,
                            triggerManualRefresh = triggerManualRefresh,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStickyToolbarActions(
    uiState: InventoryUiState,
    isLibraryTab: Boolean,
    isConnected: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    triggerManualRefresh: (UUID) -> Unit,
) {
    val inventoryHostContext = LocalInventoryHostContext.current
    with(uiState) {
        val toggleDualPane = inventoryHostContext.onToggleDualPane
        if (inventoryHostContext.canToggleDualPane && toggleDualPane != null) {
            ThemedIconButton(
                onClick = toggleDualPane,
                enabled = !mutationBusy,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_dual_pane_toggle"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Layout.Workspace,
                    contentDescription = stringResource(
                        if (inventoryHostContext.isDualPaneActive) {
                            R.string.inventory_dual_pane_disable_cd
                        } else {
                            R.string.inventory_dual_pane_enable_cd
                        },
                    ),
                    tint = if (inventoryHostContext.isDualPaneActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        LocalContentColor.current
                    },
                )
            }
        }
        val actionFolderId = tabContext.actionFolderId
        val manualRefreshFolderId = tabContext.manualRefreshFolderId
        if (tabContext.canCreateInFolder && actionFolderId != null) {
            ThemedIconButton(
                onClick = {
                    newFolderName = ""
                    createFolderParentId = actionFolderId
                },
                enabled = !mutationBusy,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_toolbar_new_folder"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.FolderCreate,
                    contentDescription = stringResource(R.string.social_info_new_folder),
                )
            }
        }
        val isGridMode = layoutMode == InventoryLayoutMode.GRID
        ThemedIconButton(
            onClick = {
                layoutMode = if (isGridMode) {
                    InventoryLayoutMode.LIST
                } else {
                    InventoryLayoutMode.GRID
                }
            },
            enabled = !mutationBusy,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("inventory_layout_mode_toggle"),
        ) {
            Icon(
                imageVector = if (isGridMode) {
                    LinkpointIcons.Layout.ListRows
                } else {
                    LinkpointIcons.Nav.TilesGrid
                },
                contentDescription = stringResource(
                    if (isGridMode) {
                        R.string.inventory_layout_switch_to_list
                    } else {
                        R.string.inventory_layout_switch_to_grid
                    },
                ),
            )
        }
        if (tabContext.canEmptyLostAndFound) {
            ThemedIconButton(
                onClick = { confirmEmptyLostAndFound = true },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_empty_lost_and_found"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.ClearCache,
                    contentDescription = stringResource(R.string.social_info_empty_lost_and_found_2),
                )
            }
        }
        if (isLibraryTab) {
            ThemedIconButton(
                onClick = {
                    if (manualRefreshFolderId != null) {
                        triggerManualRefresh(manualRefreshFolderId)
                    }
                },
                enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_refresh"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh),
                )
            }
        } else {
            Box {
                ThemedIconButton(
                    onClick = { folderActionsMenuExpanded = true },
                    enabled = !mutationBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_folder_actions_menu"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.MoreVertical,
                        contentDescription = stringResource(R.string.inventory_preview_more_actions),
                    )
                }
                ThemedDropdownMenu(
                    expanded = folderActionsMenuExpanded,
                    onDismissRequest = { folderActionsMenuExpanded = false },
                ) {
                    if (tabContext.canCreateInFolder && actionFolderId != null) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_create_menu)) },
                            leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                createMenuStateHolder.value = InventoryCreateMenuState(
                                    folderId = actionFolderId,
                                    initialPage = InventoryCreateMenuPage.ROOT,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_create_menu"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_info_new_folder)) },
                            leadingIcon = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                newFolderName = ""
                                createFolderParentId = actionFolderId
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_new_folder"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_new_notecard)) },
                            leadingIcon = { Icon(LinkpointIcons.Inventory.Notecard, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                notecardEditorMode = NotecardEditMode.Create(actionFolderId)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_new_notecard"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_action_upload_local_asset)) },
                            leadingIcon = { Icon(LinkpointIcons.Action.UploadFile, contentDescription = null) },
                            onClick = {
                                folderActionsMenuExpanded = false
                                uploadTargetFolderId = actionFolderId
                                showAssetUpload = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_upload_asset"),
                        )
                        ThemedHorizontalDivider()
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_nav_back_cd)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = null) },
                        enabled = !mutationBusy && canGoBack,
                        onClick = {
                            folderActionsMenuExpanded = false
                            onNavigateBack()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_nav_back"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_nav_forward_cd)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null) },
                        enabled = !mutationBusy && canGoForward,
                        onClick = {
                            folderActionsMenuExpanded = false
                            onNavigateForward()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_nav_forward"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.shell_undo_action)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Undo, contentDescription = null) },
                        enabled = !mutationBusy && isConnected && canUndo,
                        onClick = {
                            folderActionsMenuExpanded = false
                            onUndo()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_undo_button"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.shell_redo_action)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null) },
                        enabled = !mutationBusy && isConnected && canRedo,
                        onClick = {
                            folderActionsMenuExpanded = false
                            onRedo()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_redo_button"),
                    )
                    ThemedHorizontalDivider()
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_multi_select_toggle)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.SelectChecked, contentDescription = null) },
                        enabled = !mutationBusy && (folders.isNotEmpty() || items.isNotEmpty()),
                        onClick = {
                            folderActionsMenuExpanded = false
                            selectionState = selectionState.enterMultiSelect()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_multi_select_toggle"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_protected_folders_title)) },
                        leadingIcon = { Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null) },
                        onClick = {
                            folderActionsMenuExpanded = false
                            showProtectedFoldersSheet = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_menu_protected_folders"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_hygiene_menu_item)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.ClearCache, contentDescription = null) },
                        onClick = {
                            folderActionsMenuExpanded = false
                            showInventoryHygieneSheet = true
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_menu_hygiene"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_action_cleanup_broken_links)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
                        onClick = {
                            folderActionsMenuExpanded = false
                            linkManagerRequest = LinkManagerLaunchRequest(
                                initialTab = LinkManagerTab.BROKEN_LINKS,
                                source = null,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_menu_broken_links"),
                    )
                    if (inventoryHostContext.onOpenNewWindow != null || inventoryHostContext.onCloseAllWindows != null) {
                        ThemedHorizontalDivider()
                        inventoryHostContext.onOpenNewWindow?.let { onOpenNewWindow ->
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.inventory_menu_new_window)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                                enabled = !mutationBusy && inventoryHostContext.canOpenNewWindow,
                                onClick = {
                                    folderActionsMenuExpanded = false
                                    onOpenNewWindow()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_menu_new_window"),
                            )
                        }
                        inventoryHostContext.onCloseAllWindows?.let { onCloseAllWindows ->
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.inventory_menu_close_all_windows)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Close, contentDescription = null) },
                                enabled = !mutationBusy && inventoryHostContext.hasMultipleWindows,
                                onClick = {
                                    folderActionsMenuExpanded = false
                                    onCloseAllWindows()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_menu_close_all_windows"),
                            )
                        }
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.commerce_linden_payment_modal_refresh)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Refresh, contentDescription = null) },
                        enabled = !loading && !mutationBusy && manualRefreshFolderId != null,
                        onClick = {
                            folderActionsMenuExpanded = false
                            if (manualRefreshFolderId != null) {
                                triggerManualRefresh(manualRefreshFolderId)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_refresh"),
                    )
                }
            }
        }
        inventoryHostContext.onCollapseSidePane?.let { onCollapseSidePane ->
            SidePaneCollapseButton(
                onCollapse = onCollapseSidePane,
                icon = inventoryHostContext.collapseIcon ?: LinkpointIcons.Nav.ChevronRight,
            )
        }
    }
}

@Composable
internal fun ClassicInventoryFolderHeaderAndBreadcrumbs(
    uiState: InventoryUiState,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    path: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    filterQuery: String,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    hasActiveSearch: Boolean,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    libraryMissing: Boolean,
    current: UUID,
    currentFolder: InventoryFolder?,
    visible: InventoryVisibleEntries,
    totalCount: Int,
    indexedCount: Int,
    isLoaded: Boolean,
    horizontalPadding: Dp = 12.dp,
) {
    with(uiState) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val breadcrumbFolders = remember(inv, current, libraryMissing) {
                if (libraryMissing) emptyList() else inv.folderBreadcrumbFolders(current)
            }
            if ((filterState.tab == InventoryTab.ALL || filterState.tab == InventoryTab.LIBRARY) && breadcrumbFolders.isNotEmpty()) {
                val breadcrumbScroll = rememberScrollState()
                LaunchedEffect(current, breadcrumbFolders.size) {
                    breadcrumbScroll.animateScrollTo(breadcrumbScroll.maxValue)
                }
                val breadcrumbText = remember(inv, current, libraryMissing) {
                    if (libraryMissing) "" else inv.folderBreadcrumb(current)
                }
                val breadcrumbCd = stringResource(R.string.social_info_current_folder_path_cd, breadcrumbText)
                FocusableHorizontalStrip(
                    scrollState = breadcrumbScroll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = breadcrumbCd }
                        .testTag("inventory_breadcrumb_row"),
                    contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        (LocalLinkpointLook.current.densityTokens.listSpacing / 2).coerceIn(2.dp, 6.dp),
                    ),
                ) {
                    breadcrumbFolders.forEachIndexed { index, folder ->
                        val isCurrentSegment = index == breadcrumbFolders.lastIndex
                        if (index > 0) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .stripFocusableItem()
                                .themedEnabledState(!mutationBusy)
                                .audioClickable(enabled = !mutationBusy, role = Role.Button) {
                                    clearActiveSelection()
                                    if (hasActiveSearch) {
                                        clearSearchAndFilters()
                                    }
                                    if (isLibraryTab) {
                                        onLibraryPathChange(inv.navigationPathTo(folder.id))
                                    } else {
                                        onPathChange(inv.navigationPathTo(folder.id))
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("inventory_breadcrumb_${folder.id}"),
                        ) {
                            Text(
                                text = folder.name.ifBlank {
                                    stringResource(
                                        if (isLibraryTab) {
                                            R.string.inventory_section_library
                                        } else {
                                            R.string.social_info_my_inventory
                                        },
                                    )
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isCurrentSegment) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrentSegment) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 2.dp)
                    .testTag("inventory_folder_header_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = when {
                        visible.isRecentView -> stringResource(R.string.social_info_recent_items)

                        filterState.tab == InventoryTab.LIBRARY && !visible.isGlobalSearch ->
                            currentFolder?.name ?: stringResource(R.string.inventory_section_library)

                        filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch && path.isNotEmpty() ->
                            currentFolder?.name ?: stringResource(R.string.social_info_inventory_title)

                        visible.isGlobalSearch && filterQuery.isNotBlank() ->
                            stringResource(R.string.social_info_search_results)

                        else -> stringResource(R.string.social_info_inventory_title)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (loading || mutationBusy) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 14.dp,
                        label = stringResource(R.string.loading_folder_contents),
                    )
                } else if (!isLibraryTab && crawlProgress.isCrawling && crawlProgress.totalFolders > 0) {
                    Text(
                        text = stringResource(
                            R.string.inventory_indexing_progress,
                            crawlProgress.loadedFolders,
                            crawlProgress.totalFolders,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (isLoaded) {
                    val baseCount = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
                    val indexedLabel = pluralStringResource(R.plurals.inventory_indexed_count, indexedCount, indexedCount)
                    val countAnnouncement = if (isLibraryTab) {
                        baseCount
                    } else if (filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch) {
                        baseCount
                    } else if (visible.isGlobalSearch && filterQuery.isNotBlank()) {
                        "$baseCount · $indexedLabel"
                    } else {
                        indexedLabel
                    }
                    Text(
                        text = countAnnouncement,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = countAnnouncement
                        },
                    )
                }
            }
            val sectionLabelRes = when (filterState.tab) {
                InventoryTab.INBOX -> R.string.inventory_section_received_items
                InventoryTab.RECENT -> R.string.inventory_section_recent
                InventoryTab.WORN -> R.string.inventory_section_worn
                InventoryTab.MARKETPLACE -> R.string.inventory_section_marketplace
                InventoryTab.LIBRARY -> R.string.inventory_section_library
                InventoryTab.ALL -> null
            }
            if (sectionLabelRes != null) {
                Text(
                    text = stringResource(sectionLabelRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 2.dp),
                )
            }
        }
    }
}
