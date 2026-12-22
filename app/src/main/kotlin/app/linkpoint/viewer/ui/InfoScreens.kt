package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupChatSilenceState
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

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
        )
    }
    SyncUnsetInventoryLayoutMode(host, defaultLayoutMode, state::applyPackDefaultLayoutMode)
    return state
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    host: ViewerHost,
    enableCrossPaneDrag: Boolean = LocalCockpitDragEnabled.current,
) {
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
    val uiScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val uiState = rememberInventoryUiState(host)
    val findOriginalNotLoadedMsg = stringResource(R.string.inventory_find_original_not_loaded)
    val findOriginalBrokenMsg = stringResource(R.string.inventory_find_original_broken)
    var path by rememberSaveable(stateSaver = UuidListSaver) { mutableStateOf<List<UUID>>(emptyList()) }
    var libraryPath by rememberSaveable(stateSaver = UuidListSaver) { mutableStateOf<List<UUID>>(emptyList()) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_INVENTORY] ?: "all"
    val activeTab = resolveInventorySubViewTab(activeSubView)
    val isLibraryTab = activeTab == InventoryTab.LIBRARY
    with(uiState) {
        val pendingLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
        LaunchedEffect(pendingLinkManager) {
            if (pendingLinkManager != null) {
                val consumed = host.consumePendingOpenLinkManager()
                if (consumed != null) {
                    linkManagerRequest = consumed
                }
            }
        }
        val filterState = remember(baseFilterState, activeTab) { baseFilterState.copy(tab = activeTab) }
        val root = inv.rootId
        val libraryRoot = inv.libraryRootId
        val hasActiveSearch = filterQuery.isNotBlank() || selectedAssetTypes.isNotEmpty() || filterState.hasActiveItemFilter || filterState.includeTrash
        fun clearActiveSelection() {
            if (selectionState.hasSelection) {
                selectionState = selectionState.clearSelection()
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
        fun clearSearchAndFilters() {
            clearActiveSelection()
            filterQuery = ""
            selectedAssetTypes = emptySet()
            baseFilterState = baseFilterState.copy(
                assetFilter = InventoryAssetFilter.ALL,
                permissionFilters = emptySet(),
                includeTrash = false,
                demosOnly = false,
            )
        }

        fun applyFindOriginalResolution(resolution: FindOriginalResolution) {
            when (resolution) {
                is FindOriginalResolution.Resolved -> {
                    if (selectionState.isMultiSelectMode) {
                        selectionState = selectionState.exitMultiSelect()
                    }
                    clearSearchAndFilters()
                    if (resolution.isLibrary) {
                        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
                        libraryPath = resolution.navigationPath
                    } else {
                        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
                        path = resolution.navigationPath
                    }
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
        val inventoryBackEnabled = !showAssetUpload && (mutationBusy || selectionState.isMultiSelectMode || filterState.tab != InventoryTab.ALL || hasActiveSearch || path.isNotEmpty() || libraryPath.isNotEmpty())
        val handleInventoryBack: () -> Unit = {
            if (!mutationBusy) {
                when {
                    selectionState.isMultiSelectMode -> selectionState = selectionState.exitMultiSelect()

                    hasActiveSearch -> clearSearchAndFilters()

                    isLibraryTab && libraryPath.isNotEmpty() -> {
                        clearActiveSelection()
                        libraryPath = libraryPath.dropLast(1)
                    }

                    filterState.tab != InventoryTab.ALL -> {
                        clearActiveSelection()
                        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
                        sortOrder = InventorySortOrder.NAME_ASC
                    }

                    else -> {
                        clearActiveSelection()
                        path = path.dropLast(1)
                    }
                }
            }
        }
        // RLVa @showinv=n locks the whole inventory screen; emergency release stays reachable.
        val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canOpenInventory()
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
                contentModifier = Modifier.testTag("inventory_screen_content"),
            ) {
                LinkpointStateBlock(
                    message = stringResource(R.string.commerce_inv_grid_sent_no_inventory),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return
        }
        LaunchedEffect(pendingReveal, root) {
            val req = pendingReveal ?: return@LaunchedEffect
            host.consumeInventoryReveal(req.requestId)
            if (showAssetUpload) {
                showAssetUpload = false
                launchBulkPickerOnOpen = false
                uploadTargetFolderId = null
            }
            val isCrawlComplete = !crawlProgress.isCrawling &&
                inv.unloadedFolderCount == 0 &&
                InventoryActionLogic.unloadedLibraryFolderCount(inv) == 0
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
        val selectedTargets = remember(inv, selectionState.selectedIds) {
            InventoryActionLogic.resolveSelectedTargets(inv, selectionState.selectedIds)
        }
        val bulkCaps = remember(inv, selectedTargets, wornWearables, wornAttachmentIds, rlvaAllowsShare) {
            InventoryActionLogic.bulkCapabilitiesFor(
                state = inv,
                targets = selectedTargets,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                rlvaAllowsShare = rlvaAllowsShare,
            )
        }

        fun runBulkOperation(
            verb: String,
            pastTense: String,
            block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
        ) = launchBulkInventoryOperation(ctx, uiScope, uiState, snack, selectedTargets.size, verb, pastTense, block)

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

        fun runMutation(actionLabel: String, block: suspend () -> Unit) = launchInventoryMutation(ctx, uiScope, uiState, actionLabel, block)

        fun pasteClipboardIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardIntoFolder(host, ctx, folder, ::runMutation, { outfitNotice = it }, { error = it }) { bulkFailureDetails = it }

        fun pasteClipboardLinkIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardLinkIntoFolder(host, ctx, folder, ::runMutation, { outfitNotice = it }, { error = it }) { bulkFailureDetails = it }

        val nowEpochSec = remember(inv, filterState.tab, recentWindow, forceRefreshNonce) {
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
        val browseFolders = remember(inv.folders, current, isBrowseMode, libraryMissing, activeLocaleTags, defaultLocale) {
            if (isBrowseMode && !libraryMissing) {
                InventoryActionLogic.directChildren(inv, current)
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

        val splitSelection = LocalNonWorldSplitSelection.current
        fun handlePrimaryItemTap(item: InventoryItem) {
            if (splitSelection?.isSplitDetailPaneActive == true) {
                val decision = InventoryActionLogic.primaryTapDecision(inv, item)
                if (decision == InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER) {
                    val targetFolderId = inv.resolveLinkedFolderId(item)
                    if (targetFolderId != null) {
                        clearSearchAndFilters()
                        if (inv.isLibraryFolder(targetFolderId)) {
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
                            libraryPath = inv.navigationPathTo(targetFolderId)
                        } else {
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
                            path = inv.navigationPathTo(targetFolderId)
                        }
                        return
                    }
                }
                splitSelection.selectInventoryItem(item)
                return
            }
            handleInventoryPrimaryItemTap(
                host = host,
                inv = inv,
                uiState = uiState,
                item = item,
                clearSearchAndFilters = ::clearSearchAndFilters,
                onPathChange = { path = it },
                onLibraryPathChange = { libraryPath = it },
            )
        }

        DisposableEffect(host.worldInput) {
            onDispose {
                host.worldInput.textInputFocused = false
            }
        }

        InventoryLoadingEffects(
            host = host,
            uiState = uiState,
            inv = inv,
            root = root,
            libraryRoot = libraryRoot,
            isLibraryTab = isLibraryTab,
            libraryMissing = libraryMissing,
            path = path,
            libraryPath = libraryPath,
            onPathChange = { path = it },
            onLibraryPathChange = { libraryPath = it },
            filterQuery = filterQuery,
            activePath = activePath,
            current = current,
            filterState = filterState,
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
            knownNames = knownNames,
            crawlProgress = crawlProgress,
            minCreationDateSec = minCreationDateSec,
            clearActiveSelection = ::clearActiveSelection,
            folders = folders,
            items = items,
            isBrowseMode = isBrowseMode,
            isLoaded = isLoaded,
            reduceMotion = reduceMotion,
            listState = listState,
            gridState = gridState,
            defaultLoadError = defaultLoadError,
        )

        val isPipBoyTerminal = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY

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
                        onPathChange = { path = it },
                        onLibraryPathChange = { libraryPath = it },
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
                        activeSubView = activeSubView,
                        clearActiveSelection = ::clearActiveSelection,
                        clearSearchAndFilters = ::clearSearchAndFilters,
                        onPasteClipboard = ::pasteClipboardIntoFolder,
                        onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
                        onClearClipboard = { host.inventoryClipboard.value = emptyList() },
                        triggerManualRefresh = ::triggerManualRefresh,
                        runBulkOperation = ::runBulkOperation,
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
                        knownNames = knownNames,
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
                        onPathChange = { path = it },
                        onLibraryPathChange = { libraryPath = it },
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
                        clearActiveSelection = ::clearActiveSelection,
                        clearSearchAndFilters = ::clearSearchAndFilters,
                        onPasteClipboard = ::pasteClipboardIntoFolder,
                        onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
                        onClearClipboard = { host.inventoryClipboard.value = emptyList() },
                        triggerManualRefresh = ::triggerManualRefresh,
                        runBulkOperation = ::runBulkOperation,
                        handlePrimaryItemTap = ::handlePrimaryItemTap,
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
            trashId = trashId,
            lostAndFoundId = lostAndFoundId,
            selectedTargets = selectedTargets,
            bulkCaps = bulkCaps,
            clearActiveSelection = ::clearActiveSelection,
            clearSearchAndFilters = ::clearSearchAndFilters,
            applyFindOriginalResolution = ::applyFindOriginalResolution,
            runMutation = ::runMutation,
            onPasteClipboard = ::pasteClipboardIntoFolder,
            onPasteClipboardAsLink = ::pasteClipboardLinkIntoFolder,
            runBulkOperation = ::runBulkOperation,
            folders = folders,
            items = items,
        )
    }
}

@Composable
private fun ClassicInventoryBody(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    enableCrossPaneDrag: Boolean,
    inv: InventoryState,
    knownNames: Map<UUID, String>,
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
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    onPasteClipboard: (InventoryFolder) -> Unit,
    onPasteClipboardAsLink: (InventoryFolder) -> Unit,
    onClearClipboard: () -> Unit,
    triggerManualRefresh: (UUID) -> Unit,
    runBulkOperation: (String, String, suspend ((Int, Int) -> Unit) -> BulkInventoryResult) -> Unit,
    handlePrimaryItemTap: (InventoryItem) -> Unit,
) {
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        maxWidth = 840.dp,
        contentPadding = PaddingValues(0.dp),
        contentModifier = Modifier.testTag("inventory_screen_content"),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (filterState.tab == InventoryTab.MARKETPLACE) {
                MarketplaceListingsView(host, inv, isConnected, filterQuery, onFilterQueryChange, uiScope, snack)
            } else {
                InventoryHeaderAndBreadcrumbs(
                    uiState = uiState,
                    inv = inv,
                    crawlProgress = crawlProgress,
                    path = path,
                    libraryPath = libraryPath,
                    onPathChange = onPathChange,
                    onLibraryPathChange = onLibraryPathChange,
                    filterQuery = filterQuery,
                    isLibraryTab = isLibraryTab,
                    filterState = filterState,
                    hasActiveSearch = hasActiveSearch,
                    clearActiveSelection = clearActiveSelection,
                    clearSearchAndFilters = clearSearchAndFilters,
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
                    triggerManualRefresh = triggerManualRefresh,
                )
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
                    current = current,
                    visible = visible,
                    tabContext = tabContext,
                    items = items,
                    inventoryClipboard = inventoryClipboard,
                    onPasteClipboard = onPasteClipboard,
                    onPasteClipboardAsLink = onPasteClipboardAsLink,
                    onClearClipboard = onClearClipboard,
                    triggerManualRefresh = triggerManualRefresh,
                )
                InventoryQuickRecentsHost(
                    host = host,
                    inv = inv,
                    knownNames = knownNames,
                    tab = filterState.tab,
                    isGlobalSearch = visible.isGlobalSearch,
                    minCreationDateSec = uiState.recentWindow.cutoffEpochSec(nowEpochSec, host.session.loginTimestampSec),
                    collapsed = uiState.recentsStripCollapsed,
                    busy = uiState.mutationBusy,
                    onToggleCollapsed = { uiState.recentsStripCollapsed = !uiState.recentsStripCollapsed },
                    onItemTap = handlePrimaryItemTap,
                )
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
                    filterQuery = filterQuery,
                    onFilterQueryChange = onFilterQueryChange,
                    nowEpochSec = nowEpochSec,
                    isLibraryTab = isLibraryTab,
                    filterState = filterState,
                    libraryRoot = libraryRoot,
                    clearActiveSelection = clearActiveSelection,
                    clearSearchAndFilters = clearSearchAndFilters,
                    selectedTargets = selectedTargets,
                    bulkCaps = bulkCaps,
                    runBulkOperation = runBulkOperation,
                    visible = visible,
                    folders = folders,
                    items = items,
                    handlePrimaryItemTap = handlePrimaryItemTap,
                )
            }
        }
    }
}

private fun launchInventoryMutation(
    ctx: android.content.Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    actionLabel: String,
    block: suspend () -> Unit,
) {
    with(uiState) {
        uiScope.launch {
            mutationBusy = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(R.string.social_inventory_action_failed, actionLabel))
            } finally {
                mutationBusy = false
            }
        }
    }
}

private fun handleInventoryPrimaryItemTap(
    host: ViewerHost,
    inv: InventoryState,
    uiState: InventoryUiState,
    item: InventoryItem,
    clearSearchAndFilters: () -> Unit,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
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
                if (inv.isLibraryFolder(targetFolderId)) {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "library")
                    onLibraryPathChange(inv.navigationPathTo(targetFolderId))
                } else {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
                    onPathChange(inv.navigationPathTo(targetFolderId))
                }
            } else {
                uiState.activeSheetTarget = InventoryTarget.Item(item)
            }
        }

        InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR -> {
            uiState.editingScriptIsNewState.value = false
            uiState.editingScript = item
        }

        InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW,
        InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW,
        -> uiState.previewingMedia = item

        InventoryPrimaryTapDecision.OPEN_ACTION_SHEET -> uiState.activeSheetTarget = InventoryTarget.Item(item)
    }
}

