package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.SkeletonTree
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.WIDE_GRID_MAX_COLUMNS
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import java.util.UUID
import androidx.compose.foundation.lazy.grid.items as gridItems
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class InventoryScrollHeaderItem(
    val key: String,
    val content: @Composable () -> Unit,
)

@Composable
fun ColumnScope.InventoryContentListSection(
    host: ViewerHost,
    uiState: InventoryUiState,
    enableCrossPaneDrag: Boolean,
    inv: InventoryState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    isOutfitMutationBusy: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    onNavigateToLocation: (InventoryNavigationLocation) -> Unit = { target ->
        host.inventoryNavigation.navigateToLocation(target)
        when (target.tab) {
            InventoryTab.LIBRARY -> onLibraryPathChange(target.path)
            InventoryTab.ALL -> onPathChange(target.path)
            else -> Unit
        }
    },
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    nowEpochSec: Long,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    libraryRoot: UUID?,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    onRetryInventoryLoad: () -> Unit,
    selectedTargets: List<InventoryTarget>,
    bulkCaps: InventoryBulkCapabilities,
    runBulkOperation: (String, String, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    visible: InventoryVisibleEntries,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    handlePrimaryItemTap: (InventoryItem) -> Unit,
    focusedEntryId: UUID? = null,
    onFolderFocused: ((InventoryFolder) -> Unit)? = null,
    leadingHeaderItems: List<InventoryScrollHeaderItem> = emptyList(),
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    isTargetForOtherPane: Boolean = false,
    currentFolderName: String? = null,
    onMoveSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onCopySelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onLinkSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onBulkActionBarHeightChanged: ((Dp) -> Unit)? = null,
) {
    val bulkVerbRestoring = stringResource(FeatureInventoryR.string.inventory_bulk_verb_restoring)
    val bulkVerbWearing = stringResource(FeatureInventoryR.string.inventory_bulk_verb_wearing)
    val bulkVerbDetaching = stringResource(FeatureInventoryR.string.inventory_bulk_verb_detaching)
    val bulkPastRestored = stringResource(FeatureInventoryR.string.inventory_bulk_past_restored)
    val bulkPastWorn = stringResource(FeatureInventoryR.string.inventory_bulk_past_worn)
    val bulkPastDetached = stringResource(FeatureInventoryR.string.inventory_bulk_past_detached)
    val ctx = LocalContext.current
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val friendOnlineById = remember(friends) { friends.associate { it.id to it.online } }
    val knownNames = if (filterQuery.isNotBlank()) uiState.resolvedSearchKnownNames else emptyMap()
    val isOpenSimGrid = gridCapabilityProfile.platform == GridPlatform.OPENSIM ||
        gridCapabilityProfile.platform == GridPlatform.LOCAL
    with(uiState) {
        val errText = error
        if (folders.isEmpty() && items.isEmpty() && !loading && errText != null) {
            InventoryLoadErrorState(
                errText = errText,
                canRetryInventoryLoad = canRetryInventoryLoad,
                onRetryInventoryLoad = onRetryInventoryLoad,
                leadingHeaderItems = leadingHeaderItems,
                listState = listState,
            )
        } else if (folders.isEmpty() && items.isEmpty() && !loading) {
            val q = filterQuery.trim()
            val isFilteredEmpty = q.isNotEmpty() ||
                filterState.hasActiveItemFilter ||
                selectedAssetTypes.isNotEmpty() ||
                filterState.includeTrash
            val emptyMessage = when {
                isFilteredEmpty -> stringResource(FeatureInventoryR.string.inventory_empty_filtered)
                filterState.tab == InventoryTab.RECENT -> stringResource(FeatureInventoryR.string.inventory_empty_recent)
                filterState.tab == InventoryTab.WORN -> stringResource(FeatureInventoryR.string.inventory_empty_worn)
                filterState.tab == InventoryTab.INBOX -> stringResource(FeatureInventoryR.string.inventory_empty_inbox)
                filterState.tab == InventoryTab.LIBRARY && libraryRoot == null -> stringResource(FeatureInventoryR.string.inventory_empty_library)
                else -> stringResource(FeatureInventoryR.string.inventory_folder_empty)
            }
            val clearFiltersLabel = if (isFilteredEmpty) stringResource(FeatureInventoryR.string.inventory_clear_filters) else null
            val clearFiltersAction = if (isFilteredEmpty) clearSearchAndFilters else null
            if (leadingHeaderItems.isEmpty()) {
                LinkpointStateBlock(
                    message = emptyMessage,
                    actionLabel = clearFiltersLabel,
                    onAction = clearFiltersAction,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues().withShellOverlayBottom(),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("inventory_content_list"),
                ) {
                    leadingHeaderItems.forEach { headerItem ->
                        item(key = headerItem.key, contentType = headerItem.key) {
                            headerItem.content()
                        }
                    }
                    item(key = "inventory_empty_state") {
                        LinkpointStateBlock(
                            message = emptyMessage,
                            actionLabel = clearFiltersLabel,
                            onAction = clearFiltersAction,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.sectionSpacing * 2),
                        )
                    }
                }
            }
        } else if (folders.isEmpty() && items.isEmpty() && loading) {
            val loadingDescription = stringResource(FeatureInventoryR.string.loading_folder_contents)
            if (leadingHeaderItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SkeletonTree(
                        contentDescription = loadingDescription,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues().withShellOverlayBottom(),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("inventory_content_list"),
                ) {
                    leadingHeaderItems.forEach { headerItem ->
                        item(key = headerItem.key, contentType = headerItem.key) {
                            headerItem.content()
                        }
                    }
                    item(key = "inventory_loading_skeleton") {
                        SkeletonTree(
                            contentDescription = loadingDescription,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        )
                    }
                }
            }
        } else if (layoutMode == InventoryLayoutMode.GRID) {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            ResponsiveLazyTileGrid(
                minColumnWidth = adaptiveGridMinCellSize(136.dp),
                maxColumns = WIDE_GRID_MAX_COLUMNS,
                state = gridState,
                contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                gridModifier = Modifier.testTag("inventory_content_grid"),
            ) {
                leadingHeaderItems.forEach { headerItem ->
                    item(
                        key = headerItem.key,
                        contentType = headerItem.key,
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        headerItem.content()
                    }
                }
                gridItems(folders, key = { "folder_${it.id}" }) { f ->
                    FolderGridCard(
                        host = host,
                        folder = f,
                        inv = inv,
                        showLocation = visible.isGlobalSearch,
                        isOpenSimGrid = isOpenSimGrid,
                        isMultiSelectMode = selectionState.isMultiSelectMode,
                        isSelected = f.id in selectionState.selectedIds,
                        isHighlighted = f.id == highlightedEntryId,
                        isFocused = f.id == focusedEntryId,
                        busy = mutationBusy,
                        tagEntry = itemTags[f.id],
                        onOpen = {
                            clearActiveSelection()
                            if (filterState.tab == InventoryTab.LIBRARY) {
                                if (visible.isGlobalSearch) {
                                    onLibraryPathChange(inv.navigationPathTo(f.id))
                                    clearSearchAndFilters()
                                } else {
                                    onLibraryPathChange(libraryPath + f.id)
                                }
                            } else if (filterState.tab != InventoryTab.ALL) {
                                val targetPath = inv.navigationPathTo(f.id)
                                onNavigateToLocation(
                                    InventoryNavigationLocation(tab = InventoryTab.ALL, path = targetPath),
                                )
                                clearSearchAndFilters()
                            } else if (visible.isGlobalSearch) {
                                onPathChange(inv.navigationPathTo(f.id))
                                clearSearchAndFilters()
                            } else {
                                onPathChange(path + f.id)
                            }
                        },
                        onOpenActions = { activeSheetTarget = InventoryTarget.Folder(f) },
                        onFocused = onFolderFocused?.let { focusFolder -> { focusFolder(f) } },
                        onToggleSelect = { selectionState = selectionState.toggle(f.id) },
                        onEnterMultiSelect = {
                            if (!isLibraryTab) {
                                selectionState = selectionState.enterMultiSelect(f.id)
                            }
                        },
                    )
                }
                gridItems(items, key = { "item_${it.id}" }) { i ->
                    ItemGridCard(
                        host = host,
                        item = i,
                        inv = inv,
                        showLocation = visible.isGlobalSearch || visible.isRecentView,
                        relativeAge = if (visible.isRecentView) {
                            InventoryActionLogic.formatRelativeAge(i.creationDate, nowEpochSec, ctx)
                        } else {
                            null
                        },
                        wornWearable = InventoryActionLogic.findWornWearable(inv, i, wornWearables),
                        isAttached = InventoryActionLogic.isItemAttached(i, inv, wornAttachmentIds),
                        isMultiSelectMode = selectionState.isMultiSelectMode,
                        isSelected = i.id in selectionState.selectedIds,
                        isHighlighted = i.id == highlightedEntryId,
                        isFocused = i.id == focusedEntryId,
                        busy = mutationBusy,
                        enableCrossPaneDrag = enableCrossPaneDrag,
                        tagEntry = InventoryActionLogic.resolveEffectiveTagEntry(inv, i, itemTags),
                        onPrimaryTap = { handlePrimaryItemTap(i) },
                        onOpenActions = { activeSheetTarget = InventoryTarget.Item(i) },
                        onToggleSelect = { selectionState = selectionState.toggle(i.id) },
                        onEnterMultiSelect = {
                            if (!isLibraryTab) {
                                selectionState = selectionState.enterMultiSelect(i.id)
                            }
                        },
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues().withShellOverlayBottom(),
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("inventory_content_list"),
            ) {
                leadingHeaderItems.forEach { headerItem ->
                    item(key = headerItem.key, contentType = headerItem.key) {
                        headerItem.content()
                    }
                }
                items(folders, key = { "folder_${it.id}" }) { f ->
                    FolderRow(
                        folder = f,
                        inv = inv,
                        showLocation = visible.isGlobalSearch,
                        searchQuery = filterQuery,
                        searchScope = filterState.searchScope,
                        isOpenSimGrid = isOpenSimGrid,
                        isMultiSelectMode = selectionState.isMultiSelectMode,
                        isSelected = f.id in selectionState.selectedIds,
                        isHighlighted = f.id == highlightedEntryId,
                        isFocused = f.id == focusedEntryId,
                        busy = mutationBusy,
                        tagEntry = itemTags[f.id],
                        onOpen = {
                            clearActiveSelection()
                            if (filterState.tab == InventoryTab.LIBRARY) {
                                if (visible.isGlobalSearch) {
                                    onLibraryPathChange(inv.navigationPathTo(f.id))
                                    clearSearchAndFilters()
                                } else {
                                    onLibraryPathChange(libraryPath + f.id)
                                }
                            } else if (filterState.tab != InventoryTab.ALL) {
                                val targetPath = inv.navigationPathTo(f.id)
                                onNavigateToLocation(
                                    InventoryNavigationLocation(tab = InventoryTab.ALL, path = targetPath),
                                )
                                clearSearchAndFilters()
                            } else if (visible.isGlobalSearch) {
                                onPathChange(inv.navigationPathTo(f.id))
                                clearSearchAndFilters()
                            } else {
                                onPathChange(path + f.id)
                            }
                        },
                        onOpenActions = { activeSheetTarget = InventoryTarget.Folder(f) },
                        onFocused = onFolderFocused?.let { focusFolder -> { focusFolder(f) } },
                        onToggleSelect = { selectionState = selectionState.toggle(f.id) },
                        onEnterMultiSelect = {
                            if (!isLibraryTab) {
                                selectionState = selectionState.enterMultiSelect(f.id)
                            }
                        },
                    )
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
                items(items, key = { "item_${it.id}" }) { i ->
                    val callingCardFriendOnline = remember(inv, i, friendOnlineById) {
                        InventoryActionLogic.callingCardRecipientId(inv, i)?.let { friendOnlineById[it] }
                    }
                    ItemRow(
                        item = i,
                        inv = inv,
                        showLocation = visible.isGlobalSearch || visible.isRecentView,
                        searchQuery = filterQuery,
                        searchScope = filterState.searchScope,
                        knownNames = knownNames,
                        relativeAge = if (visible.isRecentView) {
                            InventoryActionLogic.formatRelativeAge(i.creationDate, nowEpochSec, ctx)
                        } else {
                            null
                        },
                        wornWearable = InventoryActionLogic.findWornWearable(inv, i, wornWearables),
                        isAttached = InventoryActionLogic.isItemAttached(i, inv, wornAttachmentIds),
                        callingCardFriendOnline = callingCardFriendOnline,
                        isMultiSelectMode = selectionState.isMultiSelectMode,
                        isSelected = i.id in selectionState.selectedIds,
                        isHighlighted = i.id == highlightedEntryId,
                        isFocused = i.id == focusedEntryId,
                        busy = mutationBusy,
                        tagEntry = InventoryActionLogic.resolveEffectiveTagEntry(inv, i, itemTags),
                        enableCrossPaneDrag = enableCrossPaneDrag,
                        onPrimaryTap = { handlePrimaryItemTap(i) },
                        onOpenActions = { activeSheetTarget = InventoryTarget.Item(i) },
                        onToggleSelect = { selectionState = selectionState.toggle(i.id) },
                        onEnterMultiSelect = {
                            if (!isLibraryTab) {
                                selectionState = selectionState.enterMultiSelect(i.id)
                            }
                        },
                    )
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
            }
        }
        val density = LocalDensity.current
        val currentOnBulkActionBarHeightChanged by rememberUpdatedState(onBulkActionBarHeightChanged)
        val showBulkActionBar = selectionState.isMultiSelectMode && selectedTargets.isNotEmpty()
        val targetFolderBannerName = if (!showBulkActionBar && isTargetForOtherPane) {
            currentFolderName?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val hasReservedBottomBar = showBulkActionBar || targetFolderBannerName != null
        DisposableEffect(hasReservedBottomBar) {
            if (!hasReservedBottomBar) {
                currentOnBulkActionBarHeightChanged?.invoke(0.dp)
            }
            onDispose {
                if (hasReservedBottomBar) {
                    currentOnBulkActionBarHeightChanged?.invoke(0.dp)
                }
            }
        }
        val bottomBarMeasureModifier = if (onBulkActionBarHeightChanged != null) {
            Modifier.onSizeChanged { size ->
                currentOnBulkActionBarHeightChanged?.invoke(with(density) { size.height.toDp() })
            }
        } else {
            Modifier
        }
        if (showBulkActionBar) {
            val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
            val crossPanePlan = otherPaneTarget?.let { target ->
                InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, target.folder.id)
            }
            InventoryBulkActionBar(
                capabilities = bulkCaps,
                busy = mutationBusy,
                outfitMutationBusy = isOutfitMutationBusy,
                progress = bulkProgress,
                progressVerb = bulkActionVerb,
                canCopySelection = InventoryClipboardPolicy.captureSelection(
                    inv,
                    selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item },
                    gridCacheKey = activeGridCacheKey,
                    agentId = host.session.selfId,
                ).isNotEmpty(),
                onCopySelection = {
                    val entries = InventoryClipboardPolicy.captureSelection(
                        inv,
                        selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item },
                        gridCacheKey = host.activeGridCacheKey.value,
                        agentId = host.session.selfId,
                    )
                    if (entries.isNotEmpty()) {
                        host.inventoryClipboard.value = entries
                        outfitNotice = formatInventoryClipboardCopiedNotice(ctx, entries)
                    }
                },
                onMove = {
                    showBulkMovePicker = true
                },
                onCreateFolderFromSelection = {
                    bulkCreateFolderName = ""
                    showBulkCreateFolderDialog = true
                },
                onDeleteToTrash = { confirmBulkDelete = true },
                onRestoreFromTrash = {
                    val folderIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
                    val itemIds = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
                    runBulkOperation(bulkVerbRestoring, bulkPastRestored) { onProgress ->
                        host.session.restoreInventoryTargetsBulkAsync(
                            folderIds = folderIds,
                            itemIds = itemIds,
                            onProgress = onProgress,
                        )
                    }
                },
                onRestoreToWorld = {
                    val restoreItems = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item }
                    if (restoreItems.isEmpty()) return@InventoryBulkActionBar
                    if (bulkCaps.requiresNoCopyRestoreGuard) {
                        pendingNoCopyRestoreItems = restoreItems
                    } else {
                        runBulkOperation(bulkVerbRestoring, bulkPastRestored) { onProgress ->
                            host.session.restoreInventoryItemsToWorldResult(
                                items = restoreItems,
                                onProgress = onProgress,
                            )
                        }
                    }
                },
                onDeletePermanently = { confirmBulkPermanentDelete = true },
                onWearOrAdd = {
                    if (isOutfitMutationBusy) return@InventoryBulkActionBar
                    val wearItems = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item }
                    runBulkOperation(bulkVerbWearing, bulkPastWorn) { onProgress ->
                        host.session.wearOrAddItemsBulkAsync(wearItems, onProgress = onProgress)
                    }
                },
                onDetach = {
                    if (isOutfitMutationBusy) return@InventoryBulkActionBar
                    val detachItems = selectedTargets.mapNotNull { (it as? InventoryTarget.Item)?.item }
                    runBulkOperation(bulkVerbDetaching, bulkPastDetached) { onProgress ->
                        host.session.detachItemsBulkAsync(detachItems, onProgress = onProgress)
                    }
                },
                onShare = { showBulkSharePicker = true },
                onPermissions = { showBulkPermissionsSheet = true },
                otherPaneTarget = otherPaneTarget,
                canMoveToOtherPane = crossPanePlan?.canMove == true,
                canCopyToOtherPane = crossPanePlan?.canCopy == true,
                canLinkToOtherPane = crossPanePlan?.canLink == true,
                onMoveToOtherPane = otherPaneTarget?.let { target ->
                    onMoveSelectionToOtherPane?.let { cb -> { cb(target) } }
                },
                onCopyToOtherPane = otherPaneTarget?.let { target ->
                    onCopySelectionToOtherPane?.let { cb -> { cb(target) } }
                },
                onLinkToOtherPane = otherPaneTarget?.let { target ->
                    onLinkSelectionToOtherPane?.let { cb -> { cb(target) } }
                },
                modifier = bottomBarMeasureModifier,
            )
        } else if (targetFolderBannerName != null) {
            InventoryTargetFolderBanner(
                folderName = targetFolderBannerName,
                modifier = bottomBarMeasureModifier,
            )
        }
    }
}

