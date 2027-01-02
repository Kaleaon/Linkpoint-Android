package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.inventoryOrganizationController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

val LocalInventoryCompositionObserver = staticCompositionLocalOf<((String) -> Unit)?> { null }

private val UuidListSaver = listSaver<List<UUID>, String>(
    save = { list -> list.map(UUID::toString) },
    restore = { saved -> saved.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() } },
)

@Composable
private fun rememberInventoryUiState(host: ViewerHost): InventoryUiState {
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

@Composable
fun InventoryScreen(
    host: ViewerHost,
    enableCrossPaneDrag: Boolean = LocalCockpitDragEnabled.current,
    instanceId: String = InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID,
    showInlineTabs: Boolean = false,
) {
    val isPrimaryInstance = instanceId == InventoryMultiPaneCoordinator.PRIMARY_INSTANCE_ID
    LocalInventoryCompositionObserver.current?.let { observer ->
        SideEffect { observer(instanceId) }
    }
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val controllerSmartCollections by host.inventoryOrganizationController.smartCollections.collectAsStateWithLifecycle()
    val controllerItemTags by host.inventoryOrganizationController.itemTags.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val reduceMotion by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val pendingReveal by host.pendingInventoryReveal.collectAsStateWithLifecycle()
    val inventoryClipboard by host.inventoryClipboard.collectAsStateWithLifecycle()
    val undoState by host.inventoryUndoCoordinator.state.collectAsStateWithLifecycle()
    val paneTargetsSnapshot by host.inventoryPaneCoordinator.paneTargets.collectAsStateWithLifecycle()
    val mountedInstances by host.inventoryPaneCoordinator.mountedInstances.collectAsStateWithLifecycle()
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
    with(uiState) {
        // RLVa @showinv=n locks the whole inventory screen; emergency release stays reachable.
        val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canOpenInventory()
        }
        val pendingLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
        LaunchedEffect(pendingLinkManager, isPrimaryInstance) {
            if (isPrimaryInstance && pendingLinkManager != null) {
                val consumed = host.consumePendingOpenLinkManager()
                if (consumed != null) {
                    linkManagerRequest = consumed
                }
            }
        }
        val filterState = remember(baseFilterState, activeTab, emptyFolderVisibility) { baseFilterState.copy(tab = activeTab, emptyFolderVisibility = emptyFolderVisibility) }
        val effectiveActiveSmartCollectionId = remember(
            activeSmartCollectionId,
            smartCollections,
            filterState,
            selectedAssetTypes,
            sortOrder,
            filterQuery,
            recentWindow,
            activeSmartCollectionBaselineRecentWindow,
        ) {
            resolveEffectiveActiveSmartCollectionId(
                candidatePresetId = activeSmartCollectionId,
                presets = smartCollections,
                filterState = filterState,
                selectedAssetTypes = selectedAssetTypes,
                sortOrder = sortOrder,
                filterQuery = filterQuery,
                recentWindow = recentWindow,
                baselineRecentWindow = activeSmartCollectionBaselineRecentWindow,
            )
        }
        val root = inv.rootId
        val libraryRoot = inv.libraryRootId
        val hasActiveSearch = filterQuery.isNotBlank() || selectedAssetTypes.isNotEmpty() || filterState.hasActiveItemFilter || filterState.includeTrash
        fun clearActiveSelection() {
            if (selectionState.hasSelection) {
                selectionState = selectionState.clearSelection()
            }
        }
        fun clearSearchAndFilters() {
            clearActiveSelection()
            filterQuery = ""
            selectedAssetTypes = emptySet()
            baseFilterState = InventoryFilterState(tab = baseFilterState.tab)
            emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW
            clearActiveSmartCollection()
        }
        fun toggleSmartCollection(preset: InventorySmartCollection) {
            clearActiveSelection()
            if (effectiveActiveSmartCollectionId == preset.id) {
                clearSearchAndFilters()
                return
            }
            val decoded = preset.filterSpec.toInventorySelection()
            filterQuery = ""
            baseFilterState = decoded.filterState
            selectedAssetTypes = decoded.selectedAssetTypes
            emptyFolderVisibility = decoded.filterState.emptyFolderVisibility
            activeSmartCollectionId = preset.id
            activeSmartCollectionBaselineRecentWindow = if (decoded.filterState.tab == InventoryTab.RECENT) {
                recentWindow
            } else {
                null
            }
            if (decoded.filterState.tab != activeTab) {
                pendingSmartCollectionTabSwitchTarget = decoded.filterState.tab
                val targetSubView = InventoryNavigationLocation(
                    tab = decoded.filterState.tab,
                    path = emptyList(),
                ).subViewKey()
                selectSubView(targetSubView, recordHistory = true)
            } else {
                pendingSmartCollectionTabSwitchTarget = null
            }
            decoded.sortOrder?.let { sortOrder = it }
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
        fun navigateToLocation(
            target: InventoryNavigationLocation,
            recordHistory: Boolean = true,
        ) {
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
            if (mutationBusy || inventoryLocked) return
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
                pipBoySearchExpanded = false
            } else if (result.skippedStaleCount > 0) {
                uiScope.launch {
                    snack.currentSnackbarData?.dismiss()
                    val _ = snack.showSnackbar(
                        message = navTargetMissingMsg,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
        fun stepNavigationForward() {
            if (mutationBusy || inventoryLocked) return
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
                pipBoySearchExpanded = false
            } else if (result.skippedStaleCount > 0) {
                uiScope.launch {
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
            if (activeTab == InventoryTab.LIBRARY && selectionState.isMultiSelectMode) {
                selectionState = selectionState.exitMultiSelect()
            }
            val pendingTarget = pendingSmartCollectionTabSwitchTarget
            pendingSmartCollectionTabSwitchTarget = null
            sortOrder = resolveTabSwitchSortOrder(
                activeTab = activeTab,
                currentSortOrder = sortOrder,
                pendingPresetTabTarget = pendingTarget,
            )
        }

        fun applyFindOriginalResolution(resolution: FindOriginalResolution) {
            when (resolution) {
                is FindOriginalResolution.Resolved -> {
                    if (selectionState.isMultiSelectMode) {
                        selectionState = selectionState.exitMultiSelect()
                    }
                    clearSearchAndFilters()
                    val targetLocation = InventoryNavigationLocation(
                        tab = if (resolution.isLibrary) InventoryTab.LIBRARY else InventoryTab.ALL,
                        path = resolution.navigationPath,
                    )
                    navigateToLocation(target = targetLocation, recordHistory = true)
                    sortOrder = InventorySortOrder.NAME_ASC
                    pendingScrollTarget = resolution
                }

                is FindOriginalResolution.NotYetLoaded -> {
                    host.session.startInventoryCrawl()
                    uiScope.launch {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = findOriginalNotLoadedMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }

                is FindOriginalResolution.Broken -> {
                    uiScope.launch {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = findOriginalBrokenMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        }

        LaunchedEffect(highlightedEntryId) {
            if (highlightedEntryId != null) {
                delay(2200L)
                highlightedEntryId = null
            }
        }
        val inventoryBackEnabled = isPrimaryInstance && !showAssetUpload && (
            mutationBusy ||
                selectionState.isMultiSelectMode ||
                hasActiveSearch ||
                navHistory.canGoBack ||
                filterState.tab != InventoryTab.ALL ||
                path.isNotEmpty() ||
                libraryPath.isNotEmpty()
            )
        val handleInventoryBack: () -> Unit = {
            if (!mutationBusy) {
                when {
                    selectionState.isMultiSelectMode -> selectionState = selectionState.exitMultiSelect()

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
                        sortOrder = InventorySortOrder.NAME_ASC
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
        if (inventoryLocked) {
            RlvaLockedScreenPlaceholder(
                title = stringResource(FeatureInventoryR.string.more_inventory_label),
                message = stringResource(FeatureInventoryR.string.world_rlva_inventory_locked_message),
                onEmergencyClear = { host.session.clearRlvaRestrictions() },
                onDisableRlva = { host.setRlvaEnabled(false) },
                modifier = Modifier.testTag("inventory_rlva_locked"),
            )
            return
        }
        if (root == null) {
            ResponsiveScreenContainer(
                modifier = Modifier.fillMaxSize(),
                maxWidth = 840.dp,
                contentModifier = Modifier.testTag("inventory_screen_content"),
            ) {
                LinkpointStateBlock(
                    message = stringResource(FeatureInventoryR.string.commerce_inv_grid_sent_no_inventory),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return
        }
        LaunchedEffect(pendingReveal, root, isPrimaryInstance) {
            if (!isPrimaryInstance) return@LaunchedEffect
            val req = pendingReveal ?: return@LaunchedEffect
            host.consumeInventoryReveal(req.requestId)
            if (showAssetUpload) {
                showAssetUpload = false
                launchBulkPickerOnOpen = false
                uploadTargetFolderId = null
            }
            val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
            applyFindOriginalResolution(
                InventoryActionLogic.resolveRevealTargetById(
                    state = inv,
                    itemId = req.itemId,
                    isCrawlComplete = isCrawlComplete,
                    isFolder = req.isFolder,
                    followLinks = req.followLinks,
                ),
            )
        }
        if (showAssetUpload) {
            val allTabFolderId = path.lastOrNull() ?: root
            val uploadFolderId = uploadTargetFolderId?.takeIf { inv.folders.isEmpty() || it in inv.folders }
                ?: InventoryActionLogic.resolveTabFolderContext(
                    state = inv,
                    tab = filterState.tab,
                    allTabFolderId = allTabFolderId,
                    visible = InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList()),
                ).actionFolderId
                ?: allTabFolderId
            FeatureInventoryHostBridge.modals.AssetUploadScreen(
                host = host,
                initialFolderId = uploadFolderId,
                launchBulkPickerOnOpen = launchBulkPickerOnOpen,
                onClose = {
                    showAssetUpload = false
                    launchBulkPickerOnOpen = false
                    uploadTargetFolderId = null
                },
            )
            return
        }

        val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
            !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
        }
        val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) {
            !rlvaEnabled || host.session.rlva.canRez()
        }
        val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
        val isSecondLifeGrid = gridCapabilityProfile.platform != app.linkpoint.core.net.GridPlatform.OPENSIM &&
            gridCapabilityProfile.platform != app.linkpoint.core.net.GridPlatform.LOCAL
        val selectedTargets = remember(inv, selectionState.selectedIds) {
            InventoryActionLogic.resolveSelectedTargets(inv, selectionState.selectedIds)
        }
        val bulkCaps = remember(
            inv,
            selectedTargets,
            wornWearables,
            wornAttachmentIds,
            rlvaAllowsShare,
            rlvaAllowsRez,
            isSecondLifeGrid,
            host.session.allowNoCopyRezRestoreToWorld,
        ) {
            InventoryActionLogic.bulkCapabilitiesFor(
                state = inv,
                targets = selectedTargets,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                rlvaAllowsShare = rlvaAllowsShare,
                rlvaAllowsRez = rlvaAllowsRez,
                isSecondLifeGrid = isSecondLifeGrid,
                allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
            )
        }

        val activePath = if (isLibraryTab) libraryPath else path
        val libraryMissing = isLibraryTab && libraryRoot == null
        val current: UUID = if (isLibraryTab) {
            libraryRoot?.let { libraryPath.lastOrNull() ?: it } ?: root
        } else {
            path.lastOrNull() ?: root
        }
        val currentFolder = if (libraryMissing) null else inv.folders[current]
        val trashId = inv.trashFolderId()
        val lostAndFoundId = inv.lostAndFoundFolderId()
        val defaultLoadError = stringResource(FeatureInventoryR.string.inventory_load_failed)
        val paneWritableFolderId: UUID? = when {
            hasActiveSearch || libraryMissing -> null
            activeTab == InventoryTab.ALL -> current
            activeTab == InventoryTab.INBOX -> inv.receivedItemsFolderId()
            else -> null
        }
        LaunchedEffect(
            instanceId,
            paneDisplayLabel,
            activeSubView,
            path,
            libraryPath,
            filterQuery,
            selectionState.selectedIds,
            paneWritableFolderId,
        ) {
            host.inventoryPaneCoordinator.updatePane(instanceId) { existing ->
                existing.copy(
                    displayLabel = paneDisplayLabel,
                    activeSubView = activeSubView,
                    path = path,
                    libraryPath = libraryPath,
                    filterQuery = filterQuery,
                    selectedIds = selectionState.selectedIds,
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
            ctx = ctx,
            uiState = uiState,
            uiScope = uiScope,
            snack = snack,
            inv = inv,
            selectedTargets = selectedTargets,
            isConnected = isConnected,
            inventoryLocked = inventoryLocked,
        )

        val selfId = host.session.selfId
        val selfName = host.session.selfName
        val activeAccountKey = remember(
            host,
            connectionState,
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
        if (smartCollections != controllerSmartCollections) {
            smartCollections = controllerSmartCollections
        }
        if (itemTags != controllerItemTags) {
            itemTags = controllerItemTags
        }
        LaunchedEffect(controllerSmartCollections, activeSmartCollectionId) {
            if (activeSmartCollectionId != null && controllerSmartCollections.none { it.id == activeSmartCollectionId }) {
                clearActiveSmartCollection()
            }
        }
        val persistedLastLogoffEpochSec = remember(activeAccountKey, host.session.loginTimestampSec, isConnected) {
            host.prefs.getLastLogoffEpochSec(activeAccountKey)
        }
        val nowEpochSec = remember(inv, filterState.tab, filterState.dateFilter, recentWindow, forceRefreshNonce) {
            System.currentTimeMillis() / 1000L
        }
        val minCreationDateSec = remember(filterState.tab, recentWindow, nowEpochSec, host.session.loginTimestampSec) {
            if (filterState.tab == InventoryTab.RECENT) {
                recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec)
            } else {
                0
            }
        }
        val isBrowseMode = InventoryActionLogic.isBrowseMode(
            query = filterQuery,
            filter = filterState,
            selectedAssetTypes = selectedAssetTypes,
        )
        val resolvedView = rememberInventoryResolvedViewState(
            inv = inv,
            crawlProgress = crawlProgress,
            current = current,
            sortOrder = sortOrder,
            sortSystemFoldersToTop = sortSystemFoldersToTop,
            alwaysSortFoldersByName = alwaysSortFoldersByName,
            emptyFolderVisibility = emptyFolderVisibility,
            isBrowseMode = isBrowseMode,
            isLibraryTab = isLibraryTab,
            libraryMissing = libraryMissing,
            filterState = filterState,
            asyncVisible = asyncVisible,
            loading = loading,
            error = error,
        )
        val visible = resolvedView.visible
        val tabContext = resolvedView.tabContext
        val folders = resolvedView.folders
        val items = resolvedView.items
        val totalCount = resolvedView.totalCount
        val indexedCount = resolvedView.indexedCount
        val isLoaded = resolvedView.isLoaded

        fun triggerManualRefresh(folderId: UUID) {
            if (folderId == current) {
                forceRefreshNonce++
                return
            }
            launchInventoryFolderFetch(
                scope = uiScope,
                ctx = ctx,
                uiState = uiState,
                defaultLoadError = defaultLoadError,
                failedFolderId = folderId,
            ) {
                host.session.fetchInventoryFolder(folderId, force = true)
            }
        }

        fun retryInventoryLoad() {
            val failedFolderId = lastFailedRefreshFolderId
            if (failedFolderId != null && failedFolderId != current) {
                triggerManualRefresh(failedFolderId)
            } else {
                inventoryLoadAttempt++
            }
        }

        fun triggerUnloadedFoldersRefresh(folderIds: List<UUID>) {
            if (folderIds.isEmpty()) return
            val hasPersonalFetchCap = !host.session.capabilities.value["FetchInventoryDescendents2"].isNullOrBlank()
            if (filterState.tab != InventoryTab.LIBRARY && hasPersonalFetchCap) {
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                host.session.startInventoryCrawl(essentialOnly = false)
                return
            }
            launchInventoryFolderFetch(
                scope = uiScope,
                ctx = ctx,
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
            ctx = ctx,
            inv = inv,
            uiState = uiState,
            clearSearchAndFilters = ::clearSearchAndFilters,
            navigateToLocation = { target -> navigateToLocation(target) },
        )
        fun handlePrimaryItemTap(item: InventoryItem) {
            dispatchInventoryPrimaryItemTap(
                splitSelection = splitSelection,
                host = host,
                ctx = ctx,
                inv = inv,
                uiState = uiState,
                item = item,
                clearSearchAndFilters = ::clearSearchAndFilters,
                navigateToLocation = { target, recordHistory ->
                    navigateToLocation(target = target, recordHistory = recordHistory)
                },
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
        val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
        val quickRecentsCutoffSec = uiState.recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec)
        val shouldShowQuickRecents = filterState.tab == InventoryTab.ALL && !visible.isGlobalSearch
        val quickRecentItems = rememberQuickRecentItems(
            inv = inv,
            cutoffSec = quickRecentsCutoffSec,
            shouldShow = shouldShowQuickRecents,
            isCrawling = crawlProgress.isCrawling,
        )
        val hasStatusBanners = rememberInventoryHasStatusBanners(
            visible = visible,
            uiState = uiState,
            unpackProgressState = unpackProgressState,
            tabContext = tabContext,
            inv = inv,
            folders = folders,
            items = items,
            tab = filterState.tab,
            filterQuery = filterQuery,
            inventoryClipboard = inventoryClipboard,
            activeGridCacheKey = activeGridCacheKey,
            selfId = host.session.selfId,
        )
        val leadingHeaderItemCount = when {
            filterState.tab == InventoryTab.MARKETPLACE -> 0

            isPipBoyTerminal -> pipBoyInventoryLeadingHeaderItemCount(
                hasQuickRecents = quickRecentItems.isNotEmpty(),
                hasTopThumbTabs = pipBoyFoldedTopThumbTabs,
                hasFoldedCommandBar = pipBoyFoldedCommandBar,
                hasSmartCollections = uiState.smartCollections.isNotEmpty() && !isLibraryTab,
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
            displayLabel = paneDisplayLabel,
            uiState = uiState,
            inv = inv,
            root = root,
            libraryRoot = libraryRoot,
            isLibraryTab = isLibraryTab,
            libraryMissing = libraryMissing,
            path = path,
            libraryPath = libraryPath,
            onPathChange = { next ->
                if (isPrimaryInstance) {
                    host.inventoryNavigation.setAllPathWithoutHistory(next)
                } else {
                    secondaryPath = next
                }
            },
            onLibraryPathChange = { next ->
                if (isPrimaryInstance) {
                    host.inventoryNavigation.setLibraryPathWithoutHistory(next)
                } else {
                    secondaryLibraryPath = next
                }
            },
            filterQuery = filterQuery,
            activePath = activePath,
            current = current,
            filterState = filterState,
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
            crawlProgress = crawlProgress,
            minCreationDateSec = minCreationDateSec,
            nowEpochSec = nowEpochSec,
            lastLogoffEpochSec = persistedLastLogoffEpochSec,
            loginEpochSec = host.session.loginTimestampSec,
            clearActiveSelection = ::clearActiveSelection,
            folders = folders,
            items = items,
            isBrowseMode = isBrowseMode,
            isLoaded = isLoaded,
            reduceMotion = reduceMotion,
            listState = listState,
            gridState = gridState,
            leadingHeaderItemCount = leadingHeaderItemCount,
            defaultLoadError = defaultLoadError,
        )
        InventoryNestedHeaderEffect(
            isPrimaryInstance = isPrimaryInstance,
            activePathSize = activePath.size,
            hasActiveSearch = hasActiveSearch,
            filterQuery = filterQuery,
            currentFolderName = currentFolder?.name,
            handleInventoryBack = handleInventoryBack,
        )
        PredictiveBackContentHost(
            enabled = inventoryBackEnabled,
            previewEnabled = !mutationBusy,
            onBack = handleInventoryBack,
            backSound = if (mutationBusy) null else UiInteractionSound.BUTTON_TAP,
            modifier = Modifier.fillMaxSize(),
        ) {
            InventoryScreenBodyHost(
                isPipBoyTerminal = isPipBoyTerminal,
                host = host,
                ctx = ctx,
                uiState = uiState,
                enableCrossPaneDrag = enableCrossPaneDrag,
                inv = inv,
                crawlProgress = crawlProgress,
                activeOutfitOperationFolderId = activeOutfitOperationFolderId,
                isOutfitSwapBusy = isOutfitMutationBusy,
                isOutfitMutationBusy = isOutfitMutationBusy,
                isConnected = isConnected,
                uiScope = uiScope,
                snack = snack,
                hostSnack = hostSnack,
                fallbackSnack = fallbackSnack,
                listState = listState,
                gridState = gridState,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                path = path,
                libraryPath = libraryPath,
                onPathChange = { navigateToPath(it) },
                onLibraryPathChange = { navigateToLibraryPath(it) },
                onSelectSubViewWithHistory = { key, recordHistory -> selectSubView(key, recordHistory) },
                onSelectSubView = { selectSubView(it) },
                onNavigateToLocation = { navigateToLocation(it) },
                canGoBack = navHistory.canGoBack,
                canGoForward = navHistory.canGoForward,
                onNavigateBack = { stepNavigationBack() },
                onNavigateForward = { stepNavigationForward() },
                canUndo = undoState.canUndo,
                canRedo = undoState.canRedo,
                onUndo = actionRunners::performUndo,
                onRedo = actionRunners::performRedo,
                filterQuery = filterQuery,
                onFilterQueryChange = { filterQuery = it },
                nowEpochSec = nowEpochSec,
                isLibraryTab = isLibraryTab,
                filterState = filterState,
                hasActiveSearch = hasActiveSearch,
                libraryRoot = libraryRoot,
                activePath = activePath,
                libraryMissing = libraryMissing,
                current = current,
                currentFolder = currentFolder,
                resolvedView = resolvedView,
                inventoryClipboard = inventoryClipboard,
                selectedTargets = selectedTargets,
                bulkCaps = bulkCaps,
                hasStatusBanners = hasStatusBanners,
                quickRecentItems = quickRecentItems,
                activeSubView = activeSubView,
                showInlineTabs = showInlineTabs,
                clearActiveSelection = ::clearActiveSelection,
                clearSearchAndFilters = ::clearSearchAndFilters,
                onPasteClipboard = actionRunners::pasteClipboardIntoFolder,
                onPasteClipboardAsLink = actionRunners::pasteClipboardLinkIntoFolder,
                onClearClipboard = { host.inventoryClipboard.value = emptyList() },
                triggerManualRefresh = ::triggerManualRefresh,
                onRetryInventoryLoad = ::retryInventoryLoad,
                triggerUnloadedFoldersRefresh = ::triggerUnloadedFoldersRefresh,
                runBulkOperation = { verb, pastTense, block ->
                    actionRunners.runBulkOperation(verb = verb, pastTense = pastTense, block = block)
                },
                handlePrimaryItemTap = ::handlePrimaryItemTap,
                showOutfitNotice = ::showOutfitNotice,
                showOutfitError = ::showOutfitError,
                onScrollableHeaderChange = { scrollStickyToolbarInsideList = it },
                onPipBoyLeadingHeaderStateChange = { foldedCommandBar, foldedTopThumbTabs ->
                    pipBoyFoldedCommandBar = foldedCommandBar
                    pipBoyFoldedTopThumbTabs = foldedTopThumbTabs
                },
                effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
                onToggleSmartCollection = { currentToggleSmartCollection(it) },
                onManageSmartCollection = { preset -> managingSmartCollection = preset },
                otherPaneTarget = otherPaneTarget,
                isTargetForOtherPane = isTargetForOtherPane,
                currentFolderDisplayName = currentFolderDisplayName,
                onMoveSelectionToOtherPane = actionRunners::moveSelectionToOtherPane,
                onCopySelectionToOtherPane = actionRunners::copySelectionToOtherPane,
                onLinkSelectionToOtherPane = actionRunners::linkSelectionToOtherPane,
            )
        }

        InventoryScreenModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = isOutfitMutationBusy,
            crawlProgress = crawlProgress,
            uiScope = uiScope,
            snack = snack,
            filterState = filterState,
            hasPersistedLastLogoff = persistedLastLogoffEpochSec != null,
            trashId = trashId,
            lostAndFoundId = lostAndFoundId,
            selectedTargets = selectedTargets,
            bulkCaps = bulkCaps,
            clearActiveSelection = ::clearActiveSelection,
            clearSearchAndFilters = ::clearSearchAndFilters,
            applyFindOriginalResolution = ::applyFindOriginalResolution,
            runMutation = actionRunners::runMutation,
            runReversibleMutation = actionRunners::runReversibleMutation,
            onPasteClipboard = actionRunners::pasteClipboardIntoFolder,
            onPasteClipboardAsLink = actionRunners::pasteClipboardLinkIntoFolder,
            runBulkOperation = actionRunners::runBulkOperation,
            runReversibleBulkOperation = actionRunners::runReversibleBulkOperation,
            folders = folders,
            items = items,
            otherPaneTarget = otherPaneTarget,
            onMoveTargetToOtherPane = actionRunners::moveSingleTargetToOtherPane,
            onCopyItemToOtherPane = actionRunners::copySingleItemToOtherPane,
            onPasteLinkItemToOtherPane = actionRunners::linkSingleItemToOtherPane,
            effectiveActiveSmartCollectionId = effectiveActiveSmartCollectionId,
            onToggleSmartCollection = { currentToggleSmartCollection(it) },
            onManageSmartCollection = { preset -> managingSmartCollection = preset },
        )
    }
}

private fun launchInventoryFolderFetch(
    scope: CoroutineScope,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    defaultLoadError: String,
    failedFolderId: UUID?,
    fetchBlock: suspend () -> Unit,
) {
    scope.launch {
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
private fun InventorySplitSelectionOpenEffect(
    splitSelection: NonWorldSplitSelectionState?,
    host: ViewerHost,
    ctx: android.content.Context,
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

private fun dispatchInventoryPrimaryItemTap(
    splitSelection: NonWorldSplitSelectionState?,
    host: ViewerHost,
    ctx: android.content.Context,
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

private data class InventoryResolvedViewState(
    val visible: InventoryVisibleEntries,
    val tabContext: InventoryTabFolderContext,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
    val totalCount: Int,
    val indexedCount: Int,
    val isLoaded: Boolean,
)

@Composable
private fun rememberInventoryResolvedViewState(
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
private fun rememberInventoryHasStatusBanners(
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

@Composable
private fun InventoryNestedHeaderEffect(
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