private fun launchBulkInventoryOperation(
    ctx: android.content.Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    snack: SnackbarHostState,
    selectedCount: Int,
    verb: String,
    pastTense: String,
    block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
) {
    with(uiState) {
        uiScope.launch {
            mutationBusy = true
            bulkActionVerb = verb
            bulkProgress = 0 to selectedCount
            bulkFailureDetails = emptyList()
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                val result = block { done, total ->
                    bulkProgress = done to total
                }
                selectionState = if (result.hasFailures) {
                    selectionState.copy(selectedIds = result.failedIds)
                } else {
                    selectionState.exitMultiSelect()
                }
                if (result.hasFailures) {
                    bulkFailureDetails = InventoryActionLogic.formatBulkFailureDetails(ctx, result)
                        .filter { it.isNotBlank() }
                        .distinct()
                }
                val summary = InventoryActionLogic.formatBulkActionSummary(
                    actionPastTense = pastTense,
                    succeeded = result.succeeded,
                    failed = result.failed,
                ).asString(ctx)
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(
                    message = summary,
                    duration = SnackbarDuration.Short,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(R.string.social_inventory_complete_failed, verb))
                error = msg
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Short,
                )
            } finally {
                bulkProgress = null
                bulkActionVerb = null
                mutationBusy = false
            }
        }
    }
}