@Composable
private fun ColumnScope.InventoryLoadErrorState(
    errText: String,
    canRetryInventoryLoad: Boolean,
    onRetryInventoryLoad: () -> Unit,
    leadingHeaderItems: List<InventoryScrollHeaderItem>,
    listState: LazyListState,
) {
    val retryActionLabel = if (canRetryInventoryLoad) stringResource(UiComponentsR.string.action_retry) else null
    val retryAction = if (canRetryInventoryLoad) onRetryInventoryLoad else null
    if (leadingHeaderItems.isEmpty()) {
        LinkpointStateBlock(
            message = errText,
            kind = StateBlockKind.ERROR,
            title = stringResource(FeatureInventoryR.string.inventory_load_failed),
            actionLabel = retryActionLabel,
            onAction = retryAction,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    } else {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues().withShellOverlayBottom(),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("inventory_content_list"),
        ) {
            leadingHeaderItems.forEach { headerItem ->
                item(key = headerItem.key, contentType = headerItem.key) {
                    headerItem.content()
                }
            }
            item(key = "inventory_error_state") {
                LinkpointStateBlock(
                    message = errText,
                    kind = StateBlockKind.ERROR,
                    title = stringResource(FeatureInventoryR.string.inventory_load_failed),
                    actionLabel = retryActionLabel,
                    onAction = retryAction,
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.sectionSpacing * 2),
                )
            }
        }
    }
}

