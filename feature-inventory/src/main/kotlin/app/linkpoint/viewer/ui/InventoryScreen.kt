package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CoroutineScope
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

val LocalInventoryCompositionObserver = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
fun InventoryScreen(
    host: ViewerHost,
    enableCrossPaneDrag: Boolean = LocalCockpitDragEnabled.current,
    instanceId: String = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
    showInlineTabs: Boolean = false,
) {
    LocalInventoryCompositionObserver.current?.let { observer ->
        SideEffect { observer(instanceId) }
    }
    val nav = rememberInventoryScreenNavState(host = host, instanceId = instanceId)
    if (nav.inventoryLocked) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(FeatureInventoryR.string.more_inventory_label),
            message = stringResource(FeatureInventoryR.string.world_rlva_inventory_locked_message),
            onEmergencyClear = { host.session.clearRlvaRestrictions() },
            onDisableRlva = { host.setRlvaEnabled(false) },
            modifier = Modifier.testTag("inventory_rlva_locked"),
        )
        return
    }
    val root = nav.root
    if (root == null) {
        InventoryEmptyRootState()
        return
    }
    LaunchedEffect(nav.pendingReveal, root, nav.isPrimaryInstance) {
        if (!nav.isPrimaryInstance) return@LaunchedEffect
        val req = nav.pendingReveal ?: return@LaunchedEffect
        host.consumeInventoryReveal(req.requestId)
        if (nav.uiState.showAssetUpload) {
            nav.uiState.showAssetUpload = false
            nav.uiState.launchBulkPickerOnOpen = false
            nav.uiState.uploadTargetFolderId = null
        }
        val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(nav.inv, nav.crawlProgress)
        nav.applyFindOriginalResolution(
            InventoryActionLogic.resolveRevealTargetById(
                state = nav.inv,
                itemId = req.itemId,
                isCrawlComplete = isCrawlComplete,
                isFolder = req.isFolder,
                followLinks = req.followLinks,
            ),
        )
    }
    if (nav.uiState.showAssetUpload) {
        val allTabFolderId = nav.path.lastOrNull() ?: root
        val uploadFolderId = nav.uiState.uploadTargetFolderId?.takeIf { nav.inv.folders.isEmpty() || it in nav.inv.folders }
            ?: InventoryActionLogic.resolveTabFolderContext(
                state = nav.inv,
                tab = nav.filterState.tab,
                allTabFolderId = allTabFolderId,
                visible = InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList()),
            ).actionFolderId
            ?: allTabFolderId
        FeatureInventoryHostBridge.modals.AssetUploadScreen(
            host = host,
            initialFolderId = uploadFolderId,
            launchBulkPickerOnOpen = nav.uiState.launchBulkPickerOnOpen,
            onClose = {
                nav.uiState.showAssetUpload = false
                nav.uiState.launchBulkPickerOnOpen = false
                nav.uiState.uploadTargetFolderId = null
            },
        )
        return
    }

    InventoryScreenActiveHost(
        host = host,
        instanceId = instanceId,
        nav = nav,
        root = root,
        enableCrossPaneDrag = enableCrossPaneDrag,
        showInlineTabs = showInlineTabs,
    )
}