@Composable
private fun InventoryLoadingEffects(
    host: ViewerHost,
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
    clearActiveSelection: () -> Unit,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    isBrowseMode: Boolean,
    isLoaded: Boolean,
    reduceMotion: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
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
            sortOrder,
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

        LaunchedEffect(pendingScrollTarget, folders, items, isBrowseMode, isLoaded, current) {
            val target = pendingScrollTarget ?: return@LaunchedEffect
            if (!isBrowseMode) return@LaunchedEffect
            val expectedFolderId = target.navigationPath.lastOrNull()
                ?: if (target.isLibrary) libraryRoot else root
            if (expectedFolderId != current) return@LaunchedEffect
            val scrollIndex = if (target.isFolder) {
                folders.indexOfFirst { it.id == target.targetId }
            } else {
                val itemIdx = items.indexOfFirst { it.id == target.targetId }
                if (itemIdx >= 0) folders.size + itemIdx else -1
            }
            if (scrollIndex >= 0) {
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
        LaunchedEffect(host.session, isLibraryTab, root, libraryRoot, activePath) {
            val activeRoot = if (isLibraryTab) libraryRoot else root
            host.session.setActiveInventoryPath(
                buildList(activePath.size + 1) {
                    if (activeRoot != null) add(activeRoot)
                    addAll(activePath)
                },
            )
        }

        // Start throttled background folder crawl while InventoryScreen is open; stop on dispose.
        DisposableEffect(host.session) {
            host.session.startInventoryCrawl()
            onDispose {
                host.session.stopInventoryCrawl()
                host.session.setActiveInventoryPath(emptyList())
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(host: ViewerHost) {
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val activeSessions by host.session.activeGroupSessions.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val liveNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsStateWithLifecycle()
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    val profiles by host.session.groupProfiles.collectAsStateWithLifecycle()
    val titlesMap by host.session.groupTitles.collectAsStateWithLifecycle()
    val rolesMap by host.session.groupRoles.collectAsStateWithLifecycle()
    val roleMembersMap by host.session.groupRoleMembers.collectAsStateWithLifecycle()
    val membersMap by host.session.groupMembers.collectAsStateWithLifecycle()
    val banListsMap by host.session.groupBanLists.collectAsStateWithLifecycle()
    val parcelsMap by host.session.groupParcels.collectAsStateWithLifecycle()
    val accountingMap by host.session.groupAccounting.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    val noticesMap by host.session.groupNoticeSummaries.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GROUPS] ?: "groups"
    var selectedGroup by remember { mutableStateOf<GroupInfo?>(null) }
    var rolesGroupId by remember(activeGroupId) { mutableStateOf(activeGroupId) }
    val initialGroupTab = rememberPendingGroupLandTab(host, groups, activeSubView, selectedGroup) { selectedGroup = it }
    var groupSearchQuery by rememberSaveable { mutableStateOf("") }
    var groupSortMode by rememberSaveable { mutableStateOf(GroupListSortMode.ALPHABETICAL) }
    var selectedGroupFilterId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedGroupFilter = remember(selectedGroupFilterId) {
        selectedGroupFilterId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    }
    val modals = remember { GroupsModalState() }
    val uiScope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val ctx = LocalContext.current
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val titleUpdateFailedMsg = stringResource(R.string.group_title_update_failed)
    val prefUpdateFailedMsg = stringResource(R.string.group_preference_update_failed)
    val roleTitleLoadFailedMsg = stringResource(R.string.group_role_title_load_failed)
    val roleTitleLoadTimeoutMsg = stringResource(R.string.group_role_title_load_timeout)
    val rolesLoadFailedMsg = stringResource(R.string.group_roles_load_failed)
    val rolesLoadTimeoutMsg = stringResource(R.string.group_roles_load_timeout)
    val showMemberSnackbar: (String) -> Unit = { message ->
        val _ = uiScope.launch {
            val _ = hostSnack?.showSnackbar(message)
        }
    }
    fun runGroupInlineSessionAction(
        failureFallback: String,
        action: () -> Unit,
    ) {
        val _ = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = showMemberSnackbar,
        ) {
            val _ = runCatching(action).onFailure { err ->
                if (err is CancellationException || err is IllegalStateException) {
                    throw err
                }
                val msg = err.toUserFacingError(ctx, fallbackMessage = failureFallback)
                showMemberSnackbar(msg)
            }
        }
    }
    val cs = MaterialTheme.colorScheme

    if (groups.isEmpty() && liveNotices.isEmpty()) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            maxWidth = 760.dp,
            contentModifier = Modifier.testTag("groups_screen_content"),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LinkpointStateBlock(
                    message = stringResource(R.string.social_groups_grid_sent_no_groups),
                    modifier = Modifier.fillMaxWidth(),
                )
                ThemedButton(
                    onClick = { modals.showCreateGroup = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_button"),
                ) {
                    Icon(Icons.Filled.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.group_action_create_group))
                }
            }
        }
        if (modals.showCreateGroup) {
            CreateGroupDialog(host = host, onDismiss = { modals.showCreateGroup = false })
        }
        return
    }

    val filteredLiveNotices = remember(liveNotices, selectedGroupFilter) {
        if (selectedGroupFilter == null) liveNotices else liveNotices.filter { it.groupId == selectedGroupFilter }
    }

    val current = selectedGroup?.let { sel -> groups.firstOrNull { it.id == sel.id } }

    if (activeSubView == "roles") {
        GroupsRolesSubView(
            host = host,
            groups = groups,
            activeGroupId = activeGroupId,
            current = current,
            rolesGroupId = rolesGroupId,
            titlesMap = titlesMap,
            rolesMap = rolesMap,
            profiles = profiles,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            titleUpdateFailedMsg = titleUpdateFailedMsg,
            roleTitleLoadFailedMsg = roleTitleLoadFailedMsg,
            roleTitleLoadTimeoutMsg = roleTitleLoadTimeoutMsg,
            rolesLoadFailedMsg = rolesLoadFailedMsg,
            rolesLoadTimeoutMsg = rolesLoadTimeoutMsg,
            runGroupInlineSessionAction = ::runGroupInlineSessionAction,
            onSelectRolesGroupId = { rolesGroupId = it },
            onBackToGroups = {
                selectedGroup = null
                host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
            },
        )
    } else if (current != null) {
        GroupDetailView(
            host = host,
            current = current,
            activeGroupId = activeGroupId,
            profiles = profiles,
            titlesMap = titlesMap,
            rolesMap = rolesMap,
            roleMembersMap = roleMembersMap,
            membersMap = membersMap,
            banListsMap = banListsMap,
            parcelsMap = parcelsMap,
            accountingMap = accountingMap,
            knownNames = knownNames,
            friendIds = friendIds,
            noticesMap = noticesMap,
            liveNotices = liveNotices,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            titleUpdateFailedMsg = titleUpdateFailedMsg,
            prefUpdateFailedMsg = prefUpdateFailedMsg,
            roleTitleLoadFailedMsg = roleTitleLoadFailedMsg,
            roleTitleLoadTimeoutMsg = roleTitleLoadTimeoutMsg,
            rolesLoadFailedMsg = rolesLoadFailedMsg,
            rolesLoadTimeoutMsg = rolesLoadTimeoutMsg,
            runGroupInlineSessionAction = ::runGroupInlineSessionAction,
            showMemberSnackbar = showMemberSnackbar,
            uiScope = uiScope,
            ctx = ctx,
            modals = modals,
            initialTab = initialGroupTab,
            onBack = { selectedGroup = null },
        )
    } else {
        GroupsListAndNoticesView(
            host = host,
            groups = groups,
            activeSessions = activeSessions,
            groupChat = groupChat,
            liveNotices = liveNotices,
            filteredLiveNotices = filteredLiveNotices,
            chatUnread = chatUnread,
            unreadGroupNotices = unreadGroupNotices,
            activeGroupId = activeGroupId,
            profiles = profiles,
            titlesMap = titlesMap,
            activeSubView = activeSubView,
            groupSearchQuery = groupSearchQuery,
            onGroupSearchQueryChange = { groupSearchQuery = it },
            groupSortMode = groupSortMode,
            onGroupSortModeChange = { groupSortMode = it },
            selectedGroupFilter = selectedGroupFilter,
            onSelectedGroupFilterIdChange = { selectedGroupFilterId = it },
            onSelectGroup = { selectedGroup = it },
            onOpenGroupRoles = { group ->
                rolesGroupId = group.id
                host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "roles")
            },
            prefUpdateFailedMsg = prefUpdateFailedMsg,
            runGroupInlineSessionAction = ::runGroupInlineSessionAction,
            uiScope = uiScope,
            modals = modals,
        )
    }

    GroupsDialogsHost(
        host = host,
        profiles = profiles,
        rolesMap = rolesMap,
        roleMembersMap = roleMembersMap,
        membersMap = membersMap,
        knownNames = knownNames,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        uiScope = uiScope,
        modals = modals,
        onClearSelectedGroup = { selectedGroup = null },
    )
}

