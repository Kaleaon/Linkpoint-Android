package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.rememberMovableHeaderSlot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

val INVENTORY_COMPACT_SCROLLABLE_HEADER_MAX_HEIGHT = 460.dp

@Composable
fun rememberQuickRecentItems(
    inv: InventoryState,
    cutoffSec: Int,
    shouldShow: Boolean,
    isCrawling: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    resolver: suspend (
        state: InventoryState,
        minCreationDateSec: Int,
        limit: Int,
        isCrawling: Boolean,
        hasPreviousResult: Boolean,
        dispatcher: CoroutineDispatcher,
    ) -> List<InventoryItem> = InventoryActionLogic::resolveQuickRecentItemsOffMainThread,
): List<InventoryItem> {
    var asyncQuickRecentItems by remember { mutableStateOf<List<InventoryItem>?>(null) }
    LaunchedEffect(inv, cutoffSec, shouldShow) {
        if (!shouldShow) {
            asyncQuickRecentItems = null
            return@LaunchedEffect
        }
        asyncQuickRecentItems = resolver(
            inv,
            cutoffSec,
            INVENTORY_QUICK_RECENTS_LIMIT,
            isCrawling,
            asyncQuickRecentItems != null,
            dispatcher,
        )
    }
    return if (shouldShow) asyncQuickRecentItems.orEmpty() else emptyList()
}

fun classicInventoryLeadingHeaderItemCount(
    hasStatusBanners: Boolean,
    hasQuickRecents: Boolean,
    scrollStickyToolbarInsideList: Boolean = false,
): Int {
    if (scrollStickyToolbarInsideList) return 1
    var count = 2
    if (hasStatusBanners) count++
    if (hasQuickRecents) count++
    return count
}

