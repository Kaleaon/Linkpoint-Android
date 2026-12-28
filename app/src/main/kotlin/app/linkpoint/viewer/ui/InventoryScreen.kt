package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Map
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
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private val INVENTORY_COMPACT_SCROLLABLE_HEADER_MAX_HEIGHT = 460.dp

internal val LocalInventoryCompositionObserver = staticCompositionLocalOf<((String) -> Unit)?> { null }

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
    val initialRecentsStripCollapsed = remember(host) {
        host.prefs.inventoryRecentsStripCollapsed
    }
    val initialSortSystemFoldersToTop = remember(host) {
        host.prefs.inventorySortSystemFoldersToTop
    }
    val initialAlwaysSortFoldersByName = remember(host) {
        host.prefs.inventoryAlwaysSortFoldersByName
    }
    val initialEmptyFolderVisibility = remember(host) { EmptyFolderVisibility.fromPrefValue(host.prefs.inventoryEmptyFolderVisibility) }
    var lastFailedRefreshFolderId by remember { mutableStateOf<UUID?>(null) }
    val notecardEditorModeSaver = remember(host) {
        notecardEditModeSaver { itemId -> host.session.inventory.value.findItem(itemId) }
    }
    var notecardEditorMode by rememberSaveable(stateSaver = notecardEditorModeSaver) {
        mutableStateOf<NotecardEditMode?>(null)
    }
    var linkManagerRequest by rememberSaveable(stateSaver = LinkManagerLaunchRequestSaver) {
        mutableStateOf<LinkManagerLaunchRequest?>(null)
    }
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
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
    val isOutfitSwapBusy = isOutfitMutationBusy
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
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
    val findOriginalNotLoadedMsg = stringResource(R.string.inventory_find_original_not_loaded)
    val findOriginalBrokenMsg = stringResource(R.string.inventory_find_original_broken)
    val navTargetMissingMsg = stringResource(R.string.inventory_nav_target_missing)
    val undoActionLabel = stringResource(R.string.shell_undo_action)
    val undoTargetMissingMsg = stringResource(R.string.inventory_undo_target_missing)
    val redoTargetMissingMsg = stringResource(R.string.inventory_redo_target_missing)
    val paneDisplayLabel = when {
        isPrimaryInstance -> stringResource(R.string.social_info_inventory_title)

        instanceId == InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID ->
            stringResource(R.string.inventory_secondary_pane_label)

        else -> {
            val num = LpLayoutModel.inventoryInstanceNumber(instanceId) ?: 2
            stringResource(R.string.inventory_window_numbered_title, num)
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
        }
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
            when (activeTab) {
                InventoryTab.RECENT -> sortOrder = InventorySortOrder.NEWEST_FIRST
                InventoryTab.ALL, InventoryTab.LIBRARY -> sortOrder = InventorySortOrder.NAME_ASC
                else -> Unit
            }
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
                title = stringResource(R.string.more_inventory_label),
                message = stringResource(R.string.world_rlva_inventory_locked_message),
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
                respectLookMeasure = false,
                contentModifier = Modifier.testTag("inventory_screen_content"),
            ) {
                LinkpointStateBlock(
                    message = stringResource(R.string.commerce_inv_grid_sent_no_inventory),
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
                ),
            )
        }
        if (showAssetUpload) {
            val allTabFolderId = path.lastOrNull() ?: root
            val uploadFolderId = uploadTargetFolderId
                ?: InventoryActionLogic.resolveTabFolderContext(
                    state = inv,
                    tab = filterState.tab,
                    allTabFolderId = allTabFolderId,
                    visible = InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList()),
                ).actionFolderId
                ?: allTabFolderId
            AssetUploadScreen(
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

        val undoExecutor = remember(host.session) {
            ViewerSessionInventoryUndoExecutor(host.session)
        }

        fun describeUndoCommandAction(command: InventoryUndoCommand): String = when (command) {
            is InventoryUndoCommand.Rename -> ctx.getString(R.string.inventory_undo_action_rename)
            is InventoryUndoCommand.Move -> ctx.getString(R.string.inventory_undo_action_move)
            is InventoryUndoCommand.Trash -> ctx.getString(R.string.inventory_undo_action_trash)
            is InventoryUndoCommand.Batch -> ctx.getString(R.string.inventory_undo_action_triage)
        }

        fun runUndoOrRedo(isRedo: Boolean) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            uiScope.launch {
                mutationBusy = true
                bulkFailureDetails = emptyList()
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                val outcome = try {
                    if (isRedo) {
                        host.inventoryUndoCoordinator.redo(undoExecutor)
                    } else {
                        host.inventoryUndoCoordinator.undo(undoExecutor)
                    }
                } finally {
                    mutationBusy = false
                }
                when (outcome) {
                    is InventoryUndoOutcome.Applied -> {
                        val failureDetails = outcome.failureDetails
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                        if (failureDetails.isNotEmpty()) {
                            bulkFailureDetails = failureDetails
                        }
                        val actionLabel = describeUndoCommandAction(outcome.command)
                        val msg = formatUndoAppliedMessage(ctx, outcome, actionLabel)
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = msg,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    is InventoryUndoOutcome.StaleTarget -> {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = if (isRedo) redoTargetMissingMsg else undoTargetMissingMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    is InventoryUndoOutcome.Failed -> {
                        val feedback = resolveUndoFailureFeedback(ctx, outcome)
                        if (feedback.failureDetails.isNotEmpty()) {
                            bulkFailureDetails = feedback.failureDetails
                        } else {
                            error = feedback.message
                        }
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = feedback.message,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    InventoryUndoOutcome.NothingToApply -> Unit
                }
            }
        }

        fun performUndo() = runUndoOrRedo(isRedo = false)

        fun performRedo() = runUndoOrRedo(isRedo = true)

        fun runBulkOperation(
            verb: String,
            pastTense: String,
            totalCount: Int = selectedTargets.size,
            syncSelection: Boolean = true,
            block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
        ) = launchBulkInventoryOperation(
            ctx = ctx,
            uiScope = uiScope,
            uiState = uiState,
            snack = snack,
            totalCount = totalCount,
            verb = verb,
            pastTense = pastTense,
            syncSelection = syncSelection,
            block = block,
        )

        fun runReversibleBulkOperation(
            verb: String,
            pastTense: String,
            totalCount: Int = selectedTargets.size,
            syncSelection: Boolean = true,
            buildUndoCommand: (BulkInventoryResult) -> InventoryUndoCommand?,
            block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
        ) = launchBulkInventoryOperation(
            ctx = ctx,
            uiScope = uiScope,
            uiState = uiState,
            snack = snack,
            totalCount = totalCount,
            verb = verb,
            pastTense = pastTense,
            syncSelection = syncSelection,
            undoLabel = undoActionLabel,
            buildUndoCommand = buildUndoCommand,
            onRecordUndoCommand = host.inventoryUndoCoordinator::record,
            onUndoAction = ::performUndo,
            block = block,
        )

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
        val defaultLoadError = stringResource(R.string.inventory_load_failed)
        val bulkVerbMoving = stringResource(R.string.inventory_bulk_verb_moving)
        val bulkPastMoved = stringResource(R.string.inventory_bulk_past_moved)
        val bulkVerbCopying = stringResource(R.string.inventory_bulk_verb_copying)
        val bulkPastCopied = stringResource(R.string.inventory_bulk_past_copied)
        val bulkVerbLinking = stringResource(R.string.inventory_bulk_verb_linking)
        val bulkPastLinked = stringResource(R.string.inventory_bulk_past_linked)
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
            stringResource(R.string.social_info_my_inventory)
        }

        fun runMutation(actionLabel: String, block: suspend () -> Unit) = launchInventoryMutation(ctx, uiScope, uiState, actionLabel, block = block)

        fun runReversibleMutation(
            actionLabel: String,
            command: InventoryUndoCommand,
            snackbarMessage: String,
            block: suspend () -> Unit,
        ) = launchInventoryMutation(
            ctx = ctx,
            uiScope = uiScope,
            uiState = uiState,
            actionLabel = actionLabel,
            onSuccess = {
                host.inventoryUndoCoordinator.record(command)
                uiScope.launch {
                    val _ = showUndoSnackbar(
                        hostState = snack,
                        message = snackbarMessage,
                        undoLabel = undoActionLabel,
                        onUndo = ::performUndo,
                    )
                }
            },
            block = block,
        )

        fun moveSelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            val plan = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id)
            val movableFolders = plan.movableFolders
            val movableItems = plan.movableItems
            val folderIds = movableFolders.map { it.id }
            val itemIds = movableItems.map { it.id }
            val totalToMove = plan.totalMovableCount
            if (totalToMove == 0) return
            val folderMeta = movableFolders.associateBy { it.id }
            val itemMeta = movableItems.associateBy { it.id }
            runReversibleBulkOperation(
                bulkVerbMoving,
                bulkPastMoved,
                totalToMove,
                true,
                { result ->
                    val succeededIds = (folderIds + itemIds).filterNot { it in result.failedIds }
                    val movedEntries = succeededIds.mapNotNull { movedId ->
                        val folder = folderMeta[movedId]
                        if (folder != null) {
                            val prevParent = folder.parentId ?: return@mapNotNull null
                            InventoryUndoCommand.MovedEntry(
                                id = folder.id,
                                isFolder = true,
                                name = folder.name,
                                previousParentId = prevParent,
                            )
                        } else {
                            val item = itemMeta[movedId] ?: return@mapNotNull null
                            InventoryUndoCommand.MovedEntry(
                                id = item.id,
                                isFolder = false,
                                name = item.name,
                                previousParentId = item.parentId,
                            )
                        }
                    }
                    val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
                    if (movedEntries.isEmpty()) {
                        null
                    } else {
                        InventoryUndoCommand.Move(
                            entries = movedEntries,
                            destinationFolderId = dest.id,
                            destinationName = destName,
                        )
                    }
                },
            ) { onProgress ->
                host.session.moveInventoryTargetsBulkAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    destinationFolderId = dest.id,
                    onProgress = onProgress,
                )
            }
        }

        fun copySelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            val copyableItems = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id).copyableItems
            if (copyableItems.isEmpty()) return
            var batchOutcome: InventoryActionLogic.CrossPaneBulkBatchOutcome? = null
            launchBulkInventoryOperation(
                ctx = ctx,
                uiScope = uiScope,
                uiState = uiState,
                snack = snack,
                totalCount = copyableItems.size,
                verb = bulkVerbCopying,
                pastTense = bulkPastCopied,
                syncSelection = true,
                routeSingleTotalFailureToErrorBanner = true,
                onResult = { result ->
                    val notice = InventoryActionLogic.formatCrossPaneCopyNotice(
                        succeededNames = batchOutcome?.succeededNames.orEmpty(),
                        failedCount = result.failed,
                        folderName = dest.name,
                        pastTenseLabel = bulkPastCopied,
                    )?.asString(ctx)
                    outfitNotice = notice
                    notice
                },
            ) { onProgress ->
                val batch = host.session.copyInventoryItemsBatchAsync(
                    itemIds = copyableItems.map { it.id },
                    targetFolderId = dest.id,
                )
                onProgress(copyableItems.size, copyableItems.size)
                val adapted = InventoryActionLogic.adaptCopyBatchResult(
                    items = copyableItems,
                    batch = batch,
                ) { item, cause ->
                    val fallback = ctx.getString(R.string.social_inventory_action_failed, "copy")
                    val reason = cause?.toUserFacingError(ctx, fallbackMessage = fallback) ?: fallback
                    "${item.name}: $reason"
                }
                batchOutcome = adapted
                adapted.bulkResult
            }
        }

        fun linkSelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            val linkableItems = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id).linkableItems
            if (linkableItems.isEmpty()) return
            var batchOutcome: InventoryActionLogic.CrossPaneBulkBatchOutcome? = null
            launchBulkInventoryOperation(
                ctx = ctx,
                uiScope = uiScope,
                uiState = uiState,
                snack = snack,
                totalCount = linkableItems.size,
                verb = bulkVerbLinking,
                pastTense = bulkPastLinked,
                syncSelection = true,
                routeSingleTotalFailureToErrorBanner = true,
                onResult = { result ->
                    val notice = InventoryActionLogic.formatCrossPaneLinkNotice(
                        succeededNames = batchOutcome?.succeededNames.orEmpty(),
                        failedCount = result.failed,
                        folderName = dest.name,
                    )?.asString(ctx)
                    outfitNotice = notice
                    notice
                },
            ) { onProgress ->
                val batch = host.session.createInventoryLinksBatchAsync(
                    requests = InventoryActionLogic.buildLinkBatchRequests(linkableItems),
                    targetFolderId = dest.id,
                )
                onProgress(linkableItems.size, linkableItems.size)
                val adapted = InventoryActionLogic.adaptLinkBatchResult(batch) { request, cause ->
                    val fallback = ctx.getString(R.string.social_inventory_action_failed, "create link")
                    val reason = cause?.toUserFacingError(ctx, fallbackMessage = fallback) ?: fallback
                    "${request.name}: $reason"
                }
                batchOutcome = adapted
                adapted.bulkResult
            }
        }

        fun moveSingleTargetToOtherPane(target: InventoryTarget, destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            if (!InventoryActionLogic.crossPaneEligibilityFor(inv, target, dest.id).canMove) return
            val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
            val previousParentId = when (target) {
                is InventoryTarget.Folder -> target.folder.parentId
                is InventoryTarget.Item -> target.item.parentId
            }
            if (previousParentId == dest.id) return
            val movedEntry = previousParentId?.let { prevParent ->
                InventoryUndoCommand.MovedEntry(
                    id = when (target) {
                        is InventoryTarget.Folder -> target.folder.id
                        is InventoryTarget.Item -> target.item.id
                    },
                    isFolder = target is InventoryTarget.Folder,
                    name = target.name,
                    previousParentId = prevParent,
                )
            }
            val moveBlock: suspend () -> Unit = {
                when (target) {
                    is InventoryTarget.Folder -> host.session.moveInventoryFolderAsync(target.folder.id, dest.id)
                    is InventoryTarget.Item -> host.session.moveInventoryItemAsync(target.item.id, dest.id)
                }
            }
            if (movedEntry != null) {
                val snackMessage = ctx.getString(
                    R.string.inventory_undo_moved,
                    LocaleFormatters.isolateBidi(target.name),
                )
                runReversibleMutation(
                    "move",
                    InventoryUndoCommand.Move(
                        entries = listOf(movedEntry),
                        destinationFolderId = dest.id,
                        destinationName = destName,
                    ),
                    snackMessage,
                    moveBlock,
                )
            } else {
                runMutation("move", moveBlock)
            }
        }

        fun copySingleItemToOtherPane(item: InventoryItem, destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            if (!InventoryActionLogic.crossPaneEligibilityFor(inv, InventoryTarget.Item(item), dest.id).canCopy) return
            val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
            runMutation("copy") {
                host.session.copyInventoryItemAsync(item.id, dest.id)
                outfitNotice = ctx.getString(R.string.social_info_notice_copied_item, item.name, destName)
            }
        }

        fun linkSingleItemToOtherPane(item: InventoryItem, destTarget: InventoryOtherPaneTarget) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            val dest = destTarget.folder
            if (!InventoryActionLogic.crossPaneEligibilityFor(inv, InventoryTarget.Item(item), dest.id).canLink) return
            val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
            runMutation("create link") {
                host.session.createInventoryLinkAsync(item.id, dest.id)
                outfitNotice = ctx.getString(R.string.social_info_notice_created_link, item.name, destName)
            }
        }

        fun pasteClipboardIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardIntoFolder(host, ctx, folder, ::runMutation, { outfitNotice = it }, { error = it }) { bulkFailureDetails = it }

        fun pasteClipboardLinkIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardLinkIntoFolder(host, ctx, folder, ::runMutation, { outfitNotice = it }, { error = it }) { bulkFailureDetails = it }

        val activeAccountKey = remember(host, isConnected) { host.activeAccountKey() }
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
        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val defaultLocale = Locale.getDefault()
        val currentFolderItems = if (libraryMissing) null else inv.items[current]
        val folderSortItemsKey =
            if (emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW || (!alwaysSortFoldersByName && sortOrder == InventorySortOrder.NEWEST_FIRST)) inv.items else null
        val folderLoadedKey = if (emptyFolderVisibility != EmptyFolderVisibility.ALWAYS_SHOW) inv.loaded else null
        val browseFolders = remember(
            inv.folders,
            folderSortItemsKey,
            folderLoadedKey,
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

        fun triggerManualRefresh(folderId: UUID) {
            if (folderId == current) {
                forceRefreshNonce++
                return
            }
            uiScope.launch {
                loading = true
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                try {
                    host.session.fetchInventoryFolder(folderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                    canRetryInventoryLoad = true
                    lastFailedRefreshFolderId = folderId
                } finally {
                    loading = false
                }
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
            uiScope.launch {
                loading = true
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                try {
                    host.session.fetchInventoryFolders(folderIds)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                    canRetryInventoryLoad = true
                    lastFailedRefreshFolderId = folderIds.firstOrNull()
                } finally {
                    loading = false
                }
            }
        }

        val splitSelection = LocalNonWorldSplitSelection.current
        val pendingSplitOpenRequest = splitSelection?.pendingInventoryOpenRequest
        LaunchedEffect(splitSelection, pendingSplitOpenRequest, inv) {
            val activeSplit = splitSelection ?: return@LaunchedEffect
            val request = pendingSplitOpenRequest ?: return@LaunchedEffect
            if (!activeSplit.isSplitDetailPaneActive) return@LaunchedEffect
            val targetItem = inv.findItem(request.itemId)
            activeSplit.consumeInventoryOpenRequest(request)
            if (targetItem != null) {
                handleInventoryPrimaryItemTap(
                    inv = inv,
                    uiState = uiState,
                    item = targetItem,
                    clearSearchAndFilters = ::clearSearchAndFilters,
                    onNavigateToLocation = ::navigateToLocation,
                )
            }
        }
        fun handlePrimaryItemTap(item: InventoryItem) {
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
                        navigateToLocation(target = targetLocation, recordHistory = true)
                        return
                    }
                }
                if (splitSelection.selectedInventoryItemId == item.id) {
                    handleInventoryPrimaryItemTap(
                        inv = inv,
                        uiState = uiState,
                        item = item,
                        clearSearchAndFilters = ::clearSearchAndFilters,
                        onNavigateToLocation = ::navigateToLocation,
                    )
                    return
                }
                splitSelection.selectInventoryItem(item)
                return
            }
            handleInventoryPrimaryItemTap(
                inv = inv,
                uiState = uiState,
                item = item,
                clearSearchAndFilters = ::clearSearchAndFilters,
                onNavigateToLocation = ::navigateToLocation,
            )
        }

        val isPipBoyTerminal = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
        var scrollStickyToolbarInsideList by remember { mutableStateOf(false) }
        if (isPipBoyTerminal) {
            SideEffect {
                scrollStickyToolbarInsideList = false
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
        val hasStatusBanners = remember(
            visible.unloadedFolderCount,
            visible.isRecentView,
            visible.isGlobalSearch,
            uiState.selectedAssetTypes,
            unpackProgressState,
            tabContext,
            inv,
            folders,
            items,
            filterState.tab,
            filterQuery,
            inventoryClipboard,
            activeGridCacheKey,
            host.session.selfId,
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
            val isWornBrowseView = filterState.tab == InventoryTab.WORN && filterQuery.isBlank()
            val clipboardTargetFolderId = tabContext.actionFolderId?.takeIf {
                isWornBrowseView || (!visible.isGlobalSearch && !visible.isRecentView)
            }
            val hasClipboardBar = InventoryClipboardPolicy.project(
                state = inv,
                clipboard = inventoryClipboard,
                targetFolderId = clipboardTargetFolderId,
                activeGridCacheKey = activeGridCacheKey,
                activeAgentId = host.session.selfId,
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
        val leadingHeaderItemCount = when {
            filterState.tab == InventoryTab.MARKETPLACE -> 0

            isPipBoyTerminal -> pipBoyInventoryLeadingHeaderItemCount(
                hasQuickRecents = quickRecentItems.isNotEmpty(),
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
            knownNames = knownNames,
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
        PredictiveBackContentHost(
            enabled = inventoryBackEnabled,
            previewEnabled = !mutationBusy,
            onBack = handleInventoryBack,
            modifier = Modifier.fillMaxSize(),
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
                        onPathChange = { navigateToPath(it) },
                        onLibraryPathChange = { navigateToLibraryPath(it) },
                        onSelectSubView = { key, recordHistory -> selectSubView(key, recordHistory) },
                        onNavigateToLocation = { navigateToLocation(it) },
                        canGoBack = navHistory.canGoBack,
                        canGoForward = navHistory.canGoForward,
                        onNavigateBack = { stepNavigationBack() },
                        onNavigateForward = { stepNavigationForward() },
                        canUndo = undoState.canUndo,
                        canRedo = undoState.canRedo,
                        onUndo = ::performUndo,
                        onRedo = ::performRedo,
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
                        visible = visible,
                        tabContext = tabContext,
                        folders = folders,
                        items = items,
                        totalCount = totalCount,
                        indexedCount = indexedCount,
                        isLoaded = isLoaded,
                        inventoryClipboard = inventoryClipboard,
                        selectedTargets = selectedTargets,
                        bulkCaps = bulkCaps,
                        quickRecentItems = quickRecentItems,
                        activeSubView = activeSubView,
                        clearActiveSelection = ::clearActiveSelection,
                        clearSearchAndFilters = ::clearSearchAndFilters,
                        onPasteClipboard = ::pasteClipboardIntoFolder,
                        onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
                        onClearClipboard = { host.inventoryClipboard.value = emptyList() },
                        triggerManualRefresh = ::triggerManualRefresh,
                        onRetryInventoryLoad = ::retryInventoryLoad,
                        triggerUnloadedFoldersRefresh = ::triggerUnloadedFoldersRefresh,
                        runBulkOperation = { verb, pastTense, block ->
                            runBulkOperation(verb = verb, pastTense = pastTense, block = block)
                        },
                        handlePrimaryItemTap = ::handlePrimaryItemTap,
                        showOutfitNotice = ::showOutfitNotice,
                        showOutfitError = ::showOutfitError,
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
                        onPathChange = { navigateToPath(it) },
                        onLibraryPathChange = { navigateToLibraryPath(it) },
                        onNavigateToLocation = { navigateToLocation(it) },
                        canGoBack = navHistory.canGoBack,
                        canGoForward = navHistory.canGoForward,
                        onNavigateBack = { stepNavigationBack() },
                        onNavigateForward = { stepNavigationForward() },
                        canUndo = undoState.canUndo,
                        canRedo = undoState.canRedo,
                        onUndo = ::performUndo,
                        onRedo = ::performRedo,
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
                        visible = visible,
                        tabContext = tabContext,
                        folders = folders,
                        items = items,
                        totalCount = totalCount,
                        indexedCount = indexedCount,
                        isLoaded = isLoaded,
                        inventoryClipboard = inventoryClipboard,
                        selectedTargets = selectedTargets,
                        bulkCaps = bulkCaps,
                        hasStatusBanners = hasStatusBanners,
                        quickRecentItems = quickRecentItems,
                        clearActiveSelection = ::clearActiveSelection,
                        clearSearchAndFilters = ::clearSearchAndFilters,
                        onPasteClipboard = ::pasteClipboardIntoFolder,
                        onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
                        onClearClipboard = { host.inventoryClipboard.value = emptyList() },
                        triggerManualRefresh = ::triggerManualRefresh,
                        onRetryInventoryLoad = ::retryInventoryLoad,
                        triggerUnloadedFoldersRefresh = ::triggerUnloadedFoldersRefresh,
                        runBulkOperation = { verb, pastTense, block ->
                            runBulkOperation(verb = verb, pastTense = pastTense, block = block)
                        },
                        handlePrimaryItemTap = ::handlePrimaryItemTap,
                        onScrollableHeaderChange = { scrollStickyToolbarInsideList = it },
                        showInlineTabs = showInlineTabs,
                        activeSubView = activeSubView,
                        onSelectSubView = { selectSubView(it) },
                        otherPaneTarget = otherPaneTarget,
                        isTargetForOtherPane = isTargetForOtherPane,
                        currentFolderDisplayName = currentFolderDisplayName,
                        onMoveSelectionToOtherPane = ::moveSelectionToOtherPane,
                        onCopySelectionToOtherPane = ::copySelectionToOtherPane,
                        onLinkSelectionToOtherPane = ::linkSelectionToOtherPane,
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

        InventoryScreenModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = isOutfitSwapBusy,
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
            runMutation = ::runMutation,
            runReversibleMutation = ::runReversibleMutation,
            onPasteClipboard = ::pasteClipboardIntoFolder,
            onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
            runBulkOperation = ::runBulkOperation,
            runReversibleBulkOperation = ::runReversibleBulkOperation,
            folders = folders,
            items = items,
            otherPaneTarget = otherPaneTarget,
            onMoveTargetToOtherPane = ::moveSingleTargetToOtherPane,
            onCopyItemToOtherPane = ::copySingleItemToOtherPane,
            onPasteLinkItemToOtherPane = ::linkSingleItemToOtherPane,
        )
    }
}

@Composable
internal fun rememberQuickRecentItems(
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

internal fun classicInventoryLeadingHeaderItemCount(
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
private fun ClassicInventoryBody(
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
) {
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        maxWidth = 840.dp,
        respectLookMeasure = false,
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner inventory header, list, and marketplace views own scroll insets
        contentModifier = Modifier.testTag("inventory_screen_content"),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val keypadActive = LocalKeypadMode.current.isKeypadActive
            val scrollStickyToolbarInsideList = filterState.tab != InventoryTab.MARKETPLACE &&
                (maxHeight < INVENTORY_COMPACT_SCROLLABLE_HEADER_MAX_HEIGHT || keypadActive)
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
                    val stickyToolbar: @Composable () -> Unit = {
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
                        stickyToolbar()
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
                            if (!hasStatusBanners && quickRecentItems.isEmpty()) {
                                ThemedHorizontalDivider(modifier = Modifier.padding(top = 4.dp))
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
                                ThemedHorizontalDivider(modifier = Modifier.padding(top = 4.dp))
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
                            ThemedHorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    val leadingHeaderItems = if (scrollStickyToolbarInsideList) {
                        listOf(
                            InventoryScrollHeaderItem(key = "classic_header_compact_group") {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    stickyToolbar()
                                    folderBreadcrumbsSection()
                                    utilityRowSection()
                                    if (hasStatusBanners) {
                                        statusBannersSection()
                                    }
                                    if (quickRecentItems.isNotEmpty()) {
                                        quickRecentsSection()
                                    }
                                }
                            },
                        )
                    } else {
                        buildList {
                            add(InventoryScrollHeaderItem(key = "classic_header_folder_breadcrumbs", content = folderBreadcrumbsSection))
                            add(InventoryScrollHeaderItem(key = "classic_header_utility_row", content = utilityRowSection))
                            if (hasStatusBanners) {
                                add(InventoryScrollHeaderItem(key = "classic_header_status_banners", content = statusBannersSection))
                            }
                            if (quickRecentItems.isNotEmpty()) {
                                add(InventoryScrollHeaderItem(key = "classic_header_quick_recents", content = quickRecentsSection))
                            }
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

private fun launchInventoryMutation(
    ctx: android.content.Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    actionLabel: String,
    onSuccess: (() -> Unit)? = null,
    block: suspend () -> Unit,
) {
    with(uiState) {
        uiScope.launch {
            mutationBusy = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            var succeeded = false
            try {
                block()
                succeeded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(R.string.social_inventory_action_failed, actionLabel))
            } finally {
                mutationBusy = false
            }
            if (succeeded) {
                onSuccess?.invoke()
            }
        }
    }
}

private fun handleInventoryPrimaryItemTap(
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
            uiState.notecardReloadNonce = 0
            uiState.readingNotecard = item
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
            uiState.editingScriptIsNewState.value = false
            uiState.editingScript = item
        }

        InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR -> {
            uiState.editingMaterialItem = item
        }

        InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW,
        InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW,
        -> uiState.previewingMedia = item

        InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> uiState.activeSheetTarget = InventoryTarget.Item(item)
    }
}

internal data class InventoryUndoFailureFeedback(
    val message: String,
    val failureDetails: List<String>,
)

internal fun formatUndoAppliedMessage(
    context: android.content.Context,
    outcome: InventoryUndoOutcome.Applied,
    actionLabel: String,
): String = when {
    outcome.failedCount > 0 && outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_failed_and_missing
        } else {
            R.plurals.inventory_undo_applied_partial_failed_and_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
        outcome.skippedMissingCount,
    )

    outcome.failedCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_failed
        } else {
            R.plurals.inventory_undo_applied_partial_failed
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
    )

    outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_missing
        } else {
            R.plurals.inventory_undo_applied_partial_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.skippedMissingCount,
    )

    else -> context.getString(
        if (outcome.isRedo) R.string.inventory_redo_applied else R.string.inventory_undo_applied,
        actionLabel,
    )
}

internal fun resolveUndoFailureFeedback(
    context: android.content.Context,
    outcome: InventoryUndoOutcome.Failed,
): InventoryUndoFailureFeedback {
    val failureDetails = outcome.failureDetails
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    val fallbackLabel = if (outcome.isRedo) "redo" else "undo"
    val message = failureDetails.firstOrNull()
        ?: outcome.cause.toUserFacingError(
            context,
            fallbackMessage = context.getString(R.string.social_inventory_action_failed, fallbackLabel),
        )
    return InventoryUndoFailureFeedback(
        message = message,
        failureDetails = failureDetails,
    )
}

private fun launchBulkInventoryOperation(
    ctx: android.content.Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    snack: SnackbarHostState,
    totalCount: Int,
    verb: String,
    pastTense: String,
    syncSelection: Boolean = true,
    undoLabel: String? = null,
    buildUndoCommand: ((BulkInventoryResult) -> InventoryUndoCommand?)? = null,
    onRecordUndoCommand: ((InventoryUndoCommand) -> Unit)? = null,
    onUndoAction: (() -> Unit)? = null,
    routeSingleTotalFailureToErrorBanner: Boolean = false,
    onResult: ((BulkInventoryResult) -> String?)? = null,
    block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
) {
    with(uiState) {
        uiScope.launch {
            mutationBusy = true
            bulkActionVerb = verb
            bulkProgress = 0 to totalCount
            bulkFailureDetails = emptyList()
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            var completionSummary: String? = null
            var undoRecorded = false
            var failureMessage: String? = null
            try {
                val result = block { done, total ->
                    bulkProgress = done to total
                }
                selectionState = InventoryActionLogic.resolveSelectionAfterBulkOperation(
                    selectionState = selectionState,
                    result = result,
                    syncSelection = syncSelection,
                )
                if (result.hasFailures) {
                    val details = InventoryActionLogic.formatBulkFailureDetails(ctx, result)
                        .filter { it.isNotBlank() }
                        .distinct()
                    if (routeSingleTotalFailureToErrorBanner && result.succeeded == 0 && result.failed == 1 && details.size == 1) {
                        bulkFailureDetails = emptyList()
                        error = details.single()
                    } else if (routeSingleTotalFailureToErrorBanner && result.succeeded == 0 && details.isEmpty()) {
                        bulkFailureDetails = emptyList()
                        error = ctx.getString(R.string.social_inventory_complete_failed, verb)
                    } else {
                        bulkFailureDetails = details
                    }
                }
                val undoCommand = buildUndoCommand?.invoke(result)
                if (undoCommand != null && onRecordUndoCommand != null) {
                    onRecordUndoCommand(undoCommand)
                    undoRecorded = true
                }
                completionSummary = onResult?.invoke(result)
                    ?: InventoryActionLogic.formatBulkActionSummary(
                        actionPastTense = pastTense,
                        succeeded = result.succeeded,
                        failed = result.failed,
                    ).asString(ctx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(R.string.social_inventory_complete_failed, verb))
                error = msg
                failureMessage = msg
            } finally {
                bulkProgress = null
                bulkActionVerb = null
                mutationBusy = false
            }
            val summary = completionSummary
            val failure = failureMessage
            if (summary != null) {
                if (undoRecorded && onUndoAction != null) {
                    val _ = showUndoSnackbar(
                        hostState = snack,
                        message = summary,
                        undoLabel = undoLabel,
                        onUndo = onUndoAction,
                    )
                } else {
                    snack.currentSnackbarData?.dismiss()
                    val _ = snack.showSnackbar(
                        message = summary,
                        duration = SnackbarDuration.Short,
                    )
                }
            } else if (failure != null) {
                snack.currentSnackbarData?.dismiss()
                val _ = snack.showSnackbar(
                    message = failure,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }
}

@Composable
private fun InventoryLoadingEffects(
    host: ViewerHost,
    instanceId: String,
    displayLabel: String,
    uiState: InventoryUiState,
    inv: InventoryState,
    root: UUID,
    libraryRoot: UUID?,
    isLibraryTab: Boolean,
    libraryMissing: Boolean,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    filterQuery: String,
    activePath: List<UUID>,
    current: UUID,
    filterState: InventoryFilterState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    knownNames: Map<UUID, String>,
    crawlProgress: InventoryCrawlProgress,
    minCreationDateSec: Int,
    nowEpochSec: Long,
    lastLogoffEpochSec: Long?,
    loginEpochSec: Long?,
    clearActiveSelection: () -> Unit,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    isBrowseMode: Boolean,
    isLoaded: Boolean,
    reduceMotion: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    leadingHeaderItemCount: Int,
    defaultLoadError: String,
) {
    with(uiState) {
        val ctx = LocalContext.current
        // Keep current navigation path valid with full parent ancestry if a folder was moved or deleted.
        LaunchedEffect(inv.folders, path) {
            val reconciled = InventoryActionLogic.reconcileNavigationPath(inv, path)
            if (reconciled != path) {
                onPathChange(reconciled)
            }
        }

        LaunchedEffect(inv.folders, inv.libraryRootId, libraryPath) {
            val reconciled = InventoryActionLogic.reconcileNavigationPath(inv, libraryPath, rootId = inv.libraryRootId)
            if (reconciled != libraryPath) {
                onLibraryPathChange(reconciled)
            }
        }

        // Clear active selections whenever the visible view context changes so hidden off-screen entries are never mutated.
        LaunchedEffect(filterState, path, libraryPath, filterQuery, selectedAssetTypes, recentWindow) {
            clearActiveSelection()
        }

        // Prune deleted or missing IDs from multi-select state whenever inventory updates.
        LaunchedEffect(inv, selectionState.selectedIds) {
            if (selectionState.selectedIds.isNotEmpty()) {
                val pruned = InventoryActionLogic.pruneSelection(selectionState, inv)
                if (pruned != selectionState) {
                    selectionState = pruned
                }
            }
        }

        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val defaultLocale = Locale.getDefault()
        LaunchedEffect(
            isBrowseMode,
            inv,
            current,
            filterQuery,
            filterState,
            wornWearables,
            wornAttachmentIds,
            selectedAssetTypes,
            minCreationDateSec,
            nowEpochSec,
            lastLogoffEpochSec,
            loginEpochSec,
            sortOrder,
            sortSystemFoldersToTop,
            alwaysSortFoldersByName,
            knownNames,
            activeLocaleTags,
            defaultLocale,
        ) {
            if (isBrowseMode) {
                asyncVisible = null
                lastAsyncQuery = filterQuery
                return@LaunchedEffect
            }
            val queryChanged = filterQuery != lastAsyncQuery
            lastAsyncQuery = filterQuery
            val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
                queryChanged = queryChanged,
                isCrawling = crawlProgress.isCrawling,
                hasPreviousResult = asyncVisible != null,
            )
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            asyncVisible = InventoryActionLogic.resolveVisibleEntriesOffMainThread(
                state = inv,
                currentFolderId = current,
                query = filterQuery,
                filter = filterState,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                selectedAssetTypes = selectedAssetTypes,
                minCreationDateSec = minCreationDateSec,
                sortOrder = sortOrder,
                knownNames = knownNames,
                dispatcher = Dispatchers.Default,
                locale = defaultLocale,
                nowEpochSec = nowEpochSec,
                lastLogoffEpochSec = lastLogoffEpochSec,
                loginEpochSec = loginEpochSec,
                systemFoldersToTop = sortSystemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
            )
        }

        // Fetch a folder's contents the first time it is opened, when invalidated, or whenever the user taps Refresh.
        LaunchedEffect(current, current in inv.loaded, inventoryLoadAttempt, forceRefreshNonce) {
            if (libraryMissing) {
                loading = false
                error = null
                canRetryInventoryLoad = false
                return@LaunchedEffect
            }
            val isForcedRefresh = forceRefreshNonce != lastHandledRefreshNonce
            if (isForcedRefresh) {
                lastHandledRefreshNonce = forceRefreshNonce
            }
            if (!isForcedRefresh && current in inv.loaded) {
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                return@LaunchedEffect
            }
            loading = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                host.session.fetchInventoryFolder(current, force = isForcedRefresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                canRetryInventoryLoad = true
                lastFailedRefreshFolderId = current
            } finally {
                loading = false
            }
        }

        // Fetch notecard asset text whenever a notecard is opened or retried.
        val resolvedReadingNotecard = readingNotecard?.let { inv.resolveItem(it) }
        LaunchedEffect(readingNotecard?.id, resolvedReadingNotecard?.assetId, notecardReloadNonce) {
            val card = readingNotecard ?: return@LaunchedEffect
            notecardLoading = true
            notecardError = null
            notecardBody = null
            notecardEmbeddedItemsBlock = null
            notecardEmbeddedItemCount = 0
            notecardEmbeddedItems = emptyList()
            try {
                val parsed = if (card.parentId == Messages.NULL_UUID) {
                    val assetId = card.assetId
                        ?: throw java.io.IOException(ctx.getString(R.string.social_inventory_notecard_no_asset_id))
                    host.session.fetchNotecardByAssetId(assetId)
                } else {
                    host.session.fetchNotecard(card)
                }
                notecardBody = parsed.bodyText
                notecardEmbeddedItemsBlock = parsed.embeddedItemsBlock
                notecardEmbeddedItemCount = parsed.embeddedItemCount
                notecardEmbeddedItems = parsed.embeddedItems
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notecardError = e.toUserFacingError(ctx, fallbackResId = R.string.social_inventory_notecard_load_failed)
            } finally {
                notecardLoading = false
            }
        }

        // Fetch existing notecard text before opening the editor so failures never overwrite with blank text.
        LaunchedEffect(editingNotecardItem?.id, editingNotecardReloadNonce) {
            val card = editingNotecardItem ?: return@LaunchedEffect
            editingNotecardLoading = true
            editingNotecardError = null
            try {
                val existing = host.session.fetchNotecard(card)
                editingNotecardItem = null
                notecardEditorMode = NotecardEditMode.Edit(
                    item = card,
                    initialText = existing.bodyText,
                    embeddedItemsBlock = existing.embeddedItemsBlock,
                    embeddedItemCount = existing.embeddedItemCount,
                    embeddedItems = existing.embeddedItems,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                editingNotecardError = e.toUserFacingError(ctx, fallbackResId = R.string.social_inventory_notecard_load_failed)
            } finally {
                editingNotecardLoading = false
            }
        }

        LaunchedEffect(pendingScrollTarget, folders, items, isBrowseMode, isLoaded, current, leadingHeaderItemCount) {
            val target = pendingScrollTarget ?: return@LaunchedEffect
            if (!isBrowseMode) return@LaunchedEffect
            val expectedFolderId = target.navigationPath.lastOrNull()
                ?: if (target.isLibrary) libraryRoot else root
            if (expectedFolderId != current) return@LaunchedEffect
            val entryIndex = if (target.isFolder) {
                folders.indexOfFirst { it.id == target.targetId }
            } else {
                val itemIdx = items.indexOfFirst { it.id == target.targetId }
                if (itemIdx >= 0) folders.size + itemIdx else -1
            }
            if (entryIndex >= 0) {
                val scrollIndex = leadingHeaderItemCount + entryIndex
                if (layoutMode == InventoryLayoutMode.GRID) {
                    if (reduceMotion) {
                        gridState.scrollToItem(scrollIndex)
                    } else {
                        gridState.animateScrollToItem(scrollIndex)
                    }
                } else if (reduceMotion) {
                    listState.scrollToItem(scrollIndex)
                } else {
                    listState.animateScrollToItem(scrollIndex)
                }
                highlightedEntryId = target.targetId
                pendingScrollTarget = null
            } else if (isLoaded) {
                pendingScrollTarget = null
            }
        }

        // Pin active navigation path so LRU eviction never drops the visible folder or its breadcrumbs.
        LaunchedEffect(host.session, instanceId, isLibraryTab, root, libraryRoot, activePath) {
            val activeRoot = if (isLibraryTab) libraryRoot else root
            host.session.setActiveInventoryPath(
                instanceId,
                buildList(activePath.size + 1) {
                    if (activeRoot != null) add(activeRoot)
                    addAll(activePath)
                },
            )
        }

        // Start throttled background folder crawl while at least one InventoryScreen is open;
        // stop only when the last open inventory pane disposes.
        DisposableEffect(host.session, instanceId) {
            val shouldStartCrawl = host.inventoryPaneCoordinator.onPaneMounted(
                instanceId = instanceId,
                displayLabel = displayLabel,
            )
            if (shouldStartCrawl) {
                host.session.startInventoryCrawl()
            }
            onDispose {
                host.session.clearActiveInventoryPath(instanceId)
                val shouldStopCrawl = host.inventoryPaneCoordinator.onPaneUnmounted(instanceId)
                if (shouldStopCrawl) {
                    host.session.stopInventoryCrawl()
                }
            }
        }

        // Eagerly load Inbox (typeDefault == 50) or Current Outfit (typeDefault == 46) when those tabs are opened or invalidated.
        val eagerTabTargetFolderId = InventoryActionLogic.eagerLoadTargetFolderId(inv, filterState.tab)
        LaunchedEffect(filterState.tab, eagerTabTargetFolderId, eagerTabTargetFolderId != null && eagerTabTargetFolderId in inv.loaded) {
            val targetFolderId = eagerTabTargetFolderId ?: return@LaunchedEffect
            if (targetFolderId in inv.loaded) return@LaunchedEffect
            loading = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                host.session.fetchInventoryFolder(targetFolderId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                canRetryInventoryLoad = true
                lastFailedRefreshFolderId = targetFolderId
            } finally {
                loading = false
            }
        }
    }
}