internal class GroupsModalState {
    var confirmLeave by mutableStateOf<GroupInfo?>(null)
    var showPostNoticeFor by mutableStateOf<GroupInfo?>(null)
    var showInviteFor by mutableStateOf<GroupInfo?>(null)
    var confirmEject by mutableStateOf<Pair<GroupInfo, GroupMember>?>(null)
    var ejectError by mutableStateOf<String?>(null)
    var banActionError by mutableStateOf<String?>(null)
    var showCreateGroup by mutableStateOf(false)
    var showEditInfoFor by mutableStateOf<GroupInfo?>(null)
    var roleEditorState by mutableStateOf<Pair<GroupInfo, GroupRoleData?>?>(null)
    var confirmDeleteRole by mutableStateOf<Pair<GroupInfo, GroupRoleData>?>(null)
    var assignRolesTarget by mutableStateOf<Pair<GroupInfo, GroupMember>?>(null)
    var showAddBanFor by mutableStateOf<GroupInfo?>(null)
    var confirmBanTarget by mutableStateOf<Triple<GroupInfo, UUID, String>?>(null)
    var pendingTeleportOffer by mutableStateOf<Pair<PendingTeleportPrompt, (String) -> Unit>?>(null)
}

@Composable
internal fun GroupChatSilencePreferenceRow(
    groupName: String,
    activeRule: GroupSilenceRule?,
    nowMs: Long,
    onSilence: (GroupSilenceDuration) -> Unit,
    onUnmute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val statusText = when (activeRule) {
        null -> stringResource(R.string.group_pref_mute_status_active)

        GroupSilenceRule.Indefinite -> stringResource(R.string.group_pref_mute_status_indefinite)

        GroupSilenceRule.UntilRelog -> stringResource(R.string.group_pref_mute_status_until_relog)

        is GroupSilenceRule.SnoozedUntil -> {
            val mins = GroupChatSilenceState.remainingMinutes(activeRule.expiresAtMs, nowMs)
            pluralStringResource(R.plurals.group_pref_mute_status_snoozed, mins, mins)
        }
    }
    val rowCd = stringResource(R.string.group_pref_mute_chat_cd, LocaleFormatters.isolateBidi(groupName))
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .audioClickable(role = Role.Button) { menuExpanded = true }
                .semantics(mergeDescendants = true) { contentDescription = "$rowCd, $statusText" }
                .padding(vertical = 6.dp)
                .testTag("group_pref_mute_selector"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.group_pref_mute_chat),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeRule != null) cs.primary else cs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (activeRule != null) Icons.Filled.NotificationsOff else Icons.Filled.Notifications,
                contentDescription = null,
                tint = if (activeRule != null) cs.primary else cs.onSurfaceVariant,
            )
        }
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            if (activeRule != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.group_mute_option_unmute)) },
                    onClick = {
                        menuExpanded = false
                        onUnmute()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_pref_mute_option_unmute"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_15m)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.FIFTEEN_MINUTES)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_15m"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_1h)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.ONE_HOUR)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_1h"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_until_relog)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.UNTIL_RELOG)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_until_relog"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.group_mute_option_indefinite)) },
                onClick = {
                    menuExpanded = false
                    onSilence(GroupSilenceDuration.INDEFINITE)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_pref_mute_option_indefinite"),
            )
        }
    }
}