@Composable
fun InventoryTargetFolderBanner(
    folderName: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val itemSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .shellOverlayBottomPadding()
            .testTag("inventory_target_folder_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.cardPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.FolderImport,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_target_folder_banner, folderName),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun InventoryBulkActionBar(
    capabilities: InventoryBulkCapabilities,
    busy: Boolean,
    modifier: Modifier = Modifier,
    outfitMutationBusy: Boolean = false,
    progress: Pair<Int, Int>?,
    progressVerb: String?,
    canCopySelection: Boolean,
    onCopySelection: () -> Unit,
    onMove: () -> Unit,
    onCreateFolderFromSelection: () -> Unit = {},
    onDeleteToTrash: () -> Unit,
    onRestoreFromTrash: () -> Unit,
    onRestoreToWorld: () -> Unit = {},
    onDeletePermanently: () -> Unit,
    onWearOrAdd: () -> Unit,
    onDetach: () -> Unit,
    onShare: () -> Unit,
    onPermissions: () -> Unit,
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    canMoveToOtherPane: Boolean = capabilities.canMove,
    canCopyToOtherPane: Boolean = false,
    canLinkToOtherPane: Boolean = false,
    onMoveToOtherPane: (() -> Unit)? = null,
    onCopyToOtherPane: (() -> Unit)? = null,
    onLinkToOtherPane: (() -> Unit)? = null,
) {
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = modifier
            .fillMaxWidth()
            .shellOverlayBottomPadding()
            .testTag("inventory_bulk_action_bar"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (busy && progress != null && progressVerb != null) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = stringResource(
                        FeatureInventoryR.string.inventory_bulk_progress,
                        progressVerb,
                        progress.first,
                        progress.second,
                    ),
                )
            } else {
                if (capabilities.hasProtectedSelection) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_bulk_protected_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("inventory_bulk_protected_hint"),
                    )
                }
                ThemedFlowActionRow {
                    if (otherPaneTarget != null) {
                        val targetLabel = otherPaneTarget.displayLabel.ifBlank {
                            otherPaneTarget.folder.name.ifBlank {
                                stringResource(FeatureInventoryR.string.social_info_my_inventory)
                            }
                        }
                        if (onMoveToOtherPane != null) {
                            ThemedButton(
                                onClick = onMoveToOtherPane,
                                enabled = !busy && canMoveToOtherPane,
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_bulk_move_to_other_pane"),
                            ) {
                                Icon(
                                    LinkpointIcons.Inventory.FolderImport,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                Text(stringResource(FeatureInventoryR.string.inventory_action_move_to_pane, targetLabel))
                            }
                        }
                        if (onCopyToOtherPane != null) {
                            ThemedButton(
                                onClick = onCopyToOtherPane,
                                enabled = !busy && canCopyToOtherPane,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_bulk_copy_to_other_pane"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Copy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                Text(stringResource(FeatureInventoryR.string.inventory_action_copy_to_pane, targetLabel))
                            }
                        }
                        if (onLinkToOtherPane != null) {
                            ThemedButton(
                                onClick = onLinkToOtherPane,
                                enabled = !busy && canLinkToOtherPane,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("inventory_bulk_link_to_other_pane"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.LinkSlurl,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                Text(stringResource(FeatureInventoryR.string.inventory_action_link_to_pane, targetLabel))
                            }
                        }
                    }
                    if (capabilities.canRestoreToLastPosition) {
                        ThemedButton(
                            onClick = onRestoreToWorld,
                            enabled = !busy,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_restore_to_world"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.ResetUndo,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.world_inventory_restore_to_world))
                        }
                    }
                    if (capabilities.canCreateFolderFromSelection) {
                        ThemedButton(
                            onClick = onCreateFolderFromSelection,
                            enabled = !busy,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_new_folder"),
                        ) {
                            Icon(
                                LinkpointIcons.Inventory.FolderCreate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.social_info_new_folder))
                        }
                    }
                    ThemedButton(
                        onClick = onMove,
                        enabled = !busy && capabilities.canMove,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_bulk_move"),
                    ) {
                        Icon(
                            LinkpointIcons.Inventory.FolderImport,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.inventory_bulk_move))
                    }
                    ThemedButton(
                        onClick = onCopySelection,
                        enabled = !busy && canCopySelection,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_bulk_copy"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Copy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.inventory_action_copy))
                    }
                    if (capabilities.canRestoreFromTrash) {
                        ThemedButton(
                            onClick = onRestoreFromTrash,
                            enabled = !busy,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_restore"),
                        ) {
                            Icon(
                                LinkpointIcons.Inventory.RestoreTrash,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.inventory_bulk_restore))
                        }
                    }
                    if (capabilities.canDeletePermanently) {
                        ThemedButton(
                            onClick = onDeletePermanently,
                            enabled = !busy,
                            variant = ThemedButtonVariant.TONAL,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_delete_permanently"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.DeletePermanent,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.inventory_bulk_delete_permanently))
                        }
                    } else {
                        ThemedButton(
                            onClick = onDeleteToTrash,
                            enabled = !busy && capabilities.canMoveToTrash,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_delete"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.inventory_bulk_delete))
                        }
                    }
                    if (capabilities.canWearOrAdd) {
                        ThemedButton(
                            onClick = onWearOrAdd,
                            enabled = !busy && !outfitMutationBusy,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_wear_add"),
                        ) {
                            Icon(
                                LinkpointIcons.Avatar.Outfit,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.inventory_bulk_wear_add))
                        }
                    }
                    if (capabilities.canDetach) {
                        ThemedButton(
                            onClick = onDetach,
                            enabled = !busy && !outfitMutationBusy,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_bulk_detach"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.RemoveCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.inventory_bulk_detach))
                        }
                    }
                    ThemedButton(
                        onClick = onShare,
                        enabled = !busy && capabilities.canShareAny,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_bulk_share"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.inventory_bulk_share))
                    }
                    ThemedButton(
                        onClick = onPermissions,
                        enabled = !busy && capabilities.canEditPermissions,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_bulk_permissions"),
                    ) {
                        Icon(
                            LinkpointIcons.System.Locked,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.inventory_bulk_permissions))
                    }
                }
            }
        }
    }
}
