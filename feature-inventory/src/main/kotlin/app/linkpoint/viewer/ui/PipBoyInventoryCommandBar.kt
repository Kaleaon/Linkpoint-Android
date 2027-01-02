package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.openShoppingWishlist
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.PipBoyBracketedLabel
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToggleChip
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

val PIPBOY_COMMAND_BAR_WIDE_MIN_WIDTH = 680.dp

const val PIPBOY_COMMAND_BAR_LARGE_FONT_SCALE = 1.35f

fun shouldUseTwoRowPipBoyCommandBar(
    maxWidth: Dp,
    fontScale: Float,
): Boolean = maxWidth < PIPBOY_COMMAND_BAR_WIDE_MIN_WIDTH || fontScale >= PIPBOY_COMMAND_BAR_LARGE_FONT_SCALE

@Composable
private fun PipBoyRecentTimeWindowRadioGroup(
    recentWindow: RecentTimeWindow,
    enabled: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onRecentWindowChange: (RecentTimeWindow) -> Unit,
) {
    ThemedRadioChipGroup(
        fillMaxWidth = false,
        modifier = Modifier.testTag("inventory_recent_window_group"),
    ) {
        for (window in RecentTimeWindow.entries) {
            RadioChip(
                selected = recentWindow == window,
                enabled = enabled,
                onClick = { onRecentWindowChange(window) },
                label = { Text(stringResource(window.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                shape = shape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_recent_window_${window.name.lowercase()}"),
            )
        }
    }
}

@Composable
fun PipBoyInventoryCommandBar(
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
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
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
    canGoBack: Boolean = false,
    canGoForward: Boolean = false,
    onHistoryBack: () -> Unit = {},
    onHistoryForward: () -> Unit = {},
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onFilterQueryChange: (String) -> Unit,
    onSearchScopeChange: (InventorySearchScope) -> Unit = {},
    onRecentWindowChange: (RecentTimeWindow) -> Unit,
    onToggleDemosOnly: () -> Unit,
    onRequestDemoTrash: (InventoryActionLogic.DemoTrashPlan) -> Unit,
    onOpenWishlist: () -> Unit = { host.openShoppingWishlist() },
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
    onOpenProtectedFolders: () -> Unit = {},
    onOpenHygiene: () -> Unit = {},
    canOpenNewWindow: Boolean = false,
    hasMultipleWindows: Boolean = false,
    onOpenNewWindow: (() -> Unit)? = null,
    onCloseAllWindows: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, look.highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = look.highContrast,
        )
    }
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
        visible.isRecentView -> stringResource(ViewerResourceBridge.stringResByName("social_info_recent_items", "Recent Items"))
        visible.isGlobalSearch && filterQuery.isNotBlank() -> stringResource(ViewerResourceBridge.stringResByName("social_info_search_results", "Search Results"))
        filterState.tab == InventoryTab.WORN -> stringResource(ViewerResourceBridge.stringResByName("inventory_section_worn", "Currently Worn"))
        filterState.tab == InventoryTab.INBOX -> stringResource(ViewerResourceBridge.stringResByName("inventory_section_received_items", "Received Items"))
        filterState.tab == InventoryTab.MARKETPLACE -> stringResource(ViewerResourceBridge.stringResByName("inventory_section_marketplace", "Marketplace Listings"))
        filterState.tab == InventoryTab.LIBRARY -> stringResource(ViewerResourceBridge.stringResByName("inventory_section_library", "Library"))
        else -> stringResource(ViewerResourceBridge.stringResByName("social_info_inventory_title", "Inventory"))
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
        val baseCount = pluralStringResource(ViewerResourceBridge.pluralResByName("inventory_folder_item_count", "%1\$d item", "%1\$d items"), totalCount, totalCount)
        val indexedLabel = pluralStringResource(ViewerResourceBridge.pluralResByName("inventory_indexed_count", "%1\$d item indexed", "%1\$d items indexed"), indexedCount, indexedCount)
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
        val findActive = searchExpanded || filterQuery.isNotBlank() || filterState.searchScope != InventorySearchScope.ALL
        val findLabel = stringResource(FeatureInventoryR.string.inventory_pipboy_cmd_find)
        val sortLabel = stringResource(
            if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                FeatureInventoryR.string.inventory_pipboy_cmd_sort_newest
            } else {
                ViewerResourceBridge.stringResByName("inventory_pipboy_cmd_sort_alpha", "A-Z")
            },
        )
        val filterButtonLabel = if (activeFilterCount > 0) {
            stringResource(FeatureInventoryR.string.inventory_pipboy_cmd_filter_active, activeFilterCount)
        } else {
            stringResource(FeatureInventoryR.string.inventory_pipboy_cmd_filter)
        }
        val filterActive = filtersExpanded || activeFilterCount > 0

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inventory_pipboy_command_bar"),
        ) {
            val fontScale = currentEffectiveFontScale()
            val useTwoRows = shouldUseTwoRowPipBoyCommandBar(
                maxWidth = maxWidth,
                fontScale = fontScale,
            )

            if (useTwoRows) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        if (canNavigateBack) {
                            PipBoyCommandBackButton(
                                hasActiveSearch = hasActiveSearch,
                                enabled = !mutationBusy,
                                onClick = onNavigateBack,
                            )
                        }
                        PipBoyBreadcrumbRow(
                            displayPath = displayPath,
                            countBadge = countBadge,
                            countAnnouncement = countAnnouncement,
                            canNavigateBack = canNavigateBack,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState())
                                .testTag("inventory_pipboy_command_actions"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            PipBoyCommandActionButtons(
                                findLabel = findLabel,
                                findActive = findActive,
                                sortLabel = sortLabel,
                                sortActive = sortOrder == InventorySortOrder.NEWEST_FIRST,
                                filterLabel = filterButtonLabel,
                                filterActive = filterActive,
                                enabled = !mutationBusy,
                                onToggleSearch = onToggleSearch,
                                onToggleSort = onToggleSort,
                                onToggleFilters = onToggleFilters,
                                bringIntoViewOnFocus = true,
                            )
                            PipBoyHistoryAndUndoActions(
                                isLibraryTab = isLibraryTab,
                                isConnected = isConnected,
                                mutationBusy = mutationBusy,
                                canGoBack = canGoBack,
                                canGoForward = canGoForward,
                                onHistoryBack = onHistoryBack,
                                onHistoryForward = onHistoryForward,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                bringIntoViewOnFocus = true,
                            )
                        }
                        PipBoyFolderActionsOverflowMenu(
                            isLibraryTab = isLibraryTab,
                            layoutMode = layoutMode,
                            tabContext = tabContext,
                            folders = folders,
                            items = items,
                            loading = loading,
                            mutationBusy = mutationBusy,
                            folderActionsMenuExpanded = folderActionsMenuExpanded,
                            onFolderActionsMenuExpandedChange = onFolderActionsMenuExpandedChange,
                            onEnterMultiSelect = onEnterMultiSelect,
                            onToggleLayoutMode = onToggleLayoutMode,
                            onNewFolder = onNewFolder,
                            onOpenCreateMenu = onOpenCreateMenu,
                            onNewNotecard = onNewNotecard,
                            onUploadAsset = onUploadAsset,
                            onCleanupBrokenLinks = onCleanupBrokenLinks,
                            onEmptyTrash = onEmptyTrash,
                            onEmptyLostAndFound = onEmptyLostAndFound,
                            onManualRefresh = onManualRefresh,
                            onOpenProtectedFolders = onOpenProtectedFolders,
                            onOpenHygiene = onOpenHygiene,
                            canOpenNewWindow = canOpenNewWindow,
                            hasMultipleWindows = hasMultipleWindows,
                            onOpenNewWindow = onOpenNewWindow,
                            onCloseAllWindows = onCloseAllWindows,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (canNavigateBack) {
                        PipBoyCommandBackButton(
                            hasActiveSearch = hasActiveSearch,
                            enabled = !mutationBusy,
                            onClick = onNavigateBack,
                        )
                    }
                    PipBoyBreadcrumbRow(
                        displayPath = displayPath,
                        countBadge = countBadge,
                        countAnnouncement = countAnnouncement,
                        canNavigateBack = canNavigateBack,
                        modifier = Modifier.weight(1f),
                    )
                    PipBoyHistoryAndUndoActions(
                        isLibraryTab = isLibraryTab,
                        isConnected = isConnected,
                        mutationBusy = mutationBusy,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                        onHistoryBack = onHistoryBack,
                        onHistoryForward = onHistoryForward,
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onUndo = onUndo,
                        onRedo = onRedo,
                    )
                    PipBoyCommandActionButtons(
                        findLabel = findLabel,
                        findActive = findActive,
                        sortLabel = sortLabel,
                        sortActive = sortOrder == InventorySortOrder.NEWEST_FIRST,
                        filterLabel = filterButtonLabel,
                        filterActive = filterActive,
                        enabled = !mutationBusy,
                        onToggleSearch = onToggleSearch,
                        onToggleSort = onToggleSort,
                        onToggleFilters = onToggleFilters,
                    )
                    if (!isLibraryTab) {
                        ThemedIconButton(
                            onClick = onOpenProtectedFolders,
                            enabled = !mutationBusy,
                            modifier = Modifier
                                .defaultMinSize(
                                    minWidth = PIP_BOY_MIN_TOUCH_TARGET,
                                    minHeight = PIP_BOY_MIN_TOUCH_TARGET,
                                )
                                .testTag("inventory_protected_folders_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.PermissionsShield,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_protected_folders_title", "Protected Folders")),
                                tint = cs.primary,
                            )
                        }
                    }
                    PipBoyFolderActionsOverflowMenu(
                        isLibraryTab = isLibraryTab,
                        layoutMode = layoutMode,
                        tabContext = tabContext,
                        folders = folders,
                        items = items,
                        loading = loading,
                        mutationBusy = mutationBusy,
                        folderActionsMenuExpanded = folderActionsMenuExpanded,
                        onFolderActionsMenuExpandedChange = onFolderActionsMenuExpandedChange,
                        onEnterMultiSelect = onEnterMultiSelect,
                        onToggleLayoutMode = onToggleLayoutMode,
                        onNewFolder = onNewFolder,
                        onOpenCreateMenu = onOpenCreateMenu,
                        onNewNotecard = onNewNotecard,
                        onUploadAsset = onUploadAsset,
                        onCleanupBrokenLinks = onCleanupBrokenLinks,
                        onEmptyTrash = onEmptyTrash,
                        onEmptyLostAndFound = onEmptyLostAndFound,
                        onManualRefresh = onManualRefresh,
                        onOpenProtectedFolders = onOpenProtectedFolders,
                        onOpenHygiene = onOpenHygiene,
                        canOpenNewWindow = canOpenNewWindow,
                        hasMultipleWindows = hasMultipleWindows,
                        onOpenNewWindow = onOpenNewWindow,
                        onCloseAllWindows = onCloseAllWindows,
                    )
                }
            }
        }

        if (findActive) {
            PipBoyExpandedSearchSection(
                host = host,
                crawlProgress = crawlProgress,
                filterQuery = filterQuery,
                selectedScope = filterState.searchScope,
                mutationBusy = mutationBusy,
                onFilterQueryChange = onFilterQueryChange,
                onSearchScopeChange = onSearchScopeChange,
                onClearSearchAndFilters = onClearSearchAndFilters,
            )
        }

        if (filtersExpanded) {
            val filtersLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_filters", "Filters"))
            val filtersBadgeAnnouncement = if (activeFilterCount > 0) {
                pluralStringResource(ViewerResourceBridge.pluralResByName("inventory_filters_active_cd", "Filters, %1\$d active", "Filters, %1\$d active"), activeFilterCount, activeFilterCount)
            } else {
                filtersLabel
            }
            ThemedFlowActionRow(
                modifier = Modifier
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp)
                    .testTag("inventory_utility_row"),
            ) {
                if (visible.isRecentView) {
                    PipBoyRecentTimeWindowRadioGroup(
                        recentWindow = recentWindow,
                        enabled = !mutationBusy,
                        shape = look.badgeShape,
                        onRecentWindowChange = onRecentWindowChange,
                    )
                }
                if (filterState.tab != InventoryTab.LIBRARY) {
                    ThemedToggleChip(
                        checked = filterState.demosOnly,
                        enabled = !mutationBusy,
                        onClick = onToggleDemosOnly,
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_demo_filter_chip", "Demos")), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (filterState.demosOnly) {
                            { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_demo_filter_chip"),
                    )
                    ThemedActionChip(
                        enabled = !mutationBusy,
                        onClick = onOpenWishlist,
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("commerce_wishlist_chip", "Wishlist")), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(LinkpointIcons.World.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_demo_wishlist_chip"),
                    )
                }
                if (InventoryActionLogic.shouldShowBulkDemoTrashAction(filterState, isConnected)) {
                    val demoTrashPlan = remember(inv, visible.folders, visible.items, wornWearables, wornAttachmentIds) {
                        val visibleTargets = buildList<InventoryTarget>(visible.folders.size + visible.items.size) {
                            visible.folders.forEach { add(InventoryTarget.Folder(it)) }
                            visible.items.forEach { add(InventoryTarget.Item(it)) }
                        }
                        InventoryActionLogic.planBulkDemoTrash(
                            state = inv,
                            targets = visibleTargets,
                            activeWornItemIds = inv.activeWornItemIds(
                                wornWearables = wornWearables,
                                wornAttachmentIds = wornAttachmentIds,
                            ),
                        )
                    }
                    if (!demoTrashPlan.isEmpty) {
                        ThemedActionChip(
                            enabled = !mutationBusy,
                            onClick = { onRequestDemoTrash(demoTrashPlan) },
                            label = {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("inventory_demo_trash_action", "Trash demos (%1\$d)"), demoTrashPlan.totalTrashableCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = { Icon(LinkpointIcons.Action.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp)) },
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
                            Text(text = filtersLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (activeFilterCount > 0) {
                                LinkpointBadge(
                                    count = activeFilterCount,
                                    contentDescription = filtersBadgeAnnouncement,
                                    tag = "inventory_filters_badge",
                                )
                            }
                        }
                    },
                    leadingIcon = { Icon(LinkpointIcons.System.SlidersHorizontal, contentDescription = null, modifier = Modifier.size(16.dp)) },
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
                    ThemedActionChip(
                        enabled = !mutationBusy,
                        onClick = onClearSearchAndFilters,
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_multi_select_clear", "Clear")), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(LinkpointIcons.Action.ClearInput, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filters_clear"),
                    )
                }
            }
        }

        ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)
    }
}