@Composable
private fun InventoryScreenActiveHost(
    host: ViewerHost,
    instanceId: String,
    nav: InventoryScreenNavState,
    root: UUID,
    enableCrossPaneDrag: Boolean,
    showInlineTabs: Boolean,
) {
    val active = rememberInventoryScreenActiveState(
        host = host,
        instanceId = instanceId,
        nav = nav,
        root = root,
    )
    val uiState = nav.uiState
    PredictiveBackContentHost(
        enabled = nav.inventoryBackEnabled,
        previewEnabled = !uiState.mutationBusy,
        onBack = nav.handleInventoryBack,
        backSound = if (uiState.mutationBusy) null else UiInteractionSound.BUTTON_TAP,
        modifier = Modifier.fillMaxSize(),
    ) {
        InventoryScreenBodyHost(
            isPipBoyTerminal = active.isPipBoyTerminal,
            host = host,
            ctx = nav.ctx,
            uiState = uiState,
            enableCrossPaneDrag = enableCrossPaneDrag,
            inv = nav.inv,
            crawlProgress = nav.crawlProgress,
            activeOutfitOperationFolderId = nav.activeOutfitOperationFolderId,
            isOutfitSwapBusy = nav.isOutfitMutationBusy,
            isOutfitMutationBusy = nav.isOutfitMutationBusy,
            isConnected = nav.isConnected,
            uiScope = nav.uiScope,
            snack = nav.snack,
            hostSnack = nav.hostSnack,
            fallbackSnack = nav.fallbackSnack,
            listState = nav.listState,
            gridState = nav.gridState,
            wornWearables = nav.wornWearables,
            wornAttachmentIds = nav.wornAttachmentIds,
            path = nav.path,
            libraryPath = nav.libraryPath,
            onPathChange = nav.navigateToPath,
            onLibraryPathChange = nav.navigateToLibraryPath,
            onSelectSubViewWithHistory = nav.selectSubView,
            onSelectSubView = { nav.selectSubView(it, true) },
            onNavigateToLocation = { nav.navigateToLocation(it, true) },
            canGoBack = nav.navHistory.canGoBack,
            canGoForward = nav.navHistory.canGoForward,
            onNavigateBack = nav.stepNavigationBack,
            onNavigateForward = nav.stepNavigationForward,
            canUndo = nav.undoState.canUndo,
            canRedo = nav.undoState.canRedo,
            onUndo = active.actionRunners::performUndo,
            onRedo = active.actionRunners::performRedo,
            filterQuery = nav.filterQuery,
            onFilterQueryChange = nav.onFilterQueryChange,
            nowEpochSec = active.nowEpochSec,
            isLibraryTab = nav.isLibraryTab,
            filterState = nav.filterState,
            hasActiveSearch = nav.hasActiveSearch,
            libraryRoot = nav.libraryRoot,
            activePath = active.activePath,
            libraryMissing = active.libraryMissing,
            current = active.current,
            currentFolder = active.currentFolder,
            resolvedView = active.resolvedView,
            inventoryClipboard = nav.inventoryClipboard,
            selectedTargets = active.selectedTargets,
            bulkCaps = active.bulkCaps,
            hasStatusBanners = active.hasStatusBanners,
            quickRecentItems = active.quickRecentItems,
            activeSubView = nav.activeSubView,
            showInlineTabs = showInlineTabs,
            clearActiveSelection = nav.clearActiveSelection,
            clearSearchAndFilters = nav.clearSearchAndFilters,
            onPasteClipboard = active.actionRunners::pasteClipboardIntoFolder,
            onPasteClipboardAsLink = active.actionRunners::pasteClipboardLinkIntoFolder,
            onClearClipboard = { host.inventoryClipboard.value = emptyList() },
            triggerManualRefresh = active.triggerManualRefresh,
            onRetryInventoryLoad = active.retryInventoryLoad,
            triggerUnloadedFoldersRefresh = active.triggerUnloadedFoldersRefresh,
            runBulkOperation = { verb, pastTense, block ->
                active.actionRunners.runBulkOperation(verb = verb, pastTense = pastTense, block = block)
            },
            handlePrimaryItemTap = active.handlePrimaryItemTap,
            showOutfitNotice = uiState::showOutfitNotice,
            showOutfitError = uiState::showOutfitError,
            onScrollableHeaderChange = active.onScrollableHeaderChange,
            onPipBoyLeadingHeaderStateChange = active.onPipBoyLeadingHeaderStateChange,
            effectiveActiveSmartCollectionId = nav.effectiveActiveSmartCollectionId,
            onToggleSmartCollection = nav.currentToggleSmartCollection,
            onManageSmartCollection = { preset -> uiState.managingSmartCollection = preset },
            otherPaneTarget = active.otherPaneTarget,
            isTargetForOtherPane = active.isTargetForOtherPane,
            currentFolderDisplayName = active.currentFolderDisplayName,
            onMoveSelectionToOtherPane = active.actionRunners::moveSelectionToOtherPane,
            onCopySelectionToOtherPane = active.actionRunners::copySelectionToOtherPane,
            onLinkSelectionToOtherPane = active.actionRunners::linkSelectionToOtherPane,
        )
    }

    InventoryScreenModalsHost(
        host = host,
        ctx = nav.ctx,
        uiState = uiState,
        inv = nav.inv,
        isOutfitSwapBusy = nav.isOutfitMutationBusy,
        crawlProgress = nav.crawlProgress,
        uiScope = nav.uiScope,
        snack = nav.snack,
        filterState = nav.filterState,
        hasPersistedLastLogoff = active.persistedLastLogoffEpochSec != null,
        trashId = active.trashId,
        lostAndFoundId = active.lostAndFoundId,
        selectedTargets = active.selectedTargets,
        bulkCaps = active.bulkCaps,
        clearActiveSelection = nav.clearActiveSelection,
        clearSearchAndFilters = nav.clearSearchAndFilters,
        applyFindOriginalResolution = nav.applyFindOriginalResolution,
        runMutation = active.actionRunners::runMutation,
        runReversibleMutation = active.actionRunners::runReversibleMutation,
        onPasteClipboard = active.actionRunners::pasteClipboardIntoFolder,
        onPasteClipboardAsLink = active.actionRunners::pasteClipboardLinkIntoFolder,
        runBulkOperation = active.actionRunners::runBulkOperation,
        runReversibleBulkOperation = active.actionRunners::runReversibleBulkOperation,
        folders = active.resolvedView.folders,
        items = active.resolvedView.items,
        otherPaneTarget = active.otherPaneTarget,
        onMoveTargetToOtherPane = active.actionRunners::moveSingleTargetToOtherPane,
        onCopyItemToOtherPane = active.actionRunners::copySingleItemToOtherPane,
        onPasteLinkItemToOtherPane = active.actionRunners::linkSingleItemToOtherPane,
        effectiveActiveSmartCollectionId = nav.effectiveActiveSmartCollectionId,
        onToggleSmartCollection = nav.currentToggleSmartCollection,
        onManageSmartCollection = { preset -> uiState.managingSmartCollection = preset },
    )
}

