package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventorySmartCollection
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.rememberMovableHeaderSlot
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Returns true when [PipBoyInventoryTerminalBody] should dock [PipBoyInventoryThumbTabs] in the
 * bottom thumb zone above `shell_pipboy_bottom_dock`. Returns false whenever the shell renders a
 * start rail ([useStartRail]), the screen is hosted inside a split-cockpit pane ([inSplitPane]),
 * or the host requests inline sub-view tabs ([showInlineTabs]), so sub-view tabs dock cleanly at
 * the top edge alongside the rest of the Pip-Boy UI.
 */
internal fun shouldDockInventoryThumbTabsAtBottom(
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
    showInlineTabs: Boolean = false,
): Boolean = !useStartRail && !inSplitPane && !showInlineTabs

@Composable
internal fun PipBoyInventoryThumbTabs(
    entries: List<SubViewEntry>,
    activeSubId: String,
    inboxCount: Int,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    dockedAtTop: Boolean = false,
) {
    if (entries.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = look.highContrast,
    )
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surface)
            .testTag("inventory_pipboy_thumb_tabs"),
    ) {
        if (!dockedAtTop) {
            ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .selectableGroup()
                .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { entry ->
                val selected = entry.id == activeSubId
                val bringIntoViewRequester = remember { BringIntoViewRequester() }
                var isPlaced by remember { mutableStateOf(false) }
                LaunchedEffect(selected, isPlaced) {
                    if (selected && isPlaced) {
                        try {
                            bringIntoViewRequester.bringIntoView()
                        } catch (_: IllegalStateException) {
                            // Outer scroll parent not yet placed in compact-height viewports.
                        }
                    }
                }
                val label = when (entry.id) {
                    "all" -> stringResource(R.string.inventory_tab_all)
                    "recent" -> stringResource(R.string.inventory_tab_recent)
                    "worn" -> stringResource(R.string.inventory_tab_worn)
                    "inbox" -> stringResource(R.string.inventory_tab_inbox)
                    "marketplace" -> stringResource(R.string.inventory_tab_marketplace)
                    "library" -> stringResource(R.string.inventory_tab_library)
                    else -> entry.label
                }.uppercase(Locale.getDefault())
                val badgeCount = if (entry.id == "inbox") inboxCount else 0
                val tabInteractionSource = remember { MutableInteractionSource() }

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.navIndicatorShape,
                    containerColor = if (selected) cs.primary else Color.Transparent,
                    contentColor = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                    border = look.borderStroke(
                        color = if (selected) cs.primary else contrastTokens.inactiveBorder,
                        width = ruleWidth,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 56.dp, minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                        .onGloballyPositioned { coords ->
                            if (coords.size.width > 0 && coords.size.height > 0) {
                                isPlaced = true
                            }
                        }
                        .bringIntoViewRequester(bringIntoViewRequester)
                        .linkpointBringIntoViewOnFocus()
                        .themedInteractiveState(
                            interactionSource = tabInteractionSource,
                            shape = look.navIndicatorShape,
                        )
                        .audioSelectable(
                            selected = selected,
                            interactionSource = tabInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                            sound = UiInteractionSound.TAB_SWITCH,
                            hapticEffect = HapticEffect.SELECTION_TICK,
                            onClick = { onSelect(entry.id) },
                        )
                        .testTag("inventory_tab_${entry.id}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (selected) {
                                PipBoyTerminalPromptPrefix(
                                    glyph = "> ",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp,
                                    color = contentCs.onPrimary,
                                    testTagValue = "inventory_tab_${entry.id}_pipboy_prompt",
                                )
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 0.8.sp,
                                color = if (selected) contentCs.onPrimary else contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false,
                            )
                        }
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
        if (dockedAtTop) {
            ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)
        }
    }
}