@Composable
private fun PipBoyExpandedSearchSection(
    host: ViewerHost,
    crawlProgress: InventoryCrawlProgress,
    filterQuery: String,
    selectedScope: InventorySearchScope,
    mutationBusy: Boolean,
    onFilterQueryChange: (String) -> Unit,
    onSearchScopeChange: (InventorySearchScope) -> Unit,
    onClearSearchAndFilters: () -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    ThemedTextField(
        value = filterQuery,
        onValueChange = onFilterQueryChange,
        enabled = !mutationBusy,
        accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("offline_hub_inventory_search_label", "Search inventory")),
        placeholder = {
            val allFoldersIndexed = !crawlProgress.isCrawling &&
                crawlProgress.totalFolders > 0 &&
                crawlProgress.loadedFolders >= crawlProgress.totalFolders
            val placeholderRes = if (allFoldersIndexed) {
                ViewerResourceBridge.stringResByName("inventory_search_placeholder", "Search all inventory…")
            } else {
                ViewerResourceBridge.stringResByName("social_info_search_loaded_folders_items", "Search loaded folders & items…")
            }
            Text(
                text = stringResource(placeholderRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
        trailingIcon = {
            if (filterQuery.isNotEmpty()) {
                ThemedIconButton(
                    onClick = onClearSearchAndFilters,
                    enabled = !mutationBusy,
                ) {
                    Icon(
                        LinkpointIcons.Action.ClearInput,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_share_clear_search_cd", "Clear search")),
                    )
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                keyboardController?.hide()
                focusManager.clearFocus()
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .worldTextInputFocus(host.worldInput)
            .testTag("inventory_search_input"),
    )
    InventorySearchScopeChipStrip(
        selectedScope = selectedScope,
        enabled = !mutationBusy,
        onSelectScope = onSearchScopeChange,
    )
}

@Composable
private fun PipBoyCommandBackButton(
    hasActiveSearch: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("inventory_pipboy_back"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.Back,
            contentDescription = if (hasActiveSearch) {
                stringResource(ViewerResourceBridge.stringResByName("inventory_share_clear_search_cd", "Clear search"))
            } else {
                stringResource(ViewerResourceBridge.stringResByName("world_world_up", "Up"))
            },
            tint = cs.primary,
        )
    }
}

@Composable
private fun PipBoyBreadcrumbRow(
    displayPath: String,
    countBadge: String,
    countAnnouncement: String,
    canNavigateBack: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .padding(start = if (canNavigateBack) 0.dp else LocalLinkpointDensity.current.compactSpacing, end = 2.dp)
            .testTag("inventory_pipboy_breadcrumb")
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "$displayPath, $countAnnouncement"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

@Composable
private fun PipBoyCommandActionButtons(
    findLabel: String,
    findActive: Boolean,
    sortLabel: String,
    sortActive: Boolean,
    filterLabel: String,
    filterActive: Boolean,
    enabled: Boolean,
    onToggleSearch: () -> Unit,
    onToggleSort: () -> Unit,
    onToggleFilters: () -> Unit,
    bringIntoViewOnFocus: Boolean = false,
) {
    PipBoyCommandButton(
        label = findLabel,
        active = findActive,
        enabled = enabled,
        onClick = onToggleSearch,
        modifier = Modifier
            .linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus)
            .testTag("inventory_pipboy_find_toggle"),
    )
    PipBoyCommandButton(
        label = sortLabel,
        active = sortActive,
        enabled = enabled,
        onClick = onToggleSort,
        modifier = Modifier
            .linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus)
            .testTag("inventory_sort_toggle"),
    )
    PipBoyCommandButton(
        label = filterLabel,
        active = filterActive,
        enabled = enabled,
        onClick = onToggleFilters,
        modifier = Modifier
            .linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus)
            .testTag("inventory_pipboy_filter_toggle"),
    )
}

@Composable
private fun PipBoyHistoryAndUndoActions(
    isLibraryTab: Boolean,
    isConnected: Boolean,
    mutationBusy: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onHistoryBack: () -> Unit,
    onHistoryForward: () -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    bringIntoViewOnFocus: Boolean = false,
) {
    ThemedIconButton(
        onClick = onHistoryBack,
        enabled = !mutationBusy && canGoBack,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus)
            .testTag("inventory_nav_back"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.ChevronLeft,
            contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_nav_back_cd", "Back")),
        )
    }
    ThemedIconButton(
        onClick = onHistoryForward,
        enabled = !mutationBusy && canGoForward,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus)
            .testTag("inventory_nav_forward"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.ChevronRight,
            contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_nav_forward_cd", "Forward")),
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
            modifier = Modifier.linkpointBringIntoViewOnFocus(enabled = bringIntoViewOnFocus),
        )
    }
}