internal fun resolveGroupMemberTargetNames(knownName: String?): Pair<String, String> {
    val normalized = knownName?.ifBlank { null }
    val displayName = normalized ?: "—"
    val profileNameArg = normalized.orEmpty()
    return displayName to profileNameArg
}

@Composable
internal fun GroupMemberCard(
    agentId: UUID,
    displayName: String,
    subtitle: String,
    isSelf: Boolean,
    isFriend: Boolean,
    isConnected: Boolean,
    canAssignRoles: Boolean,
    canEject: Boolean,
    canBan: Boolean,
    onOpenProfile: () -> Unit,
    onSendIm: () -> Unit,
    onOfferTeleport: () -> Unit,
    onAddFriend: () -> Unit,
    onAssignRoles: () -> Unit,
    onEject: () -> Unit,
    onBan: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val hasOfficerActions = canAssignRoles || canEject || canBan
    val initials = remember(displayName) {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 && parts[0] != "—" -> parts[0].take(2).uppercase()
            else -> "?"
        }
    }
    ThemedCard(
        onClick = onOpenProfile,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("group_member_card_$agentId"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(cs.secondaryContainer, LocalLinkpointLook.current.badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSecondaryContainer,
                    fontWeight = FontWeight.Medium,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                ThemedIconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_member_menu_btn_$agentId"),
                ) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.group_member_actions_cd),
                    )
                }
                ThemedDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.group_member_action_view_profile)) },
                        onClick = {
                            menuExpanded = false
                            onOpenProfile()
                        },
                        modifier = Modifier.testTag("group_member_action_view_profile_$agentId"),
                    )
                    if (!isSelf) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_member_action_send_im)) },
                            onClick = {
                                menuExpanded = false
                                onSendIm()
                            },
                            modifier = Modifier.testTag("group_member_action_send_im_$agentId"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_people_offer_teleport)) },
                            enabled = isConnected,
                            onClick = {
                                menuExpanded = false
                                onOfferTeleport()
                            },
                            modifier = Modifier.testTag("group_member_action_offer_teleport_$agentId"),
                        )
                        if (!isFriend) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.social_profile_extras_add_friend)) },
                                enabled = isConnected,
                                onClick = {
                                    menuExpanded = false
                                    onAddFriend()
                                },
                                modifier = Modifier.testTag("group_member_action_add_friend_$agentId"),
                            )
                        }
                    }
                    if (hasOfficerActions) {
                        ThemedHorizontalDivider(
                            modifier = Modifier.testTag("group_member_menu_divider_$agentId"),
                        )
                    }
                    if (canAssignRoles) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_action_assign_roles)) },
                            onClick = {
                                menuExpanded = false
                                onAssignRoles()
                            },
                            modifier = Modifier.testTag("group_member_action_assign_roles_$agentId"),
                        )
                    }
                    if (canEject) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_action_eject), color = cs.error) },
                            onClick = {
                                menuExpanded = false
                                onEject()
                            },
                            modifier = Modifier.testTag("group_member_action_eject_$agentId"),
                        )
                    }
                    if (canBan) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_action_ban), color = cs.error) },
                            onClick = {
                                menuExpanded = false
                                onBan()
                            },
                            modifier = Modifier.testTag("group_member_action_ban_$agentId"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PostGroupNoticeDialog(
    host: ViewerHost,
    group: GroupInfo,
    onDismiss: () -> Unit,
) {
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    PostGroupNoticeDialogContent(
        inv = inv,
        isConnected = isConnected,
        onSendNotice = { subject, body, attachment ->
            var disconnectedError: String? = null
            val dispatched = try {
                runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { disconnectedError = it },
                ) {
                    host.session.sendGroupNotice(
                        groupId = group.id,
                        subject = subject,
                        body = body,
                        attachment = attachment,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                return@PostGroupNoticeDialogContent Result.failure(e)
            }
            if (dispatched) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(disconnectedError ?: disconnectedMsg))
            }
        },
        onDismiss = onDismiss,
        inputModifier = Modifier.worldTextInputFocus(host.worldInput),
        attachmentPickerSheet = { onSelectItem, onDismissPicker ->
            GroupNoticeAttachmentPickerSheet(
                host = host,
                onSelectItem = onSelectItem,
                onDismiss = onDismissPicker,
            )
        },
    )
}