@Composable
internal fun InventoryNestedHeaderEffect(
    isPrimaryInstance: Boolean,
    activePathSize: Int,
    hasActiveSearch: Boolean,
    filterQuery: String,
    currentFolderName: String?,
    handleInventoryBack: () -> Unit,
) {
    val shellHeaderController = LocalShellSubscreenHeaderController.current
    val isInventoryNestedHeaderActive = isPrimaryInstance && (activePathSize > 1 || hasActiveSearch)
    val inventoryNestedTitle = when {
        hasActiveSearch -> filterQuery.trim().ifBlank { stringResource(FeatureInventoryR.string.more_inventory_label) }
        else -> currentFolderName?.ifBlank { null } ?: stringResource(FeatureInventoryR.string.more_inventory_label)
    }
    val currentHandleInventoryBack by rememberUpdatedState(handleInventoryBack)
    DisposableEffect(shellHeaderController, isInventoryNestedHeaderActive, inventoryNestedTitle) {
        if (shellHeaderController != null && isInventoryNestedHeaderActive) {
            shellHeaderController.set(
                "inventory_nested",
                ShellSubscreenHeader(
                    title = inventoryNestedTitle,
                    onBack = { currentHandleInventoryBack() },
                    backButtonTestTag = "more_back_button",
                ),
            )
        } else {
            shellHeaderController?.set("inventory_nested", null)
        }
        onDispose {
            shellHeaderController?.set("inventory_nested", null)
        }
    }
}