@Composable
fun ClassicInventoryBody(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    enableCrossPaneDrag: Boolean,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    activeOutfitOperationFolderId: UUID?,
    isOutfitSwapBusy: Boolean,
    isOutfitMutationBusy: Boolean,
    isConnected: Boolean,
    uiScope: CoroutineScope,
    snack: SnackbarHostState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    onNavigateToLocation: (InventoryNavigationLocation) -> Unit,
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    onNavigateBack: () -> Unit = {},
    onNavigateForward: () -> Unit = {},
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    nowEpochSec: Long,
    isLibraryTab: Boolean,
    filterState: InventoryFilterState,
    hasActiveSearch: Boolean,
    libraryRoot: UUID?,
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
    inventoryClipboard: List<InventoryClipboardItem>,
    selectedTargets: List<InventoryTarget>,
    bulkCaps: InventoryBulkCapabilities,
    hasStatusBanners: Boolean,
    quickRecentItems: List<InventoryItem>,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    onPasteClipboard: (InventoryFolder) -> Unit,
    onPasteClipboardAsLink: (InventoryFolder) -> Unit,
    onClearClipboard: () -> Unit,
    triggerManualRefresh: (UUID) -> Unit,
    onRetryInventoryLoad: () -> Unit,
    triggerUnloadedFoldersRefresh: (List<UUID>) -> Unit,
    runBulkOperation: (String, String, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    handlePrimaryItemTap: (InventoryItem) -> Unit,
    onScrollableHeaderChange: (Boolean) -> Unit = {},
    showInlineTabs: Boolean = false,
    activeSubView: String = "all",
    onSelectSubView: (String) -> Unit = {},
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    isTargetForOtherPane: Boolean = false,
    currentFolderDisplayName: String? = null,
    onMoveSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onCopySelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onLinkSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    effectiveActiveSmartCollectionId: String? = null,
    onToggleSmartCollection: (InventorySmartCollection) -> Unit = {},
    onManageSmartCollection: (InventorySmartCollection) -> Unit = {},
) {
    val isMarketplaceTab = filterState.tab == InventoryTab.MARKETPLACE
    val isGridLayout = uiState.layoutMode == InventoryLayoutMode.GRID && !isMarketplaceTab
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        widthPolicy = if (isGridLayout) PanelContentWidthPolicy.WIDE_GRID else PanelContentWidthPolicy.READING,
        maxWidth = when {
            isGridLayout -> PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth
            isMarketplaceTab -> PanelContentWidthPolicy.READING.defaultMaxWidth
            else -> 840.dp
        },
        respectLookMeasure = !isGridLayout,
        contentPadding = PaddingValues(),
        contentModifier = Modifier.testTag("inventory_screen_content"),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val keypadActive = LocalKeypadMode.current.isKeypadActive
            val scrollStickyToolbarInsideList = filterState.tab != InventoryTab.MARKETPLACE &&
                (maxHeight < INVENTORY_COMPACT_SCROLLABLE_HEADER_MAX_HEIGHT || keypadActive)
            val isGridMode = uiState.layoutMode == InventoryLayoutMode.GRID
            PreserveScrollTopOnFold(
                folded = scrollStickyToolbarInsideList,
                isAtTop = {
                    if (isGridMode) {
                        gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
                    } else {
                        listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                    }
                },
                requestScrollToTop = { if (isGridMode) gridState.requestScrollToItem(0) else listState.requestScrollToItem(0) },
            )
            SideEffect {
                onScrollableHeaderChange(scrollStickyToolbarInsideList)
            }
            Column(Modifier.fillMaxSize()) {
                if (showInlineTabs) {
                    InventoryInlineTabStrip(
                        activeSubView = activeSubView,
                        enabled = !uiState.mutationBusy,
                        onSelectSubView = onSelectSubView,
                    )
                }
                if (filterState.tab == InventoryTab.MARKETPLACE) {
                    MarketplaceListingsView(host, inv, isConnected, filterQuery, onFilterQueryChange, uiScope, snack)
                } else {
                    val movableStickyToolbar = rememberMovableHeaderSlot(
                        transitionKey = scrollStickyToolbarInsideList,
                    ) {
                        ClassicInventoryStickyToolbar(
                            host = host,
                            uiState = uiState,
                            inv = inv,
                            crawlProgress = crawlProgress,
                            path = path,
                            libraryPath = libraryPath,
                            onPathChange = onPathChange,
                            onLibraryPathChange = onLibraryPathChange,
                            filterQuery = filterQuery,
                            onFilterQueryChange = onFilterQueryChange,
                            isLibraryTab = isLibraryTab,
                            filterState = filterState,
                            hasActiveSearch = hasActiveSearch,
                            clearActiveSelection = clearActiveSelection,
                            clearSearchAndFilters = clearSearchAndFilters,
                            activePath = activePath,
                            tabContext = tabContext,
                            folders = folders,
                            items = items,
                            isConnected = isConnected,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            onNavigateBack = onNavigateBack,
                            onNavigateForward = onNavigateForward,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onUndo = onUndo,
                            onRedo = onRedo,
                            triggerManualRefresh = triggerManualRefresh,
                        )
                    }
                    if (!scrollStickyToolbarInsideList) {
                        movableStickyToolbar()
                    }
                    val headerHorizontalPadding = if (uiState.layoutMode == InventoryLayoutMode.GRID && (folders.isNotEmpty() || items.isNotEmpty())) {
                        0.dp
                    } else {
                        12.dp
                    }
                    val folderBreadcrumbsSection: @Composable () -> Unit = {
                        ClassicInventoryFolderHeaderAndBreadcrumbs(
                            uiState = uiState,
                            inv = inv,
                            crawlProgress = crawlProgress,
                            path = path,
                            onPathChange = onPathChange,
                            onLibraryPathChange = onLibraryPathChange,
                            filterQuery = filterQuery,
                            isLibraryTab = isLibraryTab,
                            filterState = filterState,
                            hasActiveSearch = hasActiveSearch,
                            clearActiveSelection = clearActiveSelection,
                            clearSearchAndFilters = clearSearchAndFilters,
                            libraryMissing = libraryMissing,
                            current = current,
                            currentFolder = currentFolder,
                            visible = visible,
                            totalCount = totalCount,
                            indexedCount = indexedCount,
                            isLoaded = isLoaded,
                            horizontalPadding = headerHorizontalPadding,
                        )
                    }
                    val utilityRowSection: @Composable () -> Unit = {
                        Column(modifier = Modifier.fillMaxWidth()) {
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
                                horizontalPadding = headerHorizontalPadding,
                            )
                            if (uiState.smartCollections.isNotEmpty() && !isLibraryTab) {
                                InventorySmartCollectionsStrip(
                                    presets = uiState.smartCollections,
                                    activePresetId = effectiveActiveSmartCollectionId,
                                    enabled = !uiState.mutationBusy,
                                    horizontalPadding = headerHorizontalPadding,
                                    onTogglePreset = onToggleSmartCollection,
                                    onManagePreset = onManageSmartCollection,
                                    modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
                                )
                            }
                            if (!hasStatusBanners && quickRecentItems.isEmpty()) {
                                ThemedHorizontalDivider(modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing))
                            }
                        }
                    }
                    val statusBannersSection: @Composable () -> Unit = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            InventorySearchAndStatusSection(
                                host = host,
                                ctx = ctx,
                                uiState = uiState,
                                inv = inv,
                                activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                                isOutfitSwapBusy = isOutfitSwapBusy,
                                isConnected = isConnected,
                                crawlProgress = crawlProgress,
                                uiScope = uiScope,
                                filterQuery = filterQuery,
                                onFilterQueryChange = onFilterQueryChange,
                                filterState = filterState,
                                clearActiveSelection = clearActiveSelection,
                                clearSearchAndFilters = clearSearchAndFilters,
                                visible = visible,
                                tabContext = tabContext,
                                items = items,
                                inventoryClipboard = inventoryClipboard,
                                onPasteClipboard = onPasteClipboard,
                                onPasteClipboardAsLink = onPasteClipboardAsLink,
                                onClearClipboard = onClearClipboard,
                                onRetryInventoryLoad = onRetryInventoryLoad,
                                triggerUnloadedFoldersRefresh = triggerUnloadedFoldersRefresh,
                                wornWearables = wornWearables,
                                wornAttachmentIds = wornAttachmentIds,
                                showSearchAndUtility = false,
                                showDivider = false,
                            )
                            if (quickRecentItems.isEmpty()) {
                                ThemedHorizontalDivider(modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing))
                            }
                        }
                    }
                    val quickRecentsSection: @Composable () -> Unit = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            InventoryQuickRecentsStrip(
                                host = host,
                                inv = inv,
                                recentItems = quickRecentItems,
                                collapsed = uiState.recentsStripCollapsed,
                                busy = uiState.mutationBusy,
                                onToggleCollapsed = { uiState.recentsStripCollapsed = !uiState.recentsStripCollapsed },
                                onItemTap = handlePrimaryItemTap,
                                horizontalPadding = headerHorizontalPadding,
                            )
                            ThemedHorizontalDivider(modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing))
                        }
                    }
                    val leadingHeaderItems = buildList {
                        if (scrollStickyToolbarInsideList) {
                            add(InventoryScrollHeaderItem(key = "classic_header_sticky_toolbar", content = movableStickyToolbar))
                        }
                        add(InventoryScrollHeaderItem(key = "classic_header_folder_breadcrumbs", content = folderBreadcrumbsSection))
                        add(InventoryScrollHeaderItem(key = "classic_header_utility_row", content = utilityRowSection))
                        if (hasStatusBanners) {
                            add(InventoryScrollHeaderItem(key = "classic_header_status_banners", content = statusBannersSection))
                        }
                        if (quickRecentItems.isNotEmpty()) {
                            add(InventoryScrollHeaderItem(key = "classic_header_quick_recents", content = quickRecentsSection))
                        }
                    }
                    InventoryContentListSection(
                        host = host,
                        uiState = uiState,
                        enableCrossPaneDrag = enableCrossPaneDrag,
                        inv = inv,
                        wornWearables = wornWearables,
                        wornAttachmentIds = wornAttachmentIds,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        listState = listState,
                        gridState = gridState,
                        path = path,
                        libraryPath = libraryPath,
                        onPathChange = onPathChange,
                        onLibraryPathChange = onLibraryPathChange,
                        onNavigateToLocation = onNavigateToLocation,
                        filterQuery = filterQuery,
                        onFilterQueryChange = onFilterQueryChange,
                        nowEpochSec = nowEpochSec,
                        isLibraryTab = isLibraryTab,
                        filterState = filterState,
                        libraryRoot = libraryRoot,
                        clearActiveSelection = clearActiveSelection,
                        clearSearchAndFilters = clearSearchAndFilters,
                        onRetryInventoryLoad = onRetryInventoryLoad,
                        selectedTargets = selectedTargets,
                        bulkCaps = bulkCaps,
                        runBulkOperation = runBulkOperation,
                        visible = visible,
                        folders = folders,
                        items = items,
                        handlePrimaryItemTap = handlePrimaryItemTap,
                        leadingHeaderItems = leadingHeaderItems,
                        otherPaneTarget = otherPaneTarget,
                        isTargetForOtherPane = isTargetForOtherPane,
                        currentFolderName = currentFolderDisplayName,
                        onMoveSelectionToOtherPane = onMoveSelectionToOtherPane,
                        onCopySelectionToOtherPane = onCopySelectionToOtherPane,
                        onLinkSelectionToOtherPane = onLinkSelectionToOtherPane,
                    )
                }
            }
        }
    }
}