@Composable
internal fun PostGroupNoticeDialogContent(
    inv: InventoryState,
    onSendNotice: (subject: String, body: String, attachment: InventoryItem?) -> Result<Unit>,
    onDismiss: () -> Unit,
    attachmentPickerSheet: @Composable (
        onSelectItem: (InventoryItem) -> Unit,
        onDismissPicker: () -> Unit,
    ) -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    isConnected: Boolean = true,
) {
    val hasAttachableItems = remember(inv.rootId, inv.folders, inv.items) {
        inv.rootId != null || inv.folders.isNotEmpty() || inv.items.values.any { it.isNotEmpty() }
    }
    var subject by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var selectedItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var fallbackSelectedItem by remember { mutableStateOf<InventoryItem?>(null) }
    val selectedItem = remember(selectedItemId, inv.items, fallbackSelectedItem) {
        val parsedId = selectedItemId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return@remember null
        inv.items.values.asSequence().flatten().firstOrNull { it.id == parsedId }
            ?: fallbackSelectedItem?.takeIf { it.id == parsedId }
    }
    var pickerExpanded by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val hasUnsavedDraft = subject.isNotEmpty() || body.isNotEmpty() || selectedItemId != null
    val emptySubjectMsg = stringResource(R.string.group_post_notice_empty_subject)
    val sendFailedMsg = stringResource(R.string.group_post_notice_send_failed)
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.group_post_notice_title),
        onDismissRequest = onDismiss,
        canDismiss = !hasUnsavedDraft,
        onDismissBlocked = { showDiscardConfirm = true },
        scrollableBody = false,
        modifier = modifier,
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (subject.trim().isEmpty()) {
                        validationError = emptySubjectMsg
                    } else if (!isConnected) {
                        // Preserve the draft and surface the reconnecting copy directly;
                        // routing it through Result/toUserFacingError classified the
                        // localized message as a generic send failure.
                        validationError = disconnectedMsg
                    } else {
                        validationError = null
                        onSendNotice(subject, body, selectedItem).fold(
                            onSuccess = { onDismiss() },
                            onFailure = { error ->
                                validationError = if (error.message == disconnectedMsg) {
                                    disconnectedMsg
                                } else {
                                    error.toUserFacingError(ctx, fallbackMessage = sendFailedMsg)
                                }
                            },
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_send"),
            ) { Text(stringResource(R.string.group_post_notice_send)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = { if (hasUnsavedDraft) showDiscardConfirm = true else onDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_cancel"),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_post_notice_reconnecting_banner")
            }
            ThemedTextField(
                value = subject,
                onValueChange = {
                    subject = it
                    validationError = null
                },
                label = { Text(stringResource(R.string.group_post_notice_subject)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_subject"),
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    body = it
                    validationError = null
                },
                label = { Text(stringResource(R.string.group_post_notice_body)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(inputModifier)
                    .testTag("group_post_notice_body"),
            )
            Text(
                text = stringResource(R.string.group_post_notice_attachment_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                selectedItem?.let { item ->
                    Icon(
                        imageVector = sharePickerIconForAssetType(item.assetType),
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = selectedItem?.name ?: stringResource(R.string.group_post_notice_attachment_none),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("group_post_notice_attachment_name"),
                )
                if (selectedItem != null) {
                    ThemedButton(
                        onClick = {
                            selectedItemId = null
                            fallbackSelectedItem = null
                            validationError = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_post_notice_clear_attachment"),
                    ) {
                        Text(stringResource(R.string.group_post_notice_clear_attachment))
                    }
                }
                ThemedButton(
                    onClick = { pickerExpanded = true },
                    enabled = hasAttachableItems,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_post_notice_pick_attachment"),
                ) {
                    Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.group_post_notice_pick_attachment))
                }
            }
            if (!hasAttachableItems) {
                Text(
                    text = stringResource(R.string.group_post_notice_no_items),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (validationError != null) {
                ThemedInlineStatusText(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_post_notice_error"),
                )
            }
        }
    }

    if (pickerExpanded) {
        attachmentPickerSheet(
            { item ->
                selectedItemId = item.id.toString()
                fallbackSelectedItem = item
                validationError = null
                pickerExpanded = false
            },
            { pickerExpanded = false },
        )
    }

    if (showDiscardConfirm) {
        app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_post_notice_discard_confirm",
            keepEditingTestTag = "group_post_notice_discard_keep_editing",
        )
    }
}

@Composable
internal fun InviteGroupMemberDialog(
    host: ViewerHost,
    group: GroupInfo,
    roles: List<GroupRoleData>,
    onDismiss: () -> Unit,
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    var searchQuery by remember { mutableStateOf("") }
    var selectedInvitee by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var selectedRoleId by remember { mutableStateOf(Messages.NULL_UUID) }
    var roleMenuExpanded by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val inviteFailedMsg = stringResource(R.string.group_invite_failed)
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme

    val candidates = remember(friends, nearby, gridSearch.people, searchQuery) {
        val map = LinkedHashMap<UUID, String>()
        gridSearch.people.forEach { p ->
            val fullName = listOf(p.firstName, p.lastName).filter { it.isNotBlank() }.joinToString(" ")
            if (fullName.isNotBlank()) map[p.agentId] = fullName
        }
        friends.forEach { f ->
            val name = f.name?.ifBlank { null } ?: return@forEach
            map.putIfAbsent(f.id, name)
        }
        nearby.forEach { av ->
            val name = av.name?.ifBlank { null } ?: return@forEach
            map.putIfAbsent(av.id, name)
        }
        val q = searchQuery.trim().lowercase()
        map.entries
            .filter { q.isEmpty() || it.value.lowercase().contains(q) }
            .map { it.key to it.value }
            .take(30)
    }

    val selectedRoleLabel = roles.firstOrNull { it.roleId == selectedRoleId }?.name?.ifBlank { null }
        ?: stringResource(R.string.group_invite_role_everyone)

    ThemedDialog(
        title = stringResource(R.string.group_invite_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                enabled = selectedInvitee != null,
                onClick = {
                    val target = selectedInvitee ?: return@ThemedButton
                    submitError = null
                    val succeeded = try {
                        runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { submitError = it },
                        ) {
                            host.session.inviteGroupMember(
                                groupId = group.id,
                                inviteeId = target.first,
                                roleId = selectedRoleId,
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        submitError = e.toUserFacingError(ctx, fallbackMessage = inviteFailedMsg)
                        false
                    }
                    if (succeeded) {
                        onDismiss()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_invite_send_button"),
            ) { Text(stringResource(R.string.group_invite_send)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_invite_reconnecting_banner")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        submitError = null
                    },
                    label = { Text(stringResource(R.string.group_invite_search_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("group_invite_search_input"),
                )
                ThemedButton(
                    onClick = {
                        if (searchQuery.trim().length >= 2) {
                            submitError = null
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { submitError = it },
                            ) {
                                host.session.searchPeople(searchQuery.trim())
                            }
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.group_invite_search_action))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.group_invite_role_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                Box {
                    ThemedButton(onClick = { roleMenuExpanded = true }, variant = ThemedButtonVariant.OUTLINED) {
                        Text(selectedRoleLabel)
                    }
                    ThemedDropdownMenu(
                        expanded = roleMenuExpanded,
                        onDismissRequest = { roleMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.group_invite_role_everyone)) },
                            onClick = {
                                selectedRoleId = Messages.NULL_UUID
                                roleMenuExpanded = false
                            },
                        )
                        roles.filter { it.roleId != Messages.NULL_UUID }.forEach { role ->
                            ThemedDropdownMenuItem(
                                text = { Text(role.name.ifBlank { role.title }) },
                                onClick = {
                                    selectedRoleId = role.roleId
                                    roleMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.group_invite_candidates_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    candidates.forEach { (id, name) ->
                        val isSelected = selectedInvitee?.first == id
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            shape = MaterialTheme.shapes.small,
                            containerColor = if (isSelected) cs.subtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow,
                            borderColor = if (isSelected) cs.primary else cs.outlineVariant.copy(alpha = 0.5f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_invite_candidate_$id")
                                .audioSelectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedInvitee = id to name
                                        submitError = null
                                    },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_invite_error"),
                )
            }
        }
    }
}

/** Full tabbed resident profile dialog (About, Picks, Classifieds, Notes, IM, Pay L$). */
@Composable
fun ProfileDialog(host: ViewerHost, id: UUID, name: String, onDismiss: () -> Unit) {
    val canContactOther = host.session.selfId != id
    ProfileExtrasDialog(
        host = host,
        id = id,
        name = name,
        loadingLabel = stringResource(R.string.loading_profile),
        onSendIm = if (canContactOther) {
            {
                onDismiss()
                host.imTarget.value = id to name.ifBlank { "—" }
            }
        } else {
            null
        },
        onPayResident = if (canContactOther) {
            {
                onDismiss()
                host.openPaymentModal(PaymentTarget.Resident(id, name.ifBlank { "—" }))
            }
        } else {
            null
        },
        onDismiss = onDismiss,
    )
}

internal fun offerBlockMuteType(offer: PendingOffer): MuteType = when {
    offer is PendingOffer.InventoryOffer && offer.isTaskOffer ->
        if (offer.fromGroup) MuteType.GROUP else MuteType.AGENT

    offer is PendingOffer.GroupInvitation -> MuteType.GROUP

    else -> MuteType.AGENT
}