@Composable
internal fun PipBoyInventoryTerminalBody(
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
    onSelectSubView: (String, Boolean) -> Unit = { key, recordHistory ->
        host.inventoryNavigation.selectTab(key, recordHistory = recordHistory)
    },
    onNavigateToLocation: (InventoryNavigationLocation) -> Unit = { target ->
        host.inventoryNavigation.navigateToLocation(target)
        when (target.tab) {
            InventoryTab.LIBRARY -> onLibraryPathChange(target.path)
            InventoryTab.ALL -> onPathChange(target.path)
            else -> Unit
        }
    },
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
    activeSubView: String,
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
    hasStatusBanners: Boolean = false,
    onLeadingHeaderStateChange: (foldedCommandBar: Boolean, foldedTopThumbTabs: Boolean) -> Unit = { _, _ -> },
    quickRecentItems: List<InventoryItem> = emptyList(),
    effectiveActiveSmartCollectionId: String? = null,
    onToggleSmartCollection: (InventorySmartCollection) -> Unit = {},
    onManageSmartCollection: (InventorySmartCollection) -> Unit = {},
    otherPaneTarget: InventoryOtherPaneTarget? = null,
    isTargetForOtherPane: Boolean = false,
    currentFolderDisplayName: String? = null,
    onMoveSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onCopySelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    onLinkSelectionToOtherPane: ((InventoryOtherPaneTarget) -> Unit)? = null,
    showInlineTabs: Boolean = false,
) {
    with(uiState) {
        val inventoryHostContext = LocalInventoryHostContext.current
        val gridProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
        val isOpenSimGrid = gridProfile.platform == GridPlatform.OPENSIM ||
            gridProfile.platform == GridPlatform.LOCAL
        val hideMarketplaceTab = isOpenSimGrid
        val allPipBoySubEntries = remember(host) {
            host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_INVENTORY)
        }
        val pipBoySubEntries = remember(allPipBoySubEntries, hideMarketplaceTab) {
            if (hideMarketplaceTab) {
                allPipBoySubEntries.filterNot { it.id == "marketplace" }
            } else {
                allPipBoySubEntries
            }
        }
        LaunchedEffect(hideMarketplaceTab, activeSubView) {
            if (hideMarketplaceTab && activeSubView == "marketplace") {
                onSelectSubView("all", false)
            }
        }
        val effectiveActiveSubId = if (hideMarketplaceTab && activeSubView == "marketplace") {
            pipBoySubEntries.firstOrNull()?.id ?: "all"
        } else {
            activeSubView
        }
        val pipBoyInboxCount = remember(inv) {
            inv.receivedItemsFolderId()?.let { inv.items[it]?.size ?: 0 } ?: 0
        }
        val liveFocusedTarget = remember(focusedTarget, inv) {
            resolveLiveFocusedTarget(focusedTarget, inv)
        }

        fun wearFolderOutfitFromInspector(folder: InventoryFolder, replace: Boolean) {
            if (!InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy)) {
                return
            }
            val isLibraryFolder = inv.isLibraryFolder(folder.id)
            uiScope.launch {
                val result = host.session.wearOutfitFolderResult(folder.id, replace = replace)
                val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                    val libraryDetail = if (isLibraryFolder) ok.detail?.takeIf { it.isNotBlank() } else null
                    if (libraryDetail != null) {
                        libraryDetail
                    } else if (ok.itemCount > 0) {
                        ctx.resources.getQuantityString(
                            if (replace) {
                                R.plurals.social_info_outfit_wearing_items
                            } else {
                                R.plurals.social_info_outfit_added_items
                            },
                            ok.itemCount,
                            ok.itemCount,
                            folder.name,
                        )
                    } else {
                        ctx.getString(R.string.social_info_outfit_no_wearables, folder.name)
                    }
                }
                InventoryActionLogic.dispatchOutfitActionOutcome(
                    outcome = outcome,
                    onNotice = showOutfitNotice,
                    onError = showOutfitError,
                )
            }
        }

        fun removeFolderOutfitFromInspector(folder: InventoryFolder) {
            if (!InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy)) {
                return
            }
            val removeFailedFallback = ctx.getString(
                R.string.social_info_remove_folder_failed_fallback,
                LocaleFormatters.isolateBidi(folder.name),
            )
            uiScope.launch {
                try {
                    val result = host.session.removeOutfitFolderResult(folder.id)
                    val outcome = InventoryActionLogic.formatOutfitActionOutcome(
                        context = ctx,
                        result = result,
                        fallbackErrorMessage = removeFailedFallback,
                    ) { ok ->
                        ok.detail?.takeIf { it.isNotBlank() }
                            ?: ctx.resources.getQuantityString(
                                R.plurals.social_info_remove_folder_success_fallback,
                                ok.itemCount,
                                ok.itemCount,
                                LocaleFormatters.isolateBidi(folder.name),
                            )
                    }
                    InventoryActionLogic.dispatchOutfitActionOutcome(
                        outcome = outcome,
                        onNotice = showOutfitNotice,
                        onError = showOutfitError,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    showOutfitError(e.toUserFacingError(ctx, fallbackMessage = removeFailedFallback))
                }
            }
        }

        fun openFolderFromTerminal(folder: InventoryFolder) {
            clearActiveSelection()
            if (filterState.tab == InventoryTab.LIBRARY) {
                if (visible.isGlobalSearch) {
                    onLibraryPathChange(inv.navigationPathTo(folder.id))
                    clearSearchAndFilters()
                } else {
                    onLibraryPathChange(libraryPath + folder.id)
                }
            } else if (filterState.tab != InventoryTab.ALL) {
                val targetPath = inv.navigationPathTo(folder.id)
                onNavigateToLocation(
                    InventoryNavigationLocation(tab = InventoryTab.ALL, path = targetPath),
                )
                clearSearchAndFilters()
            } else if (visible.isGlobalSearch) {
                onPathChange(inv.navigationPathTo(folder.id))
                clearSearchAndFilters()
            } else {
                onPathChange(path + folder.id)
            }
        }

        val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val splitSelection = LocalNonWorldSplitSelection.current
        val isSplitHostActive = splitSelection?.isSplitDetailPaneActive == true
        val dockInventoryThumbTabsAtBottom = shouldDockInventoryThumbTabsAtBottom(
            useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
            inSplitPane = LocalInSplitCockpitPane.current,
            showInlineTabs = showInlineTabs,
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("inventory_screen_content"),
        ) {
            val isWidePipBoy = LocalWindowLayoutClass.current.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
            val keypadActive = LocalKeypadMode.current.isKeypadActive
            val scrollChromeInsideList = !isWidePipBoy &&
                filterState.tab != InventoryTab.MARKETPLACE &&
                (maxHeight < INVENTORY_COMPACT_SCROLLABLE_HEADER_MAX_HEIGHT || imeOpen || keypadActive)
            val foldTopThumbTabsIntoList = scrollChromeInsideList &&
                !dockInventoryThumbTabsAtBottom &&
                !imeOpen &&
                pipBoySubEntries.isNotEmpty()
            val isGridMode = uiState.layoutMode == InventoryLayoutMode.GRID
            PreserveScrollTopOnFold(
                folded = scrollChromeInsideList,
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
                onLeadingHeaderStateChange(scrollChromeInsideList, foldTopThumbTabsIntoList)
            }
            LaunchedEffect(imeOpen, isWidePipBoy) {
                if (imeOpen && !isWidePipBoy) {
                    pipBoyInspectorExpanded = false
                }
            }
            LaunchedEffect(selectionState.isMultiSelectMode, isWidePipBoy) {
                if (selectionState.isMultiSelectMode && !isWidePipBoy) {
                    pipBoyInspectorExpanded = false
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (!dockInventoryThumbTabsAtBottom && !imeOpen && !foldTopThumbTabsIntoList) {
                    PipBoyInventoryThumbTabs(
                        entries = pipBoySubEntries,
                        activeSubId = effectiveActiveSubId,
                        inboxCount = pipBoyInboxCount,
                        onSelect = { selectedSubId ->
                            onSelectSubView(selectedSubId, true)
                        },
                        dockedAtTop = true,
                    )
                }
                if (filterState.tab == InventoryTab.MARKETPLACE) {
                    ResponsiveScreenContainer(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        widthPolicy = PanelContentWidthPolicy.READING,
                        maxWidth = PanelContentWidthPolicy.READING.defaultMaxWidth,
                        contentPadding = PaddingValues(),
                    ) {
                        MarketplaceListingsView(host, inv, isConnected, filterQuery, onFilterQueryChange, uiScope, snack)
                    }
                } else {
                    val movableCommandHeader = rememberMovableHeaderSlot(
                        transitionKey = scrollChromeInsideList,
                    ) {
                        if (selectionState.isMultiSelectMode) {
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
                        } else {
                            PipBoyInventoryCommandBar(
                                host = host,
                                inv = inv,
                                crawlProgress = crawlProgress,
                                current = current,
                                currentFolder = currentFolder,
                                activePath = activePath,
                                libraryMissing = libraryMissing,
                                isLibraryTab = isLibraryTab,
                                filterState = filterState,
                                baseFilterState = baseFilterState,
                                selectedAssetTypes = selectedAssetTypes,
                                recentWindow = recentWindow,
                                sortOrder = sortOrder,
                                layoutMode = layoutMode,
                                filterQuery = filterQuery,
                                hasActiveSearch = hasActiveSearch,
                                visible = visible,
                                tabContext = tabContext,
                                folders = folders,
                                items = items,
                                wornWearables = wornWearables,
                                wornAttachmentIds = wornAttachmentIds,
                                totalCount = totalCount,
                                indexedCount = indexedCount,
                                isLoaded = isLoaded,
                                isConnected = isConnected,
                                loading = loading,
                                mutationBusy = mutationBusy,
                                searchExpanded = pipBoySearchExpanded,
                                filtersExpanded = pipBoyFiltersExpanded,
                                folderActionsMenuExpanded = folderActionsMenuExpanded,
                                onToggleSearch = {
                                    if (pipBoySearchExpanded || filterQuery.isNotBlank()) {
                                        if (filterQuery.isNotBlank()) {
                                            onFilterQueryChange("")
                                        }
                                        pipBoySearchExpanded = false
                                    } else {
                                        pipBoySearchExpanded = true
                                    }
                                },
                                onToggleFilters = { pipBoyFiltersExpanded = !pipBoyFiltersExpanded },
                                onToggleSort = {
                                    sortOrder = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                                        InventorySortOrder.NAME_ASC
                                    } else {
                                        InventorySortOrder.NEWEST_FIRST
                                    }
                                },
                                onNavigateBack = {
                                    if (hasActiveSearch) {
                                        clearSearchAndFilters()
                                        pipBoySearchExpanded = false
                                    } else if (isLibraryTab) {
                                        clearActiveSelection()
                                        onLibraryPathChange(libraryPath.dropLast(1))
                                    } else {
                                        clearActiveSelection()
                                        onPathChange(path.dropLast(1))
                                    }
                                },
                                canGoBack = canGoBack,
                                canGoForward = canGoForward,
                                onHistoryBack = onNavigateBack,
                                onHistoryForward = onNavigateForward,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                onFilterQueryChange = {
                                    clearActiveSelection()
                                    onFilterQueryChange(it)
                                },
                                onRecentWindowChange = { window ->
                                    clearActiveSelection()
                                    recentWindow = window
                                },
                                onToggleDemosOnly = {
                                    clearActiveSelection()
                                    val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                                        .toggleDemosOnly()
                                    baseFilterState = next.filterState
                                    selectedAssetTypes = next.selectedAssetTypes
                                },
                                onRequestDemoTrash = { plan -> pendingDemoTrashPlan = plan },
                                onOpenFilterSheet = { showFilterSheet = true },
                                onClearSearchAndFilters = {
                                    clearSearchAndFilters()
                                    pipBoySearchExpanded = false
                                },
                                onFolderActionsMenuExpandedChange = { folderActionsMenuExpanded = it },
                                onEnterMultiSelect = { selectionState = selectionState.enterMultiSelect() },
                                onToggleLayoutMode = {
                                    layoutMode = if (layoutMode == InventoryLayoutMode.GRID) {
                                        InventoryLayoutMode.LIST
                                    } else {
                                        InventoryLayoutMode.GRID
                                    }
                                },
                                onNewFolder = { folderId ->
                                    newFolderName = ""
                                    createFolderParentId = folderId
                                },
                                onOpenCreateMenu = { folderId ->
                                    createMenuStateHolder.value = InventoryCreateMenuState(
                                        folderId = folderId,
                                        initialPage = InventoryCreateMenuPage.ROOT,
                                    )
                                },
                                onNewNotecard = { folderId ->
                                    notecardEditorMode = NotecardEditMode.Create(folderId)
                                },
                                onUploadAsset = { folderId ->
                                    uploadTargetFolderId = folderId
                                    showAssetUpload = true
                                },
                                onCleanupBrokenLinks = {
                                    linkManagerRequest = LinkManagerLaunchRequest(
                                        initialTab = LinkManagerTab.BROKEN_LINKS,
                                        source = null,
                                    )
                                },
                                onEmptyTrash = { confirmEmptyTrash = true },
                                onEmptyLostAndFound = { confirmEmptyLostAndFound = true },
                                onManualRefresh = triggerManualRefresh,
                                onOpenProtectedFolders = { showProtectedFoldersSheet = true },
                                onOpenHygiene = { showInventoryHygieneSheet = true },
                                canOpenNewWindow = inventoryHostContext.canOpenNewWindow,
                                hasMultipleWindows = inventoryHostContext.hasMultipleWindows,
                                onOpenNewWindow = inventoryHostContext.onOpenNewWindow,
                                onCloseAllWindows = inventoryHostContext.onCloseAllWindows,
                            )
                        }
                    }
                    if (!scrollChromeInsideList) {
                        movableCommandHeader()
                    }
                    val focusedEntryId = when (val t = liveFocusedTarget) {
                        is InventoryTarget.Folder -> t.folder.id
                        is InventoryTarget.Item -> t.item.id
                        null -> null
                    }
                    // Keyboard focus can inspect a folder independently of activating it. Do not
                    // navigate, select for bulk operations, or expand the compact dock on focus.
                    val onPipBoyFolderFocus: (InventoryFolder) -> Unit = { folder ->
                        focusedTarget = InventoryTarget.Folder(folder)
                    }
                    val quickRecentsHeaderItems = pipBoyQuickRecentsLeadingHeaderItems(
                        host = host,
                        inv = inv,
                        tab = filterState.tab,
                        isGlobalSearch = visible.isGlobalSearch,
                        quickRecentItems = quickRecentItems,
                        collapsed = recentsStripCollapsed,
                        busy = mutationBusy,
                        onToggleCollapsed = { recentsStripCollapsed = !recentsStripCollapsed },
                        onItemTap = handlePrimaryItemTap,
                    )
                    val topThumbTabsHeader: (@Composable () -> Unit)? = if (foldTopThumbTabsIntoList) {
                        {
                            PipBoyInventoryThumbTabs(
                                entries = pipBoySubEntries,
                                activeSubId = effectiveActiveSubId,
                                inboxCount = pipBoyInboxCount,
                                onSelect = { selectedSubId ->
                                    onSelectSubView(selectedSubId, true)
                                },
                                dockedAtTop = true,
                            )
                        }
                    } else {
                        null
                    }
                    val smartCollectionsHeader: (@Composable () -> Unit)? =
                        if (uiState.smartCollections.isNotEmpty() && !isLibraryTab) {
                            {
                                InventorySmartCollectionsStrip(
                                    presets = uiState.smartCollections,
                                    activePresetId = effectiveActiveSmartCollectionId,
                                    enabled = !uiState.mutationBusy,
                                    horizontalPadding = LocalLinkpointDensity.current.listSpacing,
                                    onTogglePreset = onToggleSmartCollection,
                                    onManagePreset = onManageSmartCollection,
                                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.microSpacing),
                                )
                            }
                        } else {
                            null
                        }
                    val statusBannersHeader: (@Composable () -> Unit)? = if (hasStatusBanners) {
                        {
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
                                    showSearchAndUtility = false,
                                )
                            }
                        }
                    } else {
                        null
                    }
                    val leadingHeaderItems = pipBoyInventoryLeadingHeaderItems(
                        topThumbTabsContent = topThumbTabsHeader,
                        foldedCommandBarContent = if (scrollChromeInsideList) movableCommandHeader else null,
                        smartCollectionsContent = smartCollectionsHeader,
                        statusBannersContent = statusBannersHeader,
                        quickRecentsHeaderItems = quickRecentsHeaderItems,
                    )
                    val onApplySettingsLocallyFromInspector: (InventoryItem) -> Unit = { resolved ->
                        applyPipBoyInventorySettingsLocally(
                            host = host,
                            ctx = ctx,
                            uiScope = uiScope,
                            item = resolved,
                            onNotice = showOutfitNotice,
                        )
                    }
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        var bulkBarHeight by remember { mutableStateOf(0.dp) }
                        val inspectorBudget = computePipBoyCompactInspectorBudget(
                            availableHeight = maxHeight,
                            reservedSiblingHeight = bulkBarHeight,
                        )
                        val showCompactInspectorDock = shouldShowPipBoyCompactInspectorDock(
                            isSplitHostActive = isSplitHostActive,
                            imeOpen = imeOpen,
                            compactHeaderFolded = scrollChromeInsideList,
                            canExpand = inspectorBudget.canExpand,
                        )
                        val effectiveInspectorExpanded = if (isWidePipBoy) {
                            true
                        } else {
                            showCompactInspectorDock && pipBoyInspectorExpanded && !imeOpen && inspectorBudget.canExpand
                        }
                        val onPipBoyItemFocus: (InventoryItem) -> Unit = { tapped ->
                            focusedTarget = InventoryTarget.Item(tapped)
                            if (isSplitHostActive) {
                                handlePrimaryItemTap(tapped)
                            } else if (!isWidePipBoy) {
                                if (!showCompactInspectorDock) {
                                    activeSheetTarget = InventoryTarget.Item(tapped)
                                } else if (!imeOpen) {
                                    pipBoyInspectorExpanded = true
                                }
                            }
                        }
                        MovableTwoPaneLayout(
                            primaryContent = { paneModifier ->
                                Column(modifier = paneModifier) {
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
                                        handlePrimaryItemTap = onPipBoyItemFocus,
                                        focusedEntryId = focusedEntryId,
                                        onFolderFocused = onPipBoyFolderFocus,
                                        leadingHeaderItems = leadingHeaderItems,
                                        otherPaneTarget = otherPaneTarget,
                                        isTargetForOtherPane = isTargetForOtherPane,
                                        currentFolderName = currentFolderDisplayName,
                                        onMoveSelectionToOtherPane = onMoveSelectionToOtherPane,
                                        onCopySelectionToOtherPane = onCopySelectionToOtherPane,
                                        onLinkSelectionToOtherPane = onLinkSelectionToOtherPane,
                                        onBulkActionBarHeightChanged = { bulkBarHeight = it },
                                    )
                                }
                            },
                            secondaryContent = { paneModifier ->
                                PipBoyInventoryInspectorPane(
                                    target = liveFocusedTarget,
                                    inv = inv,
                                    host = host,
                                    wornWearables = wornWearables,
                                    wornAttachmentIds = wornAttachmentIds,
                                    isConnected = isConnected,
                                    isOutfitSwapBusy = isOutfitSwapBusy,
                                    mutationBusy = mutationBusy,
                                    isWidePane = isWidePipBoy,
                                    expanded = effectiveInspectorExpanded,
                                    onToggleExpanded = {
                                        if (!isWidePipBoy) {
                                            pipBoyInspectorExpanded = !pipBoyInspectorExpanded
                                        }
                                    },
                                    onOpenFolder = ::openFolderFromTerminal,
                                    onOpenItem = handlePrimaryItemTap,
                                    onTeleportLandmark = { resolved -> confirmLandmarkTeleport = resolved },
                                    onAttachPicker = { item ->
                                        attachPickerInitialFilter = AttachmentPointFilter.ALL
                                        attachPickerItem = item
                                    },
                                    onAttachConflict = { preview -> pendingAttachConflict = preview },
                                    onWearFolderOutfit = ::wearFolderOutfitFromInspector,
                                    onRemoveFolderOutfit = ::removeFolderOutfitFromInspector,
                                    onOpenMoreSheet = { target -> activeSheetTarget = target },
                                    onOutfitNotice = showOutfitNotice,
                                    onOutfitError = showOutfitError,
                                    isOpenSimGrid = isOpenSimGrid,
                                    onEditGesture = { resolved -> editingGestureItem = resolved },
                                    onApplySettingsLocally = onApplySettingsLocallyFromInspector,
                                    tagEntry = focusedEntryId?.let { itemTags[it] },
                                    modifier = paneModifier,
                                    compactMaxFieldsHeight = inspectorBudget.maxFieldsHeight,
                                )
                            },
                            layoutKey = isWidePipBoy,
                        ) { movableListPane, movableInspectorPane ->
                            if (isWidePipBoy) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    movableListPane(
                                        Modifier
                                            .weight(1.15f)
                                            .fillMaxHeight(),
                                    )
                                    ThemedVerticalDivider(color = rememberPipBoySectionDividerColor())
                                    movableInspectorPane(
                                        Modifier
                                            .weight(0.85f)
                                            .fillMaxHeight(),
                                    )
                                }
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    movableListPane(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxWidth(),
                                    )
                                    if (showCompactInspectorDock) {
                                        movableInspectorPane(
                                            if (effectiveInspectorExpanded) {
                                                Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = inspectorBudget.maxDockHeight)
                                            } else {
                                                Modifier.fillMaxWidth()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (dockInventoryThumbTabsAtBottom && !imeOpen) {
                    PipBoyInventoryThumbTabs(
                        entries = pipBoySubEntries,
                        activeSubId = effectiveActiveSubId,
                        inboxCount = pipBoyInboxCount,
                        onSelect = { selectedSubId ->
                            onSelectSubView(selectedSubId, true)
                        },
                    )
                }
            }
        }
    }
}