@Composable
private fun PipBoyFolderActionsOverflowMenu(
    isLibraryTab: Boolean,
    layoutMode: InventoryLayoutMode,
    tabContext: InventoryTabFolderContext,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    loading: Boolean,
    mutationBusy: Boolean,
    folderActionsMenuExpanded: Boolean,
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
    onOpenProtectedFolders: () -> Unit = {},
    onOpenHygiene: () -> Unit = {},
    canOpenNewWindow: Boolean = false,
    hasMultipleWindows: Boolean = false,
    onOpenNewWindow: (() -> Unit)? = null,
    onCloseAllWindows: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Box {
        ThemedIconButton(
            onClick = { onFolderActionsMenuExpandedChange(true) },
            enabled = !mutationBusy,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("inventory_folder_actions_menu"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_preview_more_actions", "More actions")),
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
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_multi_select_toggle", "Select items"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Checklist, contentDescription = null) },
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
                                ViewerResourceBridge.stringResByName("inventory_layout_switch_to_list", "Switch to list view")
                            } else {
                                ViewerResourceBridge.stringResByName("inventory_layout_switch_to_grid", "Switch to grid view")
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (isGridMode) LinkpointIcons.Layout.ViewList else LinkpointIcons.Nav.TilesGrid,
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
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_new_folder", "New Folder"))) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onNewFolder(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_new_folder"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_create_menu", "Create"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onOpenCreateMenu(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_create_menu"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_new_notecard", "New Notecard"))) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.NoteAdd, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onNewNotecard(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_new_notecard"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_upload_local_asset", "Upload local asset"))) },
                    leadingIcon = { Icon(LinkpointIcons.System.CloudUpload, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onUploadAsset(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_upload_asset"),
                )
            }
            if (!isLibraryTab) {
                ThemedHorizontalDivider()
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_protected_folders_title", "Protected Folders"))) },
                    leadingIcon = { Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null) },
                    enabled = !mutationBusy,
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onOpenProtectedFolders()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                        .testTag("inventory_menu_protected_folders"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_hygiene_menu_item", "Inventory Hygiene…"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ClearCache, contentDescription = null) },
                    enabled = !mutationBusy,
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onOpenHygiene()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                        .testTag("inventory_menu_hygiene"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_cleanup_broken_links", "Clean Up Broken Links…"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
                    enabled = !mutationBusy,
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onCleanupBrokenLinks()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                        .testTag("inventory_menu_broken_links"),
                )
            }
            if (tabContext.canEmptyLostAndFound) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_empty_lost_and_found_2", "Empty Lost and Found"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ClearList, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onEmptyLostAndFound()
                    },
                    modifier = Modifier.testTag("inventory_empty_lost_and_found"),
                )
            }
            if (tabContext.canEmptyTrash) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_empty_trash_2", "Empty Trash"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ClearList, contentDescription = null) },
                    enabled = tabContext.trashDescendantCount > 0 && !mutationBusy,
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onEmptyTrash()
                    },
                    modifier = Modifier.testTag("inventory_pipboy_menu_empty_trash"),
                )
            }
            if (onOpenNewWindow != null || onCloseAllWindows != null) {
                ThemedHorizontalDivider()
                onOpenNewWindow?.let { openNewWindow ->
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_menu_new_window", "New Inventory Window"))) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                        enabled = !mutationBusy && canOpenNewWindow,
                        onClick = {
                            onFolderActionsMenuExpandedChange(false)
                            openNewWindow()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                            .testTag("inventory_menu_new_window"),
                    )
                }
                onCloseAllWindows?.let { closeAllWindows ->
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_menu_close_all_windows", "Close All Inventory Windows"))) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Close, contentDescription = null) },
                        enabled = !mutationBusy && hasMultipleWindows,
                        onClick = {
                            onFolderActionsMenuExpandedChange(false)
                            closeAllWindows()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                            .testTag("inventory_menu_close_all_windows"),
                    )
                }
            }
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("commerce_linden_payment_modal_refresh", "Refresh"))) },
                leadingIcon = { Icon(LinkpointIcons.Action.Refresh, contentDescription = null) },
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

@Composable
private fun PipBoyCommandButton(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = look.highContrast,
    )
    val bg = if (active) cs.primary else Color.Transparent
    val fg = if (active) cs.onPrimary else cs.primary
    val border = look.borderStroke(
        color = if (active) cs.primary else contrastTokens.inactiveBorder,
        width = look.panelBorder?.width ?: 1.dp,
    )
    ThemedSurface(
        onClick = onClick,
        enabled = enabled,
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        containerColor = bg,
        contentColor = fg,
        border = border,
        applySurfaceTreatment = false,
        modifier = modifier
            .defaultMinSize(minWidth = PIP_BOY_MIN_TOUCH_TARGET, minHeight = PIP_BOY_MIN_TOUCH_TARGET)
            .semantics { role = Role.Button }
            .padding(vertical = LocalLinkpointDensity.current.microSpacing)
            .themedEnabledState(enabled),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            contentAlignment = Alignment.Center,
        ) {
            PipBoyBracketedLabel(
                label = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
}