fun handleInventoryPrimaryItemTap(
    host: ViewerHost,
    ctx: android.content.Context,
    inv: InventoryState,
    uiState: InventoryUiState,
    item: InventoryItem,
    clearSearchAndFilters: () -> Unit,
    onNavigateToLocation: (InventoryNavigationLocation) -> Unit,
) {
    val resolved = inv.resolveItem(item)
    when (InventoryActionLogic.primaryTapDecision(inv, item)) {
        InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM -> uiState.confirmLandmarkTeleport = resolved

        InventoryPrimaryTapDecision.OPEN_NOTECARD_READER -> {
            if (host.rlvaEnabled.value && !host.session.rlva.canViewNote()) {
                uiState.outfitNotice = ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
            } else {
                uiState.notecardReloadNonce = 0
                uiState.readingNotecard = item
            }
        }

        InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW -> uiState.previewingTexture = resolved

        InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER -> {
            val targetFolderId = inv.resolveLinkedFolderId(item)
            if (targetFolderId != null) {
                clearSearchAndFilters()
                onNavigateToLocation(
                    InventoryNavigationLocation(
                        tab = if (inv.isLibraryFolder(targetFolderId)) InventoryTab.LIBRARY else InventoryTab.ALL,
                        path = inv.navigationPathTo(targetFolderId),
                    ),
                )
            } else {
                uiState.activeSheetTarget = InventoryTarget.Item(item)
            }
        }

        InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR -> {
            if (host.rlvaEnabled.value && !host.session.rlva.canViewScript()) {
                uiState.outfitNotice = ctx.getString(UiComponentsR.string.core_notice_rlva_viewscript_restricted)
            } else {
                uiState.editingScriptIsNewState.value = false
                uiState.editingScript = item
            }
        }

        InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR -> {
            uiState.editingMaterialItem = item
        }

        InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW,
        InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW,
        -> uiState.previewingMedia = item

        InventoryPrimaryTapDecision.OPEN_CALLING_CARD_PROFILE -> {
            val creatorId = InventoryActionLogic.callingCardRecipientId(inv, item)
            if (creatorId != null) {
                host.openProfile(creatorId, resolved.name.ifBlank { item.name })
            } else {
                uiState.activeSheetTarget = InventoryTarget.Item(item)
            }
        }

        InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> uiState.activeSheetTarget = InventoryTarget.Item(item)
    }
}