@Composable
private fun InventoryScreenBodyHost(
    isPipBoyTerminal: Boolean,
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
    hostSnack: SnackbarHostState?,
    fallbackSnack: SnackbarHostState,
    listState: LazyListState,
    gridState: LazyGridState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    onSelectSubViewWithHistory: (String, Boolean) -> Unit,
    onSelectSubView: (String) -> Unit,
    onNavigateToLocation: (InventoryNavigationLocation) -> Unit,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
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
    resolvedView: InventoryResolvedViewState,
    inventoryClipboard: List<InventoryClipboardItem>,
    selectedTargets: List<InventoryTarget>,
    bulkCaps: InventoryBulkCapabilities,
    hasStatusBanners: Boolean,
    quickRecentItems: List<InventoryItem>,
    activeSubView: String,
    showInlineTabs: Boolean,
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
    showOutfitNotice: (String) -> Unit,
    showOutfitError: (String) -> Unit,
    onScrollableHeaderChange: (Boolean) -> Unit,
    onPipBoyLeadingHeaderStateChange: (Boolean, Boolean) -> Unit,
    effectiveActiveSmartCollectionId: String?,
    onToggleSmartCollection: (InventorySmartCollection) -> Unit,
    onManageSmartCollection: (InventorySmartCollection) -> Unit,
    otherPaneTarget: InventoryOtherPaneTarget?,
    isTargetForOtherPane: Boolean,
    currentFolderDisplayName: String?,
    onMoveSelectionToOtherPane: (InventoryOtherPaneTarget) -> Unit,
    onCopySelectionToOtherPane: (InventoryOtherPaneTarget) -> Unit,
    onLinkSelectionToOtherPane: (InventoryOtherPaneTarget) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (isPipBoyTerminal) {
            PipBoyInventoryTerminalBody(
                host = host,
                ctx = ctx,
                uiState = uiState,
                enableCrossPaneDrag = enableCrossPaneDrag,
                inv = inv,
                crawlProgress = crawlProgress,
                activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                isOutfitSwapBusy = isOutfitSwapBusy,
                isOutfitMutationBusy = isOutfitMutationBusy,
                isConnected = isConnected,
                uiScope = uiScope,
                snack = snack,
                listState = listState,
                gridState = gridState,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                path = path,
                libraryPath = libraryPath,
                onPathChange = onPathChange,
                onLibraryPathChange = onLibraryPathChange,
                onSelectSubView = onSelectSubViewWithHistory,
                onNavigateToLocation = onNavigateToLocation,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                onNavigateBack = onNavigateBack,
                onNavigateForward = onNavigateForward,
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = onUndo,
                onRedo = onRedo,
                filterQuery = filterQuery,
                onFilterQueryChange = onFilterQueryChange,
                nowEpochSec = nowEpochSec,
                isLibraryTab = isLibraryTab,
                filterState = filterState,
                hasActiveSearch = hasActiveSearch,
                libraryRoot = libraryRoot,
                activePath = activePath,
                libraryMissing = libraryMissing,
                current = current,
                currentFolder = currentFolder,
                visible = resolvedView.visible,
                tabContext = resolvedView.tabContext,
                folders = resolvedView.folders,
                items = resolvedView.items,
                totalCount = resolvedView.totalCount,
                indexedCount = resolvedView.indexedCount,
                isLoaded = resolvedView.isLoaded,
                inventoryClipboard = inventoryClipboard,
                selectedTargets = selectedTargets,
                bulkCaps = bulkCaps,
                quickRecentItems = quickRecentItems,
                activeSubView = activeSubView,
                showInlineTabs = showInlineTabs,
                clearActiveSelection = clearActiveSelection,
                clearSearchAndFilters = clearSearchAndFilters,
                onPasteClipboard = onPasteClipboard,
                onPasteClipboardAsLink = onPasteClipboardAsLink,
                onClearClipboard = onClearClipboard,
                triggerManualRefresh = triggerManualRefresh,
                onRetryInventoryLoad = onRetryInventoryLoad,
                triggerUnloadedFoldersRefresh = triggerUnloadedFoldersRefresh,
                runBulkOperation = runBulkOperation,
                handlePrimaryItemTap = handlePrimaryItemTap,
                showOutfitNotice = showOutfitNotice,
                showOutfitError = showOutfitError,
                hasStatusBanners = hasStatusBanners,
                onLeadingHeaderStateChange = onPipBoyLeadingHeaderStateChange,
                effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
                onToggleSmartCollection = onToggleSmartCollection,
                onManageSmartCollection = onManageSmartCollection,
                otherPaneTarget = otherPaneTarget,
                isTargetForOtherPane = isTargetForOtherPane,
                currentFolderDisplayName = currentFolderDisplayName,
                onMoveSelectionToOtherPane = onMoveSelectionToOtherPane,
                onCopySelectionToOtherPane = onCopySelectionToOtherPane,
                onLinkSelectionToOtherPane = onLinkSelectionToOtherPane,
            )
        } else {
            ClassicInventoryBody(
                host = host,
                ctx = ctx,
                uiState = uiState,
                enableCrossPaneDrag = enableCrossPaneDrag,
                inv = inv,
                crawlProgress = crawlProgress,
                activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                isOutfitSwapBusy = isOutfitSwapBusy,
                isOutfitMutationBusy = isOutfitMutationBusy,
                isConnected = isConnected,
                uiScope = uiScope,
                snack = snack,
                listState = listState,
                gridState = gridState,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                path = path,
                libraryPath = libraryPath,
                onPathChange = onPathChange,
                onLibraryPathChange = onLibraryPathChange,
                onNavigateToLocation = onNavigateToLocation,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                onNavigateBack = onNavigateBack,
                onNavigateForward = onNavigateForward,
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = onUndo,
                onRedo = onRedo,
                filterQuery = filterQuery,
                onFilterQueryChange = onFilterQueryChange,
                nowEpochSec = nowEpochSec,
                isLibraryTab = isLibraryTab,
                filterState = filterState,
                hasActiveSearch = hasActiveSearch,
                libraryRoot = libraryRoot,
                activePath = activePath,
                libraryMissing = libraryMissing,
                current = current,
                currentFolder = currentFolder,
                visible = resolvedView.visible,
                tabContext = resolvedView.tabContext,
                folders = resolvedView.folders,
                items = resolvedView.items,
                totalCount = resolvedView.totalCount,
                indexedCount = resolvedView.indexedCount,
                isLoaded = resolvedView.isLoaded,
                inventoryClipboard = inventoryClipboard,
                selectedTargets = selectedTargets,
                bulkCaps = bulkCaps,
                hasStatusBanners = hasStatusBanners,
                quickRecentItems = quickRecentItems,
                clearActiveSelection = clearActiveSelection,
                clearSearchAndFilters = clearSearchAndFilters,
                onPasteClipboard = onPasteClipboard,
                onPasteClipboardAsLink = onPasteClipboardAsLink,
                onClearClipboard = onClearClipboard,
                triggerManualRefresh = triggerManualRefresh,
                onRetryInventoryLoad = onRetryInventoryLoad,
                triggerUnloadedFoldersRefresh = triggerUnloadedFoldersRefresh,
                runBulkOperation = runBulkOperation,
                handlePrimaryItemTap = handlePrimaryItemTap,
                onScrollableHeaderChange = onScrollableHeaderChange,
                showInlineTabs = showInlineTabs,
                activeSubView = activeSubView,
                onSelectSubView = onSelectSubView,
                otherPaneTarget = otherPaneTarget,
                isTargetForOtherPane = isTargetForOtherPane,
                currentFolderDisplayName = currentFolderDisplayName,
                onMoveSelectionToOtherPane = onMoveSelectionToOtherPane,
                onCopySelectionToOtherPane = onCopySelectionToOtherPane,
                onLinkSelectionToOtherPane = onLinkSelectionToOtherPane,
                effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
                onToggleSmartCollection = onToggleSmartCollection,
                onManageSmartCollection = onManageSmartCollection,
            )
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun InventoryEmptyRootState() {
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        maxWidth = 840.dp,
        contentModifier = Modifier.testTag("inventory_screen_content"),
    ) {
        LinkpointStateBlock(
            message = stringResource(FeatureInventoryR.string.commerce_inv_grid_sent_no_inventory),
            applyShellOverlayBottomPadding = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
