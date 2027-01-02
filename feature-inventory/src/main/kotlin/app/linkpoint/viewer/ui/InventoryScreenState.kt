package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.PendingInventoryRevealRequest
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.inventoryOrganizationController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private val UuidListSaver = listSaver<List<UUID>, String>(
    save = { list -> list.map(UUID::toString) },
    restore = { saved -> saved.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() } },
)

@Composable
internal fun rememberInventoryUiState(host: ViewerHost): InventoryUiState {
    val defaultLayoutMode = rememberPackDefaultInventoryLayoutMode()
    val initialLayoutMode = remember(host, defaultLayoutMode) {
        InventoryLayoutMode.fromPrefValue(
            value = host.prefs.inventoryLayoutModeOverride,
            defaultMode = defaultLayoutMode,
        )
    }
    val initialRecentsStripCollapsed = remember(host) { host.prefs.inventoryRecentsStripCollapsed }
    val initialSortSystemFoldersToTop = remember(host) { host.prefs.inventorySortSystemFoldersToTop }
    val initialAlwaysSortFoldersByName = remember(host) { host.prefs.inventoryAlwaysSortFoldersByName }
    val initialEmptyFolderVisibility = remember(host) { EmptyFolderVisibility.fromPrefValue(host.prefs.inventoryEmptyFolderVisibility) }
    var lastFailedRefreshFolderId by remember { mutableStateOf<UUID?>(null) }
    val notecardEditorModeSaver = remember(host) {
        notecardEditModeSaver(
            findItem = { itemId -> host.session.inventory.value.findItem(itemId) },
            sessionCache = host.notecardEditorSessions,
        )
    }
    var notecardEditorMode by rememberSaveable(stateSaver = notecardEditorModeSaver) {
        mutableStateOf<NotecardEditMode?>(null)
    }
    var linkManagerRequest by rememberSaveable(stateSaver = LinkManagerLaunchRequestSaver) {
        mutableStateOf<LinkManagerLaunchRequest?>(null)
    }
    val modalSaveableStates = rememberInventoryModalSaveableStates(host)
    val state = remember(host) {
        InventoryUiState(
            initialLayoutMode = initialLayoutMode,
            onPersistLayoutMode = { host.prefs.inventoryLayoutMode = it.prefValue },
            initialRecentsStripCollapsed = initialRecentsStripCollapsed,
            onPersistRecentsStripCollapsed = { host.prefs.inventoryRecentsStripCollapsed = it },
            getLastFailedRefreshFolderId = { lastFailedRefreshFolderId },
            setLastFailedRefreshFolderId = { lastFailedRefreshFolderId = it },
            getNotecardEditorMode = { notecardEditorMode },
            setNotecardEditorMode = { notecardEditorMode = it },
            getLinkManagerRequest = { linkManagerRequest },
            setLinkManagerRequest = { linkManagerRequest = it },
            modalSaveableStates = modalSaveableStates,
            initialSortSystemFoldersToTop = initialSortSystemFoldersToTop,
            onPersistSortSystemFoldersToTop = { host.prefs.inventorySortSystemFoldersToTop = it },
            initialAlwaysSortFoldersByName = initialAlwaysSortFoldersByName,
            onPersistAlwaysSortFoldersByName = { host.prefs.inventoryAlwaysSortFoldersByName = it },
            initialEmptyFolderVisibility = initialEmptyFolderVisibility,
            onPersistEmptyFolderVisibility = { host.prefs.inventoryEmptyFolderVisibility = it.prefValue },
        )
    }
    SyncUnsetInventoryLayoutMode(host, defaultLayoutMode, state::applyPackDefaultLayoutMode)
    return state
}

internal class InventoryScreenNavState(
    val isPrimaryInstance: Boolean,
    val ctx: Context,
    val inv: InventoryState,
    val wornWearables: Map<WearableType, List<WornWearable>>,
    val wornAttachmentIds: Set<UUID>,
    val activeOutfitOperationFolderId: UUID?,
    val isOutfitMutationBusy: Boolean,
    val connectionState: ConnectionState,
    val isConnected: Boolean,
    val crawlProgress: InventoryCrawlProgress,
    val rlvaEnabled: Boolean,
    val reduceMotion: Boolean,
    val pendingReveal: PendingInventoryRevealRequest?,
    val inventoryClipboard: List<InventoryClipboardItem>,
    val undoState: InventoryUndoState,
    val uiScope: CoroutineScope,
    val listState: LazyListState,
    val gridState: LazyGridState,
    val hostSnack: SnackbarHostState?,
    val fallbackSnack: SnackbarHostState,
    val snack: SnackbarHostState,
    val uiState: InventoryUiState,
    val paneDisplayLabel: String,
    val path: List<UUID>,
    val libraryPath: List<UUID>,
    val setSecondaryPath: (List<UUID>) -> Unit,
    val setSecondaryLibraryPath: (List<UUID>) -> Unit,
    val filterQuery: String,
    val onFilterQueryChange: (String) -> Unit,
    val activeSubView: String,
    val navHistory: InventoryNavigationHistoryState,
    val activeTab: InventoryTab,
    val isLibraryTab: Boolean,
    val inventoryLocked: Boolean,
    val filterState: InventoryFilterState,
    val effectiveActiveSmartCollectionId: String?,
    val root: UUID?,
    val libraryRoot: UUID?,
    val hasActiveSearch: Boolean,
    val inventoryBackEnabled: Boolean,
    val selectSubView: (String, Boolean) -> Unit,
    val clearActiveSelection: () -> Unit,
    val clearSearchAndFilters: () -> Unit,
    val currentToggleSmartCollection: (InventorySmartCollection) -> Unit,
    val navigateToLocation: (InventoryNavigationLocation, Boolean) -> Unit,
    val navigateToPath: (List<UUID>) -> Unit,
    val navigateToLibraryPath: (List<UUID>) -> Unit,
    val stepNavigationBack: () -> Unit,
    val stepNavigationForward: () -> Unit,
    val applyFindOriginalResolution: (FindOriginalResolution) -> Unit,
    val handleInventoryBack: () -> Unit,
)

@Composable
internal fun rememberInventoryScreenNavState(
    host: ViewerHost,
    instanceId: String,
): InventoryScreenNavState {
    val isPrimaryInstance = instanceId == InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val reduceMotion by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val pendingReveal by host.pendingInventoryReveal.collectAsStateWithLifecycle()
    val inventoryClipboard by host.inventoryClipboard.collectAsStateWithLifecycle()
    val undoState by host.inventoryUndoCoordinator.state.collectAsStateWithLifecycle()
    val uiScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val uiState = rememberInventoryUiState(host)
    val findOriginalNotLoadedMsg = stringResource(FeatureInventoryR.string.inventory_find_original_not_loaded)
    val findOriginalBrokenMsg = stringResource(FeatureInventoryR.string.inventory_find_original_broken)
    val navTargetMissingMsg = stringResource(FeatureInventoryR.string.inventory_nav_target_missing)
    val paneDisplayLabel = when {
        isPrimaryInstance -> stringResource(FeatureInventoryR.string.social_info_inventory_title)

        instanceId == InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID ->
            stringResource(FeatureInventoryR.string.inventory_secondary_pane_label)

        else -> {
            val num = LpLayoutModel.inventoryInstanceNumber(instanceId) ?: 2
            stringResource(FeatureInventoryR.string.inventory_window_numbered_title, num)
        }
    }
    val initialPaneState = remember(host, instanceId) {
        host.inventoryPaneCoordinator.paneState(instanceId)
    }
    var secondaryPath by rememberSaveable(instanceId, stateSaver = UuidListSaver) {
        mutableStateOf(initialPaneState.path)
    }
    var secondaryLibraryPath by rememberSaveable(instanceId, stateSaver = UuidListSaver) {
        mutableStateOf(initialPaneState.libraryPath)
    }
    val path = if (isPrimaryInstance) {
        host.inventoryNavigation.allPath.collectAsStateWithLifecycle().value
    } else {
        secondaryPath
    }
    val libraryPath = if (isPrimaryInstance) {
        host.inventoryNavigation.libraryPath.collectAsStateWithLifecycle().value
    } else {
        secondaryLibraryPath
    }
    var filterQuery by rememberSaveable(instanceId) {
        mutableStateOf(initialPaneState.filterQuery)
    }
    var secondarySubView by rememberSaveable(instanceId) {
        mutableStateOf(initialPaneState.activeSubView)
    }
    var secondaryNavHistory by remember(instanceId) {
        mutableStateOf(initialPaneState.navigationHistory)
    }
    val activeSubView = if (isPrimaryInstance) {
        val primarySubViewFlow = remember(host) {
            host.subViews.activeSubViewFlow(ScreenSubViewRegistry.SCREEN_INVENTORY)
        }
        primarySubViewFlow.collectAsStateWithLifecycle(
            initialValue = host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_INVENTORY),
        ).value.ifBlank { "all" }
    } else {
        secondarySubView
    }
    val navHistory = if (isPrimaryInstance) {
        host.inventoryNavigation.history.collectAsStateWithLifecycle().value
    } else {
        secondaryNavHistory
    }
    val activeTab = resolveInventorySubViewTab(activeSubView)
    val isLibraryTab = activeTab == InventoryTab.LIBRARY

    fun updateNavHistory(next: InventoryNavigationHistoryState) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.history.value = next
        } else {
            secondaryNavHistory = next
        }
        host.inventoryPaneCoordinator.updatePane(instanceId) {
            it.copy(navigationHistory = next)
        }
    }

    fun selectSubView(key: String, recordHistory: Boolean = true) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.selectTab(key, recordHistory = recordHistory)
        } else {
            if (recordHistory) {
                val targetTab = resolveInventorySubViewTab(key)
                val targetPath = when (targetTab) {
                    InventoryTab.LIBRARY -> secondaryLibraryPath
                    InventoryTab.ALL -> secondaryPath
                    else -> emptyList()
                }
                val from = InventoryNavigationLocation(
                    tab = activeTab,
                    path = when (activeTab) {
                        InventoryTab.LIBRARY -> libraryPath
                        InventoryTab.ALL -> path
                        else -> emptyList()
                    },
                )
                val to = InventoryNavigationLocation(tab = targetTab, path = targetPath)
                updateNavHistory(navHistory.recordTransition(from = from, to = to))
            }
            secondarySubView = key
        }
        host.inventoryPaneCoordinator.updatePane(instanceId, bumpFocus = true) {
            it.copy(activeSubView = key)
        }
    }

    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val pendingLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
    LaunchedEffect(pendingLinkManager, isPrimaryInstance) {
        if (isPrimaryInstance && pendingLinkManager != null) {
            val consumed = host.consumePendingOpenLinkManager()
            if (consumed != null) {
                uiState.linkManagerRequest = consumed
            }
        }
    }
    val filterState = remember(uiState.baseFilterState, activeTab, uiState.emptyFolderVisibility) {
        uiState.baseFilterState.copy(tab = activeTab, emptyFolderVisibility = uiState.emptyFolderVisibility)
    }
    val effectiveActiveSmartCollectionId = remember(
        uiState.activeSmartCollectionId,
        uiState.smartCollections,
        filterState,
        uiState.selectedAssetTypes,
        uiState.sortOrder,
        filterQuery,
        uiState.recentWindow,
        uiState.activeSmartCollectionBaselineRecentWindow,
    ) {
        resolveEffectiveActiveSmartCollectionId(
            candidatePresetId = uiState.activeSmartCollectionId,
            presets = uiState.smartCollections,
            filterState = filterState,
            selectedAssetTypes = uiState.selectedAssetTypes,
            sortOrder = uiState.sortOrder,
            filterQuery = filterQuery,
            recentWindow = uiState.recentWindow,
            baselineRecentWindow = uiState.activeSmartCollectionBaselineRecentWindow,
        )
    }
    val root = inv.rootId
    val libraryRoot = inv.libraryRootId
    val hasActiveSearch = filterQuery.isNotBlank() ||
        uiState.selectedAssetTypes.isNotEmpty() ||
        filterState.hasActiveItemFilter ||
        filterState.includeTrash

    fun clearActiveSelection() {
        if (uiState.selectionState.hasSelection) {
            uiState.selectionState = uiState.selectionState.clearSelection()
        }
    }

    fun clearSearchAndFilters() {
        clearActiveSelection()
        filterQuery = ""
        uiState.selectedAssetTypes = emptySet()
        uiState.baseFilterState = InventoryFilterState(tab = uiState.baseFilterState.tab)
        uiState.emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW
        uiState.clearActiveSmartCollection()
    }

    fun toggleSmartCollection(preset: InventorySmartCollection) {
        clearActiveSelection()
        if (effectiveActiveSmartCollectionId == preset.id) {
            clearSearchAndFilters()
            return
        }
        val decoded = preset.filterSpec.toInventorySelection()
        filterQuery = ""
        uiState.baseFilterState = decoded.filterState
        uiState.selectedAssetTypes = decoded.selectedAssetTypes
        uiState.emptyFolderVisibility = decoded.filterState.emptyFolderVisibility
        uiState.activeSmartCollectionId = preset.id
        uiState.activeSmartCollectionBaselineRecentWindow = if (decoded.filterState.tab == InventoryTab.RECENT) {
            uiState.recentWindow
        } else {
            null
        }
        if (decoded.filterState.tab != activeTab) {
            uiState.pendingSmartCollectionTabSwitchTarget = decoded.filterState.tab
            val targetSubView = InventoryNavigationLocation(
                tab = decoded.filterState.tab,
                path = emptyList(),
            ).subViewKey()
            selectSubView(targetSubView, recordHistory = true)
        } else {
            uiState.pendingSmartCollectionTabSwitchTarget = null
        }
        decoded.sortOrder?.let { uiState.sortOrder = it }
    }
    val currentToggleSmartCollection by rememberUpdatedState<(InventorySmartCollection) -> Unit>({ preset ->
        toggleSmartCollection(preset)
    })

    fun currentNavigationLocation(): InventoryNavigationLocation = InventoryNavigationLocation(
        tab = activeTab,
        path = when (activeTab) {
            InventoryTab.LIBRARY -> libraryPath
            InventoryTab.ALL -> path
            else -> emptyList()
        },
    )

    fun applySecondaryNavigationLocation(target: InventoryNavigationLocation) {
        selectSubView(target.subViewKey(), recordHistory = false)
        when (target.tab) {
            InventoryTab.LIBRARY -> secondaryLibraryPath = target.path
            InventoryTab.ALL -> secondaryPath = target.path
            else -> Unit
        }
    }

    fun navigateToLocation(target: InventoryNavigationLocation, recordHistory: Boolean = true) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.navigateToLocation(target = target, recordHistory = recordHistory)
        } else {
            if (recordHistory) {
                val from = currentNavigationLocation()
                updateNavHistory(navHistory.recordTransition(from = from, to = target))
            }
            applySecondaryNavigationLocation(target)
        }
    }

    fun navigateToPath(newPath: List<UUID>) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.navigateToAllPath(newPath = newPath, recordHistory = true)
        } else {
            navigateToLocation(
                target = InventoryNavigationLocation(tab = InventoryTab.ALL, path = newPath),
                recordHistory = true,
            )
        }
    }

    fun navigateToLibraryPath(newPath: List<UUID>) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.navigateToLibraryPath(newPath = newPath, recordHistory = true)
        } else {
            navigateToLocation(
                target = InventoryNavigationLocation(tab = InventoryTab.LIBRARY, path = newPath),
                recordHistory = true,
            )
        }
    }

    fun stepNavigationBack() {
        if (uiState.mutationBusy || inventoryLocked) return
        val result = if (isPrimaryInstance) {
            host.inventoryNavigation.stepBack(inv = inv)
        } else {
            navHistory.stepBack(
                current = currentNavigationLocation(),
                inv = inv,
            ).also { step ->
                updateNavHistory(step.state)
                step.target?.let(::applySecondaryNavigationLocation)
            }
        }
        val target = result.target
        if (target != null) {
            clearSearchAndFilters()
            uiState.pipBoySearchExpanded = false
        } else if (result.skippedStaleCount > 0) {
            val _ = uiScope.launch {
                snack.currentSnackbarData?.dismiss()
                val _ = snack.showSnackbar(
                    message = navTargetMissingMsg,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    fun stepNavigationForward() {
        if (uiState.mutationBusy || inventoryLocked) return
        val result = if (isPrimaryInstance) {
            host.inventoryNavigation.stepForward(inv = inv)
        } else {
            navHistory.stepForward(
                current = currentNavigationLocation(),
                inv = inv,
            ).also { step ->
                updateNavHistory(step.state)
                step.target?.let(::applySecondaryNavigationLocation)
            }
        }
        val target = result.target
        if (target != null) {
            clearSearchAndFilters()
            uiState.pipBoySearchExpanded = false
        } else if (result.skippedStaleCount > 0) {
            val _ = uiScope.launch {
                snack.currentSnackbarData?.dismiss()
                val _ = snack.showSnackbar(
                    message = navTargetMissingMsg,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    LaunchedEffect(inv) {
        if (isPrimaryInstance) {
            host.inventoryNavigation.reconcileAndPrune(inv)
            host.inventoryUndoCoordinator.pruneStale(inv)
        } else {
            updateNavHistory(navHistory.pruneMissing(inv))
        }
    }
    LaunchedEffect(activeTab) {
        clearActiveSelection()
        if (activeTab == InventoryTab.LIBRARY && uiState.selectionState.isMultiSelectMode) {
            uiState.selectionState = uiState.selectionState.exitMultiSelect()
        }
        val pendingTarget = uiState.pendingSmartCollectionTabSwitchTarget
        uiState.pendingSmartCollectionTabSwitchTarget = null
        uiState.sortOrder = resolveTabSwitchSortOrder(
            activeTab = activeTab,
            currentSortOrder = uiState.sortOrder,
            pendingPresetTabTarget = pendingTarget,
        )
    }

    fun applyFindOriginalResolution(resolution: FindOriginalResolution) {
        when (resolution) {
            is FindOriginalResolution.Resolved -> {
                if (uiState.selectionState.isMultiSelectMode) {
                    uiState.selectionState = uiState.selectionState.exitMultiSelect()
                }
                clearSearchAndFilters()
                val targetLocation = InventoryNavigationLocation(
                    tab = if (resolution.isLibrary) InventoryTab.LIBRARY else InventoryTab.ALL,
                    path = resolution.navigationPath,
                )
                navigateToLocation(target = targetLocation, recordHistory = true)
                uiState.sortOrder = InventorySortOrder.NAME_ASC
                uiState.pendingScrollTarget = resolution
            }

            is FindOriginalResolution.NotYetLoaded -> {
                host.session.startInventoryCrawl()
                val _ = uiScope.launch {
                    snack.currentSnackbarData?.dismiss()
                    val _ = snack.showSnackbar(
                        message = findOriginalNotLoadedMsg,
                        duration = SnackbarDuration.Short,
                    )
                }
            }

            is FindOriginalResolution.Broken -> {
                val _ = uiScope.launch {
                    snack.currentSnackbarData?.dismiss()
                    val _ = snack.showSnackbar(
                        message = findOriginalBrokenMsg,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    LaunchedEffect(uiState.highlightedEntryId) {
        if (uiState.highlightedEntryId != null) {
            delay(2200L)
            uiState.highlightedEntryId = null
        }
    }
    val inventoryBackEnabled = isPrimaryInstance && !uiState.showAssetUpload && (
        uiState.mutationBusy ||
            uiState.selectionState.isMultiSelectMode ||
            hasActiveSearch ||
            navHistory.canGoBack ||
            filterState.tab != InventoryTab.ALL ||
            path.isNotEmpty() ||
            libraryPath.isNotEmpty()
        )
    val handleInventoryBack: () -> Unit = {
        if (!uiState.mutationBusy) {
            when {
                uiState.selectionState.isMultiSelectMode -> uiState.selectionState = uiState.selectionState.exitMultiSelect()

                hasActiveSearch -> clearSearchAndFilters()

                navHistory.canGoBack -> stepNavigationBack()

                isLibraryTab && libraryPath.isNotEmpty() -> {
                    clearActiveSelection()
                    navigateToLocation(
                        target = InventoryNavigationLocation(
                            tab = InventoryTab.LIBRARY,
                            path = libraryPath.dropLast(1),
                        ),
                        recordHistory = false,
                    )
                }

                filterState.tab != InventoryTab.ALL -> {
                    clearActiveSelection()
                    selectSubView("all", recordHistory = false)
                    uiState.sortOrder = InventorySortOrder.NAME_ASC
                }

                else -> {
                    clearActiveSelection()
                    navigateToLocation(
                        target = InventoryNavigationLocation(
                            tab = InventoryTab.ALL,
                            path = path.dropLast(1),
                        ),
                        recordHistory = false,
                    )
                }
            }
        }
    }

    return InventoryScreenNavState(
        isPrimaryInstance = isPrimaryInstance,
        ctx = ctx,
        inv = inv,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        activeOutfitOperationFolderId = activeOutfitOperationFolderId,
        isOutfitMutationBusy = isOutfitMutationBusy,
        connectionState = connectionState,
        isConnected = isConnected,
        crawlProgress = crawlProgress,
        rlvaEnabled = rlvaEnabled,
        reduceMotion = reduceMotion,
        pendingReveal = pendingReveal,
        inventoryClipboard = inventoryClipboard,
        undoState = undoState,
        uiScope = uiScope,
        listState = listState,
        gridState = gridState,
        hostSnack = hostSnack,
        fallbackSnack = fallbackSnack,
        snack = snack,
        uiState = uiState,
        paneDisplayLabel = paneDisplayLabel,
        path = path,
        libraryPath = libraryPath,
        setSecondaryPath = { secondaryPath = it },
        setSecondaryLibraryPath = { secondaryLibraryPath = it },
        filterQuery = filterQuery,
        onFilterQueryChange = { filterQuery = it },
        activeSubView = activeSubView,
        navHistory = navHistory,
        activeTab = activeTab,
        isLibraryTab = isLibraryTab,
        inventoryLocked = inventoryLocked,
        filterState = filterState,
        effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
        root = root,
        libraryRoot = libraryRoot,
        hasActiveSearch = hasActiveSearch,
        inventoryBackEnabled = inventoryBackEnabled,
        selectSubView = ::selectSubView,
        clearActiveSelection = ::clearActiveSelection,
        clearSearchAndFilters = ::clearSearchAndFilters,
        currentToggleSmartCollection = currentToggleSmartCollection,
        navigateToLocation = ::navigateToLocation,
        navigateToPath = ::navigateToPath,
        navigateToLibraryPath = ::navigateToLibraryPath,
        stepNavigationBack = ::stepNavigationBack,
        stepNavigationForward = ::stepNavigationForward,
        applyFindOriginalResolution = ::applyFindOriginalResolution,
        handleInventoryBack = handleInventoryBack,
    )
}

internal class InventoryScreenActiveState(
    val isPipBoyTerminal: Boolean,
    val activePath: List<UUID>,
    val libraryMissing: Boolean,
    val current: UUID,
    val currentFolder: InventoryFolder?,
    val trashId: UUID?,
    val lostAndFoundId: UUID?,
    val selectedTargets: List<InventoryTarget>,
    val bulkCaps: InventoryBulkCapabilities,
    val otherPaneTarget: InventoryOtherPaneTarget?,
    val isTargetForOtherPane: Boolean,
    val currentFolderDisplayName: String?,
    val actionRunners: InventoryScreenActionRunners,
    val persistedLastLogoffEpochSec: Long?,
    val nowEpochSec: Long,
    val resolvedView: InventoryResolvedViewState,
    val quickRecentItems: List<InventoryItem>,
    val hasStatusBanners: Boolean,
    val triggerManualRefresh: (UUID) -> Unit,
    val retryInventoryLoad: () -> Unit,
    val triggerUnloadedFoldersRefresh: (List<UUID>) -> Unit,
    val handlePrimaryItemTap: (InventoryItem) -> Unit,
    val onScrollableHeaderChange: (Boolean) -> Unit,
    val onPipBoyLeadingHeaderStateChange: (Boolean, Boolean) -> Unit,
)

@Composable
internal fun rememberInventoryScreenActiveState(
    host: ViewerHost,
    instanceId: String,
    nav: InventoryScreenNavState,
    root: UUID,
): InventoryScreenActiveState {
    val uiState = nav.uiState
    val inv = nav.inv
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val controllerSmartCollections by host.inventoryOrganizationController.smartCollections.collectAsStateWithLifecycle()
    val controllerItemTags by host.inventoryOrganizationController.itemTags.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val paneTargetsSnapshot by host.inventoryPaneCoordinator.paneTargets.collectAsStateWithLifecycle()
    val mountedInstances by host.inventoryPaneCoordinator.mountedInstances.collectAsStateWithLifecycle()
    val rlvaAllowsShare = remember(nav.rlvaEnabled, rlvaRestrictions) {
        !nav.rlvaEnabled || host.session.rlva.canShareWithAnyResident()
    }
    val rlvaAllowsRez = remember(nav.rlvaEnabled, rlvaRestrictions) {
        !nav.rlvaEnabled || host.session.rlva.canRez()
    }
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val isSecondLifeGrid = gridCapabilityProfile.platform != app.linkpoint.core.net.GridPlatform.OPENSIM &&
        gridCapabilityProfile.platform != app.linkpoint.core.net.GridPlatform.LOCAL
    val selectedTargets = remember(inv, uiState.selectionState.selectedIds) {
        InventoryActionLogic.resolveSelectedTargets(inv, uiState.selectionState.selectedIds)
    }
    val bulkCaps = remember(
        inv,
        selectedTargets,
        nav.wornWearables,
        nav.wornAttachmentIds,
        rlvaAllowsShare,
        rlvaAllowsRez,
        isSecondLifeGrid,
        host.session.allowNoCopyRezRestoreToWorld,
    ) {
        InventoryActionLogic.bulkCapabilitiesFor(
            state = inv,
            targets = selectedTargets,
            wornWearables = nav.wornWearables,
            wornAttachmentIds = nav.wornAttachmentIds,
            rlvaAllowsShare = rlvaAllowsShare,
            rlvaAllowsRez = rlvaAllowsRez,
            isSecondLifeGrid = isSecondLifeGrid,
            allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
        )
    }

    val activePath = if (nav.isLibraryTab) nav.libraryPath else nav.path
    val libraryMissing = nav.isLibraryTab && nav.libraryRoot == null
    val current: UUID = if (nav.isLibraryTab) {
        nav.libraryRoot?.let { nav.libraryPath.lastOrNull() ?: it } ?: root
    } else {
        nav.path.lastOrNull() ?: root
    }
    val currentFolder = if (libraryMissing) null else inv.folders[current]
    val trashId = inv.trashFolderId()
    val lostAndFoundId = inv.lostAndFoundFolderId()
    val defaultLoadError = stringResource(FeatureInventoryR.string.inventory_load_failed)
    val paneWritableFolderId: UUID? = when {
        nav.hasActiveSearch || libraryMissing -> null
        nav.activeTab == InventoryTab.ALL -> current
        nav.activeTab == InventoryTab.INBOX -> inv.receivedItemsFolderId()
        else -> null
    }
    LaunchedEffect(
        instanceId,
        nav.paneDisplayLabel,
        nav.activeSubView,
        nav.path,
        nav.libraryPath,
        nav.filterQuery,
        uiState.selectionState.selectedIds,
        paneWritableFolderId,
    ) {
        host.inventoryPaneCoordinator.updatePane(instanceId) { existing ->
            existing.copy(
                displayLabel = nav.paneDisplayLabel,
                activeSubView = nav.activeSubView,
                path = nav.path,
                libraryPath = nav.libraryPath,
                filterQuery = nav.filterQuery,
                selectedIds = uiState.selectionState.selectedIds,
                currentFolderId = paneWritableFolderId,
            )
        }
    }
    val otherPaneTarget = remember(instanceId, inv, paneTargetsSnapshot, mountedInstances) {
        host.inventoryPaneCoordinator.resolveOtherPaneTarget(
            sourceInstanceId = instanceId,
            inv = inv,
            targetsSnapshot = paneTargetsSnapshot,
            mountedSnapshot = mountedInstances,
        )
    }
    val isTargetForOtherPane = remember(instanceId, inv, paneTargetsSnapshot, mountedInstances) {
        host.inventoryPaneCoordinator.isTargetForAnotherPane(
            instanceId = instanceId,
            inv = inv,
            targetsSnapshot = paneTargetsSnapshot,
            mountedSnapshot = mountedInstances,
        )
    }
    val currentFolderDisplayName = currentFolder?.name?.ifBlank {
        stringResource(FeatureInventoryR.string.social_info_my_inventory)
    }

    val actionRunners = rememberInventoryScreenActionRunners(
        host = host,
        ctx = nav.ctx,
        uiState = uiState,
        uiScope = nav.uiScope,
        snack = nav.snack,
        inv = inv,
        selectedTargets = selectedTargets,
        isConnected = nav.isConnected,
        inventoryLocked = nav.inventoryLocked,
    )

    val selfId = host.session.selfId
    val selfName = host.session.selfName
    val activeAccountKey = remember(
        host,
        nav.connectionState,
        activeGrid.key,
        activeGridCacheKey,
        selfId,
        selfName,
        savedAccounts,
        host.prefs.gridKey,
        host.prefs.rememberedName,
    ) {
        host.activeAccountKey()
    }
    LaunchedEffect(host, activeAccountKey) {
        host.inventoryOrganizationController.ensureAccountBound(activeAccountKey)
        host.inventoryOrganizationController.ensureHydrated()
    }
    if (uiState.smartCollections != controllerSmartCollections) {
        uiState.smartCollections = controllerSmartCollections
    }
    if (uiState.itemTags != controllerItemTags) {
        uiState.itemTags = controllerItemTags
    }
    LaunchedEffect(controllerSmartCollections, uiState.activeSmartCollectionId) {
        if (uiState.activeSmartCollectionId != null && controllerSmartCollections.none { it.id == uiState.activeSmartCollectionId }) {
            uiState.clearActiveSmartCollection()
        }
    }
    val persistedLastLogoffEpochSec = remember(activeAccountKey, host.session.loginTimestampSec, nav.isConnected) {
        host.prefs.getLastLogoffEpochSec(activeAccountKey)
    }
    val nowEpochSec = remember(inv, nav.filterState.tab, nav.filterState.dateFilter, uiState.recentWindow, uiState.forceRefreshNonce) {
        System.currentTimeMillis() / 1000L
    }
    val minCreationDateSec = remember(nav.filterState.tab, uiState.recentWindow, nowEpochSec, host.session.loginTimestampSec) {
        if (nav.filterState.tab == InventoryTab.RECENT) {
            uiState.recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec)
        } else {
            0
        }
    }
    val isBrowseMode = InventoryActionLogic.isBrowseMode(
        query = nav.filterQuery,
        filter = nav.filterState,
        selectedAssetTypes = uiState.selectedAssetTypes,
    )
    val resolvedView = rememberInventoryResolvedViewState(
        inv = inv,
        crawlProgress = nav.crawlProgress,
        current = current,
        sortOrder = uiState.sortOrder,
        sortSystemFoldersToTop = uiState.sortSystemFoldersToTop,
        alwaysSortFoldersByName = uiState.alwaysSortFoldersByName,
        emptyFolderVisibility = uiState.emptyFolderVisibility,
        isBrowseMode = isBrowseMode,
        isLibraryTab = nav.isLibraryTab,
        libraryMissing = libraryMissing,
        filterState = nav.filterState,
        asyncVisible = uiState.asyncVisible,
        loading = uiState.loading,
        error = uiState.error,
    )

    fun triggerManualRefresh(folderId: UUID) {
        if (folderId == current) {
            uiState.forceRefreshNonce++
            return
        }
        launchInventoryFolderFetch(
            scope = nav.uiScope,
            ctx = nav.ctx,
            uiState = uiState,
            defaultLoadError = defaultLoadError,
            failedFolderId = folderId,
        ) {
            host.session.fetchInventoryFolder(folderId, force = true)
        }
    }

    fun retryInventoryLoad() {
        val failedFolderId = uiState.lastFailedRefreshFolderId
        if (failedFolderId != null && failedFolderId != current) {
            triggerManualRefresh(failedFolderId)
        } else {
            uiState.inventoryLoadAttempt++
        }
    }

    fun triggerUnloadedFoldersRefresh(folderIds: List<UUID>) {
        if (folderIds.isEmpty()) return
        val hasPersonalFetchCap = !host.session.capabilities.value["FetchInventoryDescendents2"].isNullOrBlank()
        if (nav.filterState.tab != InventoryTab.LIBRARY && hasPersonalFetchCap) {
            uiState.error = null
            uiState.canRetryInventoryLoad = false
            uiState.lastFailedRefreshFolderId = null
            host.session.startInventoryCrawl(essentialOnly = false)
            return
        }
        launchInventoryFolderFetch(
            scope = nav.uiScope,
            ctx = nav.ctx,
            uiState = uiState,
            defaultLoadError = defaultLoadError,
            failedFolderId = folderIds.firstOrNull(),
        ) {
            host.session.fetchInventoryFolders(folderIds)
        }
    }

    val splitSelection = LocalNonWorldSplitSelection.current
    InventorySplitSelectionOpenEffect(
        splitSelection = splitSelection,
        host = host,
        ctx = nav.ctx,
        inv = inv,
        uiState = uiState,
        clearSearchAndFilters = nav.clearSearchAndFilters,
        navigateToLocation = { target -> nav.navigateToLocation(target, true) },
    )
    fun handlePrimaryItemTap(item: InventoryItem) {
        dispatchInventoryPrimaryItemTap(
            splitSelection = splitSelection,
            host = host,
            ctx = nav.ctx,
            inv = inv,
            uiState = uiState,
            item = item,
            clearSearchAndFilters = nav.clearSearchAndFilters,
            navigateToLocation = nav.navigateToLocation,
        )
    }

    val isPipBoyTerminal = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    var scrollStickyToolbarInsideList by remember { mutableStateOf(false) }
    var pipBoyFoldedCommandBar by remember { mutableStateOf(false) }
    var pipBoyFoldedTopThumbTabs by remember { mutableStateOf(false) }
    if (isPipBoyTerminal) {
        SideEffect {
            scrollStickyToolbarInsideList = false
        }
    } else {
        SideEffect {
            pipBoyFoldedCommandBar = false
            pipBoyFoldedTopThumbTabs = false
        }
    }
    val unpackProgressState by host.unpackProgress.collectAsStateWithLifecycle()
    val quickRecentsCutoffSec = uiState.recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec)
    val shouldShowQuickRecents = nav.filterState.tab == InventoryTab.ALL && !resolvedView.visible.isGlobalSearch
    val quickRecentItems = rememberQuickRecentItems(
        inv = inv,
        cutoffSec = quickRecentsCutoffSec,
        shouldShow = shouldShowQuickRecents,
        isCrawling = nav.crawlProgress.isCrawling,
    )
    val hasStatusBanners = rememberInventoryHasStatusBanners(
        visible = resolvedView.visible,
        uiState = uiState,
        unpackProgressState = unpackProgressState,
        tabContext = resolvedView.tabContext,
        inv = inv,
        folders = resolvedView.folders,
        items = resolvedView.items,
        tab = nav.filterState.tab,
        filterQuery = nav.filterQuery,
        inventoryClipboard = nav.inventoryClipboard,
        activeGridCacheKey = activeGridCacheKey,
        selfId = host.session.selfId,
    )
    val leadingHeaderItemCount = when {
        nav.filterState.tab == InventoryTab.MARKETPLACE -> 0

        isPipBoyTerminal -> pipBoyInventoryLeadingHeaderItemCount(
            hasQuickRecents = quickRecentItems.isNotEmpty(),
            hasTopThumbTabs = pipBoyFoldedTopThumbTabs,
            hasFoldedCommandBar = pipBoyFoldedCommandBar,
            hasSmartCollections = uiState.smartCollections.isNotEmpty() && !nav.isLibraryTab,
            hasStatusBanners = hasStatusBanners,
        )

        else -> classicInventoryLeadingHeaderItemCount(
            hasStatusBanners = hasStatusBanners,
            hasQuickRecents = quickRecentItems.isNotEmpty(),
            scrollStickyToolbarInsideList = scrollStickyToolbarInsideList,
        )
    }

    InventoryLoadingEffects(
        host = host,
        instanceId = instanceId,
        displayLabel = nav.paneDisplayLabel,
        uiState = uiState,
        inv = inv,
        root = root,
        libraryRoot = nav.libraryRoot,
        isLibraryTab = nav.isLibraryTab,
        libraryMissing = libraryMissing,
        path = nav.path,
        libraryPath = nav.libraryPath,
        onPathChange = { next ->
            if (nav.isPrimaryInstance) {
                host.inventoryNavigation.setAllPathWithoutHistory(next)
            } else {
                nav.setSecondaryPath(next)
            }
        },
        onLibraryPathChange = { next ->
            if (nav.isPrimaryInstance) {
                host.inventoryNavigation.setLibraryPathWithoutHistory(next)
            } else {
                nav.setSecondaryLibraryPath(next)
            }
        },
        filterQuery = nav.filterQuery,
        activePath = activePath,
        current = current,
        filterState = nav.filterState,
        wornWearables = nav.wornWearables,
        wornAttachmentIds = nav.wornAttachmentIds,
        crawlProgress = nav.crawlProgress,
        minCreationDateSec = minCreationDateSec,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = persistedLastLogoffEpochSec,
        loginEpochSec = host.session.loginTimestampSec,
        clearActiveSelection = nav.clearActiveSelection,
        folders = resolvedView.folders,
        items = resolvedView.items,
        isBrowseMode = isBrowseMode,
        isLoaded = resolvedView.isLoaded,
        reduceMotion = nav.reduceMotion,
        listState = nav.listState,
        gridState = nav.gridState,
        leadingHeaderItemCount = leadingHeaderItemCount,
        defaultLoadError = defaultLoadError,
    )
    InventoryNestedHeaderEffect(
        isPrimaryInstance = nav.isPrimaryInstance,
        activePathSize = activePath.size,
        hasActiveSearch = nav.hasActiveSearch,
        filterQuery = nav.filterQuery,
        currentFolderName = currentFolder?.name,
        handleInventoryBack = nav.handleInventoryBack,
    )

    return InventoryScreenActiveState(
        isPipBoyTerminal = isPipBoyTerminal,
        activePath = activePath,
        libraryMissing = libraryMissing,
        current = current,
        currentFolder = currentFolder,
        trashId = trashId,
        lostAndFoundId = lostAndFoundId,
        selectedTargets = selectedTargets,
        bulkCaps = bulkCaps,
        otherPaneTarget = otherPaneTarget,
        isTargetForOtherPane = isTargetForOtherPane,
        currentFolderDisplayName = currentFolderDisplayName,
        actionRunners = actionRunners,
        persistedLastLogoffEpochSec = persistedLastLogoffEpochSec,
        nowEpochSec = nowEpochSec,
        resolvedView = resolvedView,
        quickRecentItems = quickRecentItems,
        hasStatusBanners = hasStatusBanners,
        triggerManualRefresh = ::triggerManualRefresh,
        retryInventoryLoad = ::retryInventoryLoad,
        triggerUnloadedFoldersRefresh = ::triggerUnloadedFoldersRefresh,
        handlePrimaryItemTap = ::handlePrimaryItemTap,
        onScrollableHeaderChange = { scrollStickyToolbarInsideList = it },
        onPipBoyLeadingHeaderStateChange = { foldedCommandBar, foldedTopThumbTabs ->
            pipBoyFoldedCommandBar = foldedCommandBar
            pipBoyFoldedTopThumbTabs = foldedTopThumbTabs
        },
    )
}

internal data class InventoryResolvedViewState(
    val visible: InventoryVisibleEntries,
    val tabContext: InventoryTabFolderContext,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val totalCount: Int,
    val indexedCount: Int,
    val isLoaded: Boolean,
)

@Composable
internal fun rememberInventoryResolvedViewState(
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    current: UUID,
    sortOrder: InventorySortOrder,
    sortSystemFoldersToTop: Boolean,
    alwaysSortFoldersByName: Boolean,
    emptyFolderVisibility: EmptyFolderVisibility,
    isBrowseMode: Boolean,
    isLibraryTab: Boolean,
    libraryMissing: Boolean,
    filterState: InventoryFilterState,
    asyncVisible: InventoryVisibleEntries?,
    loading: Boolean,
    error: String?,
): InventoryResolvedViewState {
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val currentFolderItems = if (libraryMissing) null else inv.items[current]
    val folderSortItemsKey =
        if (emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW || (!alwaysSortFoldersByName && sortOrder == InventorySortOrder.NEWEST_FIRST)) inv.items else null
    val folderLoadedKey = if (emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW) inv.loaded else null
    val folderPinnedKey = if (emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW) inv.sessionPinnedFolderIds else null
    val browseFolders = remember(
        inv.folders,
        folderSortItemsKey,
        folderLoadedKey,
        folderPinnedKey,
        current,
        sortOrder,
        sortSystemFoldersToTop,
        alwaysSortFoldersByName,
        emptyFolderVisibility,
        isBrowseMode,
        libraryMissing,
        activeLocaleTags,
        defaultLocale,
    ) {
        if (isBrowseMode && !libraryMissing) {
            InventoryActionLogic.directChildren(
                state = inv,
                folderId = current,
                locale = defaultLocale,
                sortOrder = sortOrder,
                systemFoldersToTop = sortSystemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
                emptyFolderVisibility = emptyFolderVisibility,
            )
        } else {
            emptyList()
        }
    }
    val browseItems = remember(currentFolderItems, sortOrder, isBrowseMode, libraryMissing, activeLocaleTags, defaultLocale) {
        if (isBrowseMode && !libraryMissing) {
            InventoryActionLogic.sortItemsByOrder(currentFolderItems.orEmpty(), sortOrder, locale = defaultLocale)
        } else {
            emptyList()
        }
    }
    val libraryUnloadedFolderCount = remember(inv, isLibraryTab) {
        if (isLibraryTab) InventoryActionLogic.unloadedLibraryFolderCount(inv) else 0
    }
    val visible = if (isBrowseMode) {
        InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = browseFolders,
            items = browseItems,
            isRecentView = false,
            unloadedFolderCount = if (isLibraryTab) {
                libraryUnloadedFolderCount
            } else if (crawlProgress.totalFolders > 0) {
                (crawlProgress.totalFolders - crawlProgress.loadedFolders).coerceAtLeast(0)
            } else {
                inv.unloadedFolderCount
            },
        )
    } else {
        asyncVisible ?: InventoryVisibleEntries(
            isGlobalSearch = filterState.tab != InventoryTab.INBOX,
            folders = emptyList(),
            items = emptyList(),
            isRecentView = filterState.tab == InventoryTab.RECENT,
            unloadedFolderCount = if (isLibraryTab) {
                libraryUnloadedFolderCount
            } else if (crawlProgress.totalFolders > 0) {
                (crawlProgress.totalFolders - crawlProgress.loadedFolders).coerceAtLeast(0)
            } else {
                inv.unloadedFolderCount
            },
        )
    }
    val tabContext = remember(inv, filterState.tab, current, visible) {
        InventoryActionLogic.resolveTabFolderContext(
            state = inv,
            tab = filterState.tab,
            allTabFolderId = current,
            visible = visible,
        )
    }
    val folders = visible.folders
    val items = visible.items
    val totalCount = folders.size + items.size
    val indexedCount = remember(inv, crawlProgress) {
        if (crawlProgress.isCrawling && crawlProgress.indexedItems > 0) {
            crawlProgress.indexedItems
        } else {
            maxOf(crawlProgress.indexedItems, inv.totalLoadedItemCount())
        }
    }
    val isLoaded = (
        (filterState.tab != InventoryTab.ALL && filterState.tab != InventoryTab.LIBRARY) ||
            visible.isGlobalSearch ||
            visible.isRecentView ||
            (!libraryMissing && current in inv.loaded)
        ) && !loading && error == null
    return InventoryResolvedViewState(
        visible = visible,
        tabContext = tabContext,
        folders = folders,
        items = items,
        totalCount = totalCount,
        indexedCount = indexedCount,
        isLoaded = isLoaded,
    )
}

@Composable
internal fun rememberInventoryHasStatusBanners(
    visible: InventoryVisibleEntries,
    uiState: InventoryUiState,
    unpackProgressState: UnpackProgressState,
    tabContext: InventoryTabFolderContext,
    inv: InventoryState,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    tab: InventoryTab,
    filterQuery: String,
    inventoryClipboard: List<InventoryClipboardItem>,
    activeGridCacheKey: String,
    selfId: UUID?,
): Boolean = remember(
    visible.unloadedFolderCount,
    visible.isRecentView,
    visible.isGlobalSearch,
    uiState.selectedAssetTypes,
    unpackProgressState,
    tabContext,
    inv,
    folders,
    items,
    tab,
    filterQuery,
    inventoryClipboard,
    activeGridCacheKey,
    selfId,
    uiState.outfitNotice,
    uiState.error,
    uiState.loading,
    uiState.bulkFailureDetails,
) {
    val hasUnloadedBanner = visible.unloadedFolderCount > 0 &&
        (visible.isRecentView || visible.isGlobalSearch || uiState.selectedAssetTypes.isNotEmpty())
    val hasUnpackBanner = unpackProgressState !is UnpackProgressState.Idle
    val hasTrashBanner = tabContext.canEmptyTrash
    val hasOutfitBar = tabContext.canWearFolderOutfit &&
        tabContext.actionFolderId != null &&
        items.any { InventoryActionLogic.isWearableOrAttachable(inv, it) }
    val isWornBrowseView = tab == InventoryTab.WORN && filterQuery.isBlank()
    val clipboardTargetFolderId = tabContext.actionFolderId?.takeIf {
        isWornBrowseView || (!visible.isGlobalSearch && !visible.isRecentView)
    }
    val hasClipboardBar = InventoryClipboardPolicy.project(
        state = inv,
        clipboard = inventoryClipboard,
        targetFolderId = clipboardTargetFolderId,
        activeGridCacheKey = activeGridCacheKey,
        activeAgentId = selfId,
    ).isVisible
    val hasInlineErrorBanner = uiState.error != null &&
        (folders.isNotEmpty() || items.isNotEmpty() || uiState.loading)
    hasUnloadedBanner ||
        hasUnpackBanner ||
        hasTrashBanner ||
        hasOutfitBar ||
        hasClipboardBar ||
        uiState.outfitNotice != null ||
        hasInlineErrorBanner ||
        uiState.bulkFailureDetails.isNotEmpty()
}

internal fun launchInventoryFolderFetch(
    scope: CoroutineScope,
    ctx: Context,
    uiState: InventoryUiState,
    defaultLoadError: String,
    failedFolderId: UUID?,
    fetchBlock: suspend () -> Unit,
) {
    val _ = scope.launch {
        uiState.loading = true
        uiState.error = null
        uiState.canRetryInventoryLoad = false
        uiState.lastFailedRefreshFolderId = null
        try {
            fetchBlock()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            uiState.error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
            uiState.canRetryInventoryLoad = true
            uiState.lastFailedRefreshFolderId = failedFolderId
        } finally {
            uiState.loading = false
        }
    }
}

@Composable
internal fun InventorySplitSelectionOpenEffect(
    splitSelection: NonWorldSplitSelectionState?,
    host: ViewerHost,
    ctx: Context,
    inv: InventoryState,
    uiState: InventoryUiState,
    clearSearchAndFilters: () -> Unit,
    navigateToLocation: (InventoryNavigationLocation) -> Unit,
) {
    val pendingSplitOpenRequest = splitSelection?.pendingInventoryOpenRequest
    LaunchedEffect(splitSelection, pendingSplitOpenRequest, inv) {
        val activeSplit = splitSelection ?: return@LaunchedEffect
        val request = pendingSplitOpenRequest ?: return@LaunchedEffect
        if (!activeSplit.isSplitDetailPaneActive) return@LaunchedEffect
        val targetItem = inv.findItem(request.itemId)
        activeSplit.consumeInventoryOpenRequest(request)
        if (targetItem != null) {
            handleInventoryPrimaryItemTap(host, ctx, inv, uiState, targetItem, clearSearchAndFilters, navigateToLocation)
        }
    }
}

internal fun dispatchInventoryPrimaryItemTap(
    splitSelection: NonWorldSplitSelectionState?,
    host: ViewerHost,
    ctx: Context,
    inv: InventoryState,
    uiState: InventoryUiState,
    item: InventoryItem,
    clearSearchAndFilters: () -> Unit,
    navigateToLocation: (InventoryNavigationLocation, Boolean) -> Unit,
) {
    if (splitSelection?.isSplitDetailPaneActive == true) {
        val decision = InventoryActionLogic.primaryTapDecision(inv, item)
        if (decision == InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER) {
            val targetFolderId = inv.resolveLinkedFolderId(item)
            if (targetFolderId != null) {
                clearSearchAndFilters()
                val targetLocation = InventoryNavigationLocation(
                    tab = if (inv.isLibraryFolder(targetFolderId)) InventoryTab.LIBRARY else InventoryTab.ALL,
                    path = inv.navigationPathTo(targetFolderId),
                )
                navigateToLocation(targetLocation, true)
                return
            }
        }
        if (splitSelection.selectedInventoryItemId == item.id) {
            handleInventoryPrimaryItemTap(host, ctx, inv, uiState, item, clearSearchAndFilters) { target ->
                navigateToLocation(target, true)
            }
            return
        }
        splitSelection.selectInventoryItem(item)
        return
    }
    handleInventoryPrimaryItemTap(host, ctx, inv, uiState, item, clearSearchAndFilters) { target ->
        navigateToLocation(target, true)
    }
}
