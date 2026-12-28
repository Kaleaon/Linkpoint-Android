package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.PipBoyBracketedLabel
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

internal val PIPBOY_TERMINAL_WIDE_MIN_WIDTH = 600.dp
internal const val PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP = 180f
internal const val PIPBOY_COMPACT_INSPECTOR_CHROME_ESTIMATE_DP = 112f
internal const val PIPBOY_COMPACT_INSPECTOR_MIN_FIELDS_DP = 44f

internal data class PipBoyCompactInspectorBudget(
    val canExpand: Boolean,
    val maxDockHeight: Dp,
    val maxFieldsHeight: Dp,
)

internal fun computePipBoyCompactInspectorBudget(
    availableHeight: Dp,
    reservedSiblingHeight: Dp = 0.dp,
): PipBoyCompactInspectorBudget {
    val maxDockHeight = (
        availableHeight -
            DEFAULT_MIN_PANE_SIZE_DP.dp -
            reservedSiblingHeight.coerceAtLeast(0.dp)
        ).coerceAtLeast(0.dp)
    val remainingForFields = maxDockHeight - PIPBOY_COMPACT_INSPECTOR_CHROME_ESTIMATE_DP.dp
    val canExpand = remainingForFields >= PIPBOY_COMPACT_INSPECTOR_MIN_FIELDS_DP.dp
    val maxFieldsHeight = remainingForFields
        .coerceAtLeast(0.dp)
        .coerceAtMost(PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP.dp)
    return PipBoyCompactInspectorBudget(
        canExpand = canExpand,
        maxDockHeight = maxDockHeight,
        maxFieldsHeight = maxFieldsHeight,
    )
}
internal val PIPBOY_COMMAND_BAR_WIDE_MIN_WIDTH = 680.dp
internal const val PIPBOY_COMMAND_BAR_LARGE_FONT_SCALE = 1.35f

internal fun shouldUseTwoRowPipBoyCommandBar(
    maxWidth: Dp,
    fontScale: Float,
): Boolean = maxWidth < PIPBOY_COMMAND_BAR_WIDE_MIN_WIDTH || fontScale >= PIPBOY_COMMAND_BAR_LARGE_FONT_SCALE

internal fun resolveLiveFocusedTarget(
    focusedTarget: InventoryTarget?,
    inv: InventoryState,
): InventoryTarget? = when (focusedTarget) {
    null -> null
    is InventoryTarget.Folder -> inv.folders[focusedTarget.folder.id]?.let { InventoryTarget.Folder(it) }
    is InventoryTarget.Item -> inv.findItem(focusedTarget.item.id)?.let { InventoryTarget.Item(it) }
}

@Composable
internal fun PipBoyInventoryCommandBar(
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
    onRecentWindowChange: (RecentTimeWindow) -> Unit,
    onToggleDemosOnly: () -> Unit,
    onRequestDemoTrash: (InventoryActionLogic.DemoTrashPlan) -> Unit,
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
    canOpenNewWindow: Boolean = false,
    hasMultipleWindows: Boolean = false,
    onOpenNewWindow: (() -> Unit)? = null,
    onCloseAllWindows: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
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
        visible.isRecentView -> stringResource(R.string.social_info_recent_items)
        visible.isGlobalSearch && filterQuery.isNotBlank() -> stringResource(R.string.social_info_search_results)
        filterState.tab == InventoryTab.WORN -> stringResource(R.string.inventory_section_worn)
        filterState.tab == InventoryTab.INBOX -> stringResource(R.string.inventory_section_received_items)
        filterState.tab == InventoryTab.MARKETPLACE -> stringResource(R.string.inventory_section_marketplace)
        filterState.tab == InventoryTab.LIBRARY -> stringResource(R.string.inventory_section_library)
        else -> stringResource(R.string.social_info_inventory_title)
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
        val baseCount = pluralStringResource(R.plurals.inventory_folder_item_count, totalCount, totalCount)
        val indexedLabel = pluralStringResource(R.plurals.inventory_indexed_count, indexedCount, indexedCount)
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
        val findActive = searchExpanded || filterQuery.isNotBlank()
        val findLabel = stringResource(R.string.inventory_pipboy_cmd_find)
        val sortLabel = stringResource(
            if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                R.string.inventory_pipboy_cmd_sort_newest
            } else {
                R.string.inventory_pipboy_cmd_sort_alpha
            },
        )
        val filterButtonLabel = if (activeFilterCount > 0) {
            stringResource(R.string.inventory_pipboy_cmd_filter_active, activeFilterCount)
        } else {
            stringResource(R.string.inventory_pipboy_cmd_filter)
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
                                contentDescription = stringResource(R.string.inventory_protected_folders_title),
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
                        canOpenNewWindow = canOpenNewWindow,
                        hasMultipleWindows = hasMultipleWindows,
                        onOpenNewWindow = onOpenNewWindow,
                        onCloseAllWindows = onCloseAllWindows,
                    )
                }
            }
        }

        if (searchExpanded || filterQuery.isNotBlank()) {
            ThemedTextField(
                value = filterQuery,
                onValueChange = onFilterQueryChange,
                enabled = !mutationBusy,
                accessibilityLabel = stringResource(R.string.offline_hub_inventory_search_label),
                placeholder = {
                    val allFoldersIndexed = !crawlProgress.isCrawling &&
                        crawlProgress.totalFolders > 0 &&
                        crawlProgress.loadedFolders >= crawlProgress.totalFolders
                    val placeholderRes = if (allFoldersIndexed) {
                        R.string.inventory_search_placeholder
                    } else {
                        R.string.social_info_search_loaded_folders_items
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
                                contentDescription = stringResource(R.string.inventory_share_clear_search_cd),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("inventory_search_input"),
            )
        }

        if (filtersExpanded) {
            val filtersLabel = stringResource(R.string.commerce_grid_search_filters)
            val filtersBadgeAnnouncement = if (activeFilterCount > 0) {
                pluralStringResource(R.plurals.inventory_filters_active_cd, activeFilterCount, activeFilterCount)
            } else {
                filtersLabel
            }
            ThemedFlowActionRow(
                modifier = Modifier
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp)
                    .testTag("inventory_utility_row"),
            ) {
                if (visible.isRecentView) {
                    for (window in RecentTimeWindow.entries) {
                        ThemedChip(
                            selected = recentWindow == window,
                            enabled = !mutationBusy,
                            onClick = { onRecentWindowChange(window) },
                            label = { Text(stringResource(window.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = look.badgeShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_recent_window_${window.name.lowercase()}"),
                        )
                    }
                }
                if (filterState.tab != InventoryTab.LIBRARY) {
                    ThemedChip(
                        selected = filterState.demosOnly,
                        enabled = !mutationBusy,
                        onClick = onToggleDemosOnly,
                        label = { Text(stringResource(R.string.inventory_demo_filter_chip), maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                        ThemedChip(
                            selected = false,
                            enabled = !mutationBusy,
                            onClick = { onRequestDemoTrash(demoTrashPlan) },
                            label = {
                                Text(
                                    text = stringResource(R.string.inventory_demo_trash_action, demoTrashPlan.totalTrashableCount),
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
                    ThemedChip(
                        selected = false,
                        enabled = !mutationBusy,
                        onClick = onClearSearchAndFilters,
                        label = { Text(stringResource(R.string.inventory_multi_select_clear), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(LinkpointIcons.Action.ClearInput, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_filters_clear"),
                    )
                }
            }
        }

        ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.7f))
    }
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
                stringResource(R.string.inventory_share_clear_search_cd)
            } else {
                stringResource(R.string.world_world_up)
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
            contentDescription = stringResource(R.string.inventory_nav_back_cd),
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
                contentDescription = stringResource(R.string.inventory_preview_more_actions),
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
                    text = { Text(stringResource(R.string.inventory_multi_select_toggle)) },
                    leadingIcon = { Icon(Icons.Filled.Checklist, contentDescription = null) },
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
                                R.string.inventory_layout_switch_to_list
                            } else {
                                R.string.inventory_layout_switch_to_grid
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (isGridMode) Icons.AutoMirrored.Filled.ViewList else LinkpointIcons.Nav.TilesGrid,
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
                    text = { Text(stringResource(R.string.social_info_new_folder)) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onNewFolder(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_new_folder"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.inventory_create_menu)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Add, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onOpenCreateMenu(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_create_menu"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.inventory_action_new_notecard)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onNewNotecard(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_new_notecard"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.inventory_action_upload_local_asset)) },
                    leadingIcon = { Icon(LinkpointIcons.System.CloudUpload, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onUploadAsset(actionFolderId)
                    },
                    modifier = Modifier.testTag("inventory_upload_asset"),
                )
                ThemedHorizontalDivider()
                if (!isLibraryTab) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.inventory_protected_folders_title)) },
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
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.inventory_action_cleanup_broken_links)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Unlink, contentDescription = null) },
                    onClick = {
                        onFolderActionsMenuExpandedChange(false)
                        onCleanupBrokenLinks()
                    },
                    modifier = Modifier.testTag("inventory_menu_broken_links"),
                )
            } else if (!isLibraryTab) {
                ThemedHorizontalDivider()
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.inventory_protected_folders_title)) },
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
            }
            if (tabContext.canEmptyLostAndFound) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.social_info_empty_lost_and_found_2)) },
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
                    text = { Text(stringResource(R.string.social_info_empty_trash_2)) },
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
                        text = { Text(stringResource(R.string.inventory_menu_new_window)) },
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
                        text = { Text(stringResource(R.string.inventory_menu_close_all_windows)) },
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
                text = { Text(stringResource(R.string.commerce_linden_payment_modal_refresh)) },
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
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        containerColor = bg,
        contentColor = fg,
        border = border,
        applySurfaceTreatment = false,
        modifier = modifier
            .defaultMinSize(minWidth = PIP_BOY_MIN_TOUCH_TARGET, minHeight = PIP_BOY_MIN_TOUCH_TARGET)
            .audioClickable(
                enabled = enabled,
                role = Role.Button,
                hapticEffect = HapticEffect.CHIP_TAP,
                onClick = onClick,
            )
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

@Composable
internal fun PipBoyInventoryInspectorPane(
    target: InventoryTarget?,
    inv: InventoryState,
    host: ViewerHost,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    mutationBusy: Boolean,
    isWidePane: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenFolder: (InventoryFolder) -> Unit,
    onOpenItem: (InventoryItem) -> Unit,
    onTeleportLandmark: (InventoryItem) -> Unit,
    onAttachPicker: (InventoryItem) -> Unit,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
    onOpenMoreSheet: (InventoryTarget) -> Unit,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    modifier: Modifier = Modifier,
    compactMaxFieldsHeight: Dp = PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP.dp,
    isOpenSimGrid: Boolean = false,
    onEditGesture: (InventoryItem) -> Unit = {},
    onApplySettingsLocally: (InventoryItem) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val ctx = LocalContext.current
    val lp = LocalLinkpoint.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = look.highContrast,
    )
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitSwapBusy) && !mutationBusy

    fun routeOutcome(
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ) {
        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result, fallbackErrorMessage, successMessage)
        InventoryActionLogic.dispatchOutfitActionOutcome(
            outcome = outcome,
            onNotice = onOutfitNotice,
            onError = onOutfitError,
        )
    }

    val containerModifier = modifier
        .background(cs.surface)
        .testTag(if (isWidePane) "inventory_pipboy_inspector_pane" else "inventory_pipboy_inspector_dock")

    Column(modifier = containerModifier) {
        if (!isWidePane) {
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.85f))
            val toggleCd = stringResource(
                if (expanded) {
                    R.string.inventory_pipboy_inspector_collapse_cd
                } else {
                    R.string.inventory_pipboy_inspector_expand_cd
                },
            )
            val headerTitle = target?.name?.uppercase(Locale.getDefault())
                ?: stringResource(R.string.inventory_pipboy_inspector_no_target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .background(cs.surfaceContainerLow)
                    .audioClickable(
                        role = Role.Button,
                        hapticEffect = HapticEffect.CHIP_TAP,
                        onClick = onToggleExpanded,
                    )
                    .testTag("inventory_pipboy_inspector_toggle")
                    .clearAndSetSemantics {
                        contentDescription = "$toggleCd: $headerTitle"
                    }
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Text(
                    text = if (target != null) "> $headerTitle" else headerTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (expanded) "[-]" else "[+]",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.textButtonHorizontalPadding),
            ) {
                Text(
                    text = stringResource(R.string.inventory_pipboy_inspector_heading),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(if (target != null) 0.45f else 1f),
                )
                if (target != null) {
                    Text(
                        text = target.name.uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.55f),
                    )
                }
            }
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.7f))
        }

        if (isWidePane || expanded) {
            if (target == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isWidePane) Modifier.weight(1f) else Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding))
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(R.string.inventory_pipboy_inspector_empty),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                val typeValue: String
                val stateValue: String
                val permsValue: String
                val pathValue: String
                val descValue: String

                when (target) {
                    is InventoryTarget.Folder -> {
                        val folder = target.folder
                        val isUserProtected = inv.isUserProtectedFolder(folder.id)
                        val isSuitcaseFolder = isOpenSimGrid && folder.isSuitcase
                        typeValue = if (isSuitcaseFolder) {
                            "${stringResource(R.string.inventory_pipboy_state_folder)} · ${
                                stringResource(R.string.inventory_suitcase_badge).uppercase(Locale.getDefault())
                            }"
                        } else {
                            stringResource(R.string.inventory_pipboy_state_folder)
                        }
                        val childCount = InventoryActionLogic.directChildren(inv, folder.id).size +
                            (inv.items[folder.id]?.size ?: 0)
                        val countText = pluralStringResource(R.plurals.inventory_folder_item_count, childCount, childCount)
                        val statusTokens = buildList {
                            if (isUserProtected) {
                                add(stringResource(R.string.inventory_protected_folder_lock_cd).uppercase(Locale.getDefault()))
                            }
                            if (isSuitcaseFolder) {
                                add(stringResource(R.string.inventory_suitcase_badge).uppercase(Locale.getDefault()))
                            }
                        }
                        stateValue = if (statusTokens.isEmpty()) {
                            countText
                        } else {
                            "$countText · ${statusTokens.joinToString(" · ")}"
                        }
                        permsValue = if (isUserProtected) {
                            stringResource(R.string.inventory_protected_folder_lock_cd).uppercase(Locale.getDefault())
                        } else {
                            "—"
                        }
                        pathValue = inv.folderBreadcrumb(folder.id).ifBlank { "—" }
                        descValue = if (isSuitcaseFolder) {
                            stringResource(R.string.inventory_suitcase_badge_cd)
                        } else {
                            "—"
                        }
                    }

                    is InventoryTarget.Item -> {
                        val item = target.item
                        val targetId = inv.linkTargetId(item)
                        val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                        val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                        val resolvedWearableType = inv.resolveWearableType(item)
                        val attachPoint = if (isAttached) {
                            host.session.resolveAttachmentPointName(targetId)?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        typeValue = InventoryActionLogic.assetTypeLabel(inv, item, ctx)
                        stateValue = when {
                            wornEntry != null -> stringResource(
                                R.string.inventory_pipboy_state_worn,
                                stringResource(wornEntry.wearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            isAttached && attachPoint != null -> stringResource(
                                R.string.inventory_pipboy_state_attached_point,
                                attachPoint.uppercase(Locale.getDefault()),
                            )

                            isAttached -> stringResource(R.string.inventory_pipboy_state_attached)

                            resolvedWearableType != null -> stringResource(
                                R.string.inventory_pipboy_state_unequipped,
                                stringResource(resolvedWearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            else -> stringResource(R.string.inventory_pipboy_state_stored)
                        }
                        permsValue = if (item.isLink) {
                            stringResource(R.string.inventory_pipboy_state_link)
                        } else {
                            item.permissionSummary().ifBlank { "—" }
                        }
                        pathValue = inv.folderBreadcrumb(item.parentId).ifBlank { "—" }
                        descValue = item.description.trim().ifBlank { "—" }
                    }
                }

                val detailsModifier = if (isWidePane) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                } else {
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = compactMaxFieldsHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                }

                Column(
                    modifier = detailsModifier.testTag("inventory_pipboy_inspector_fields"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_type),
                        value = typeValue,
                        tag = "inventory_pipboy_field_type",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_layer),
                        value = stateValue,
                        valueColor = cs.primary,
                        tag = "inventory_pipboy_field_state",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_perms),
                        value = permsValue,
                        tag = "inventory_pipboy_field_perms",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_path),
                        value = pathValue,
                        tag = "inventory_pipboy_field_path",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(R.string.inventory_pipboy_inspector_field_desc),
                        value = descValue,
                        maxLines = if (isWidePane) 3 else 1,
                        tag = "inventory_pipboy_field_desc",
                    )
                }

                ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)

                val mandatoryBodyPartNotice = if (target is InventoryTarget.Item) {
                    val effType = inv.effectiveAssetType(target.item)
                    val wornEntry = if (
                        effType == InventoryActionLogic.ASSET_CLOTHING ||
                        effType == InventoryActionLogic.ASSET_BODY_PART
                    ) {
                        InventoryActionLogic.findWornWearable(inv, target.item, wornWearables)
                    } else {
                        null
                    }
                    if (wornEntry?.isMandatoryBodyPart == true) {
                        stringResource(R.string.social_info_required_body_part_cannot_be)
                    } else {
                        null
                    }
                } else {
                    null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                        .testTag("inventory_pipboy_inspector_actions"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (target) {
                        is InventoryTarget.Folder -> {
                            PipBoyInspectorActionButton(
                                label = stringResource(R.string.inventory_pipboy_action_open),
                                enabled = !mutationBusy,
                                primary = true,
                                onClick = { onOpenFolder(target.folder) },
                                modifier = Modifier.testTag("inventory_pipboy_action_open"),
                            )
                            if (InventoryActionLogic.canWearFolder(inv, target.folder)) {
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_wear),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, true) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_add),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, false) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(R.string.inventory_pipboy_action_remove),
                                    enabled = canMutateOutfit,
                                    onClick = { onRemoveFolderOutfit(target.folder) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                )
                            }
                        }

                        is InventoryTarget.Item -> {
                            val item = target.item
                            val resolved = inv.resolveItem(item)
                            val targetId = inv.linkTargetId(item)
                            val effectiveType = inv.effectiveAssetType(item)
                            val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                                inv.activeWornItemIds(
                                    wornWearables = wornWearables,
                                    wornAttachmentIds = wornAttachmentIds,
                                )
                            }
                            val caps = remember(inv, target, activeWornItemIds) {
                                InventoryActionLogic.capabilitiesFor(
                                    state = inv,
                                    target = target,
                                    activeWornItemIds = activeWornItemIds,
                                )
                            }
                            when (effectiveType) {
                                InventoryActionLogic.ASSET_CLOTHING,
                                InventoryActionLogic.ASSET_BODY_PART,
                                -> {
                                    val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                                    val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
                                    val takeOffFailedMsg = stringResource(
                                        R.string.inventory_takeoff_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = wornEntry == null,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                routeOutcome(host.session.wearItemResult(item, replace = true)) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.world_drop_wearing_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        if (wt == null || wt.isStackable) {
                                            PipBoyInspectorActionButton(
                                                label = stringResource(R.string.inventory_pipboy_action_add),
                                                enabled = canMutateOutfit,
                                                onClick = {
                                                    val isLibraryItem = inv.isLibraryItem(resolved)
                                                    routeOutcome(host.session.wearItemResult(item, replace = false)) { ok ->
                                                        formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_added_item, item.name)
                                                    }
                                                },
                                                modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                            )
                                        }
                                    }
                                    if (wornEntry != null) {
                                        val canTakeOff = InventoryActionLogic.canTakeOffWearable(
                                            isConnected = isConnected,
                                            isOutfitMutationBusy = isOutfitSwapBusy,
                                            isMandatory = wornEntry.isMandatoryBodyPart,
                                        ) && !mutationBusy
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_remove),
                                            enabled = canTakeOff,
                                            primary = !wornEntry.isMandatoryBodyPart,
                                            stateDescription = mandatoryBodyPartNotice,
                                            onClick = {
                                                routeOutcome(
                                                    host.session.takeOffWearableItemResult(wornEntry.itemId),
                                                    takeOffFailedMsg,
                                                ) {
                                                    ctx.getString(R.string.social_info_remove_from_layer, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_OBJECT,
                                InventoryActionLogic.ASSET_MESH,
                                -> {
                                    val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                                    val attachFailedMsg = stringResource(
                                        R.string.inventory_attach_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = !isAttached,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = false)
                                                routeOutcome(res, attachFailedMsg) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_attached_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_add),
                                            enabled = canMutateOutfit,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = true)
                                                routeOutcome(res, attachFailedMsg) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, R.string.social_info_notice_added_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_attach),
                                            enabled = canMutateOutfit,
                                            onClick = { onAttachPicker(item) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_attach"),
                                        )
                                    }
                                    if (isAttached) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_remove),
                                            enabled = canMutateOutfit,
                                            primary = true,
                                            onClick = {
                                                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                                routeOutcome(host.session.detachInventoryItemResult(targetId, pointName)) {
                                                    ctx.getString(R.string.social_info_detach)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_LANDMARK -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_teleport),
                                            enabled = !mutationBusy,
                                            primary = true,
                                            onClick = { onTeleportLandmark(resolved) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_teleport"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_NOTECARD,
                                InventoryActionLogic.ASSET_TEXTURE,
                                InventoryActionLogic.ASSET_SCRIPT,
                                InventoryActionLogic.ASSET_MATERIAL,
                                InventoryActionLogic.ASSET_SOUND,
                                InventoryActionLogic.ASSET_ANIMATION,
                                InventoryActionLogic.ASSET_LINK_FOLDER,
                                -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(R.string.inventory_pipboy_action_open),
                                            enabled = !mutationBusy,
                                            primary = true,
                                            onClick = { onOpenItem(item) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_open"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_GESTURE -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorGestureActions(
                                            resolved = resolved,
                                            host = host,
                                            ctx = ctx,
                                            mutationBusy = mutationBusy,
                                            onEditGesture = onEditGesture,
                                            onOutfitNotice = onOutfitNotice,
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_SETTINGS -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorSettingsAction(
                                            resolved = resolved,
                                            mutationBusy = mutationBusy,
                                            envLockedByRlva = envLockedByRlva,
                                            onApplySettingsLocally = onApplySettingsLocally,
                                        )
                                    }
                                }

                                else -> Unit
                            }
                        }
                    }

                    PipBoyInspectorActionButton(
                        label = stringResource(R.string.inventory_pipboy_action_more),
                        enabled = !mutationBusy,
                        onClick = { onOpenMoreSheet(target) },
                        modifier = Modifier.testTag("inventory_pipboy_action_more"),
                    )
                }
                mandatoryBodyPartNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointDensity.current.listSpacing, end = LocalLinkpointDensity.current.listSpacing, bottom = LocalLinkpointDensity.current.compactSpacing)
                            .testTag("inventory_pipboy_mandatory_body_part_notice"),
                    )
                }
            }
        }
    }
}

private fun formatPipBoyOutfitDetail(
    context: android.content.Context,
    detail: String?,
    isLibraryItem: Boolean,
    fallbackResId: Int,
    itemName: String,
): String = if (isLibraryItem && !detail.isNullOrBlank()) {
    detail
} else {
    context.getString(fallbackResId, itemName)
}

/**
 * Returns true when [PipBoyInventoryTerminalBody] should dock [PipBoyInventoryThumbTabs] in the
 * bottom thumb zone above `shell_pipboy_bottom_dock`. Returns false whenever the shell renders a
 * start rail ([useStartRail]) or the screen is hosted inside a split-cockpit pane ([inSplitPane]),
 * so sub-view tabs dock cleanly at the top edge alongside the rest of the Pip-Boy UI.
 */
internal fun shouldDockInventoryThumbTabsAtBottom(
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
): Boolean = !useStartRail && !inSplitPane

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
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.8f))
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
                        .audioSelectable(
                            selected = selected,
                            role = Role.Tab,
                            sound = UiInteractionSound.TAB_SWITCH,
                            hapticEffect = HapticEffect.SELECTION_TICK,
                            onClick = { onSelect(entry.id) },
                        )
                        .testTag("inventory_tab_${entry.id}"),
                ) {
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
                                    color = cs.onPrimary,
                                    testTagValue = "inventory_tab_${entry.id}_pipboy_prompt",
                                )
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 0.8.sp,
                                color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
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
            ThemedHorizontalDivider(thickness = ruleWidth, color = cs.primary.copy(alpha = 0.8f))
        }
    }
}

internal class InventoryUiState(
    initialLayoutMode: InventoryLayoutMode,
    private val onPersistLayoutMode: (InventoryLayoutMode) -> Unit,
    initialRecentsStripCollapsed: Boolean,
    private val onPersistRecentsStripCollapsed: (Boolean) -> Unit,
    private val getLastFailedRefreshFolderId: () -> UUID?,
    private val setLastFailedRefreshFolderId: (UUID?) -> Unit,
    private val getNotecardEditorMode: () -> NotecardEditMode?,
    private val setNotecardEditorMode: (NotecardEditMode?) -> Unit,
    private val getLinkManagerRequest: () -> LinkManagerLaunchRequest?,
    private val setLinkManagerRequest: (LinkManagerLaunchRequest?) -> Unit,
    initialSortSystemFoldersToTop: Boolean = true,
    private val onPersistSortSystemFoldersToTop: (Boolean) -> Unit = {},
    initialAlwaysSortFoldersByName: Boolean = true,
    private val onPersistAlwaysSortFoldersByName: (Boolean) -> Unit = {},
    initialEmptyFolderVisibility: EmptyFolderVisibility = EmptyFolderVisibility.DEFAULT,
    private val onPersistEmptyFolderVisibility: (EmptyFolderVisibility) -> Unit = {},
) {
    private var layoutModeState by mutableStateOf(initialLayoutMode)
    var layoutMode: InventoryLayoutMode
        get() = layoutModeState
        set(value) {
            if (layoutModeState != value) {
                layoutModeState = value
                onPersistLayoutMode(value)
            }
        }

    fun applyPackDefaultLayoutMode(defaultMode: InventoryLayoutMode) {
        layoutModeState = defaultMode
    }

    private var recentsStripCollapsedState by mutableStateOf(initialRecentsStripCollapsed)
    var recentsStripCollapsed: Boolean
        get() = recentsStripCollapsedState
        set(value) {
            if (recentsStripCollapsedState != value) {
                recentsStripCollapsedState = value
                onPersistRecentsStripCollapsed(value)
            }
        }

    private var sortSystemFoldersToTopState by mutableStateOf(initialSortSystemFoldersToTop)
    var sortSystemFoldersToTop: Boolean
        get() = sortSystemFoldersToTopState
        set(value) {
            if (sortSystemFoldersToTopState != value) {
                sortSystemFoldersToTopState = value
                onPersistSortSystemFoldersToTop(value)
            }
        }

    private var alwaysSortFoldersByNameState by mutableStateOf(initialAlwaysSortFoldersByName)
    var alwaysSortFoldersByName: Boolean
        get() = alwaysSortFoldersByNameState
        set(value) {
            if (alwaysSortFoldersByNameState != value) {
                alwaysSortFoldersByNameState = value
                onPersistAlwaysSortFoldersByName(value)
            }
        }

    private var emptyFolderVisibilityState by mutableStateOf(initialEmptyFolderVisibility)
    var emptyFolderVisibility: EmptyFolderVisibility
        get() = emptyFolderVisibilityState
        set(value) {
            if (emptyFolderVisibilityState != value) {
                emptyFolderVisibilityState = value
                onPersistEmptyFolderVisibility(value)
            }
        }

    var highlightedEntryId by mutableStateOf<UUID?>(null)
    var pendingScrollTarget by mutableStateOf<FindOriginalResolution.Resolved?>(null)
    var baseFilterState by mutableStateOf(InventoryFilterState())
    var recentWindow by mutableStateOf(RecentTimeWindow.LAST_7D)
    var sortOrder by mutableStateOf(InventorySortOrder.NAME_ASC)
    var selectedAssetTypes by mutableStateOf<Set<Int>>(emptySet())
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var inventoryLoadAttempt by mutableIntStateOf(0)
    var forceRefreshNonce by mutableIntStateOf(0)
    var lastHandledRefreshNonce by mutableIntStateOf(0)
    var canRetryInventoryLoad by mutableStateOf(false)
    var lastFailedRefreshFolderId: UUID?
        get() = getLastFailedRefreshFolderId()
        set(value) = setLastFailedRefreshFolderId(value)
    var mutationBusy by mutableStateOf(false)

    // Organization & item action dialogs / sheets
    var activeSheetTarget by mutableStateOf<InventoryTarget?>(null)
    var changeThumbnailTarget by mutableStateOf<InventoryTarget?>(null)
    var sharingTarget by mutableStateOf<InventoryTarget?>(null)
    var propertiesItem by mutableStateOf<InventoryItem?>(null)
    var propertiesFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    var createFolderParentId by mutableStateOf<UUID?>(null)
    var newFolderName by mutableStateOf("")
    var showBulkCreateFolderDialog by mutableStateOf(false)
    var bulkCreateFolderName by mutableStateOf("")
    var confirmUngroupFolder by mutableStateOf<InventoryFolder?>(null)
    var renamingTarget by mutableStateOf<InventoryTarget?>(null)
    var renameText by mutableStateOf("")
    var movingTarget by mutableStateOf<InventoryTarget?>(null)
    var copyingTarget by mutableStateOf<InventoryItem?>(null)
    var linkingTarget by mutableStateOf<InventoryItem?>(null)
    var confirmPermanentDelete by mutableStateOf<InventoryTarget?>(null)
    var confirmEmptyTrash by mutableStateOf(false)
    var confirmEmptyLostAndFound by mutableStateOf(false)
    var pendingNoCopyRestoreItems by mutableStateOf<List<InventoryItem>?>(null)

    // Primary tap modals: Landmark teleport confirmation & Notecard UTF-8 reader
    var confirmLandmarkTeleport by mutableStateOf<InventoryItem?>(null)
    var readingNotecard by mutableStateOf<InventoryItem?>(null)
    var notecardBody by mutableStateOf<String?>(null)
    var notecardEmbeddedItemsBlock by mutableStateOf<ByteArray?>(null)
    var notecardEmbeddedItemCount by mutableIntStateOf(0)
    var notecardEmbeddedItems by mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    var notecardLoading by mutableStateOf(false)
    var notecardError by mutableStateOf<String?>(null)
    var notecardReloadNonce by mutableIntStateOf(0)
    var editingNotecardItem by mutableStateOf<InventoryItem?>(null)
    var editingNotecardLoading by mutableStateOf(false)
    var editingNotecardError by mutableStateOf<String?>(null)
    var editingNotecardReloadNonce by mutableIntStateOf(0)
    var previewingTexture by mutableStateOf<InventoryItem?>(null)
    var previewingMedia by mutableStateOf<InventoryItem?>(null)
    var editingScript by mutableStateOf<InventoryItem?>(null)
    val editingScriptIsNewState = mutableStateOf(false)
    var editingGestureItem by mutableStateOf<InventoryItem?>(null)
    var creatingGestureFolderId by mutableStateOf<UUID?>(null)
    var editingMaterialItem by mutableStateOf<InventoryItem?>(null)
    var creatingMaterialFolderId by mutableStateOf<UUID?>(null)
    var notecardEditorMode: NotecardEditMode?
        get() = getNotecardEditorMode()
        set(value) = setNotecardEditorMode(value)
    val createMenuStateHolder = mutableStateOf<InventoryCreateMenuState?>(null)
    var addToAoItem by mutableStateOf<InventoryItem?>(null)
    var attachPickerItem by mutableStateOf<InventoryItem?>(null)
    var outfitNotice by mutableStateOf<String?>(null)
    var showAssetUpload by mutableStateOf(false)
    var launchBulkPickerOnOpen by mutableStateOf(false)

    fun showOutfitNotice(message: String) {
        outfitNotice = message
        error = null
    }

    fun showOutfitError(message: String) {
        error = message
        outfitNotice = null
    }
    var uploadTargetFolderId by mutableStateOf<UUID?>(null)
    var folderActionsMenuExpanded by mutableStateOf(false)
    var showFilterSheet by mutableStateOf(false)
    var showProtectedFoldersSheet by mutableStateOf(false)
    var linkManagerRequest: LinkManagerLaunchRequest?
        get() = getLinkManagerRequest()
        set(value) = setLinkManagerRequest(value)
    var confirmApplySettingsParcel by mutableStateOf<InventoryItem?>(null)

    // Multi-select & bulk action state
    var selectionState by mutableStateOf(InventorySelectionState())
    var focusedTarget by mutableStateOf<InventoryTarget?>(null)
    var pipBoySearchExpanded by mutableStateOf(false)
    var pipBoyFiltersExpanded by mutableStateOf(false)
    var pipBoyInspectorExpanded by mutableStateOf(true)
    var bulkProgress by mutableStateOf<Pair<Int, Int>?>(null)
    var bulkActionVerb by mutableStateOf<String?>(null)
    var confirmBulkDelete by mutableStateOf(false)
    var pendingDemoTrashPlan by mutableStateOf<InventoryActionLogic.DemoTrashPlan?>(null)
    var showBulkMovePicker by mutableStateOf(false)
    var showBulkSharePicker by mutableStateOf(false)
    var showBulkPermissionsSheet by mutableStateOf(false)
    var confirmBulkPermanentDelete by mutableStateOf(false)
    var bulkFailureDetails by mutableStateOf<List<String>>(emptyList())
    var asyncVisible by mutableStateOf<InventoryVisibleEntries?>(null)
    var lastAsyncQuery by mutableStateOf("")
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
    quickRecentItems: List<InventoryItem> = emptyList(),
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
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("inventory_screen_content"),
        ) {
            val isWidePipBoy = LocalWindowLayoutClass.current.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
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
                if (!dockInventoryThumbTabsAtBottom) {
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
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        MarketplaceListingsView(host, inv, isConnected, filterQuery, onFilterQueryChange, uiScope, snack)
                    }
                } else {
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
                                if (pipBoySearchExpanded && filterQuery.isNotBlank()) {
                                    onFilterQueryChange("")
                                    pipBoySearchExpanded = false
                                } else {
                                    pipBoySearchExpanded = !pipBoySearchExpanded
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
                            canOpenNewWindow = inventoryHostContext.canOpenNewWindow,
                            hasMultipleWindows = inventoryHostContext.hasMultipleWindows,
                            onOpenNewWindow = inventoryHostContext.onOpenNewWindow,
                            onCloseAllWindows = inventoryHostContext.onCloseAllWindows,
                        )
                    }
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
                    val focusedEntryId = when (val t = liveFocusedTarget) {
                        is InventoryTarget.Folder -> t.folder.id
                        is InventoryTarget.Item -> t.item.id
                        null -> null
                    }
                    val onPipBoyItemFocus: (InventoryItem) -> Unit = { tapped ->
                        focusedTarget = InventoryTarget.Item(tapped)
                        if (isSplitHostActive) {
                            handlePrimaryItemTap(tapped)
                        } else if (!isWidePipBoy && !imeOpen) {
                            pipBoyInspectorExpanded = true
                        }
                    }
                    val leadingHeaderItems = pipBoyQuickRecentsLeadingHeaderItems(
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
                    val onApplySettingsLocallyFromInspector: (InventoryItem) -> Unit = { resolved ->
                        applyPipBoyInventorySettingsLocally(
                            host = host,
                            ctx = ctx,
                            uiScope = uiScope,
                            item = resolved,
                            onNotice = showOutfitNotice,
                        )
                    }
                    if (isWidePipBoy) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1.15f)
                                    .fillMaxHeight(),
                            ) {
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
                                    leadingHeaderItems = leadingHeaderItems,
                                )
                            }
                            ThemedVerticalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                            PipBoyInventoryInspectorPane(
                                target = liveFocusedTarget,
                                inv = inv,
                                host = host,
                                wornWearables = wornWearables,
                                wornAttachmentIds = wornAttachmentIds,
                                isConnected = isConnected,
                                isOutfitSwapBusy = isOutfitSwapBusy,
                                mutationBusy = mutationBusy,
                                isWidePane = true,
                                expanded = true,
                                onToggleExpanded = {},
                                onOpenFolder = ::openFolderFromTerminal,
                                onOpenItem = handlePrimaryItemTap,
                                onTeleportLandmark = { resolved -> confirmLandmarkTeleport = resolved },
                                onAttachPicker = { item -> attachPickerItem = item },
                                onWearFolderOutfit = ::wearFolderOutfitFromInspector,
                                onRemoveFolderOutfit = ::removeFolderOutfitFromInspector,
                                onOpenMoreSheet = { target -> activeSheetTarget = target },
                                onOutfitNotice = showOutfitNotice,
                                onOutfitError = showOutfitError,
                                isOpenSimGrid = isOpenSimGrid,
                                onEditGesture = { resolved -> editingGestureItem = resolved },
                                onApplySettingsLocally = onApplySettingsLocallyFromInspector,
                                modifier = Modifier
                                    .weight(0.85f)
                                    .fillMaxHeight(),
                            )
                        }
                    } else {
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
                            val effectiveInspectorExpanded =
                                pipBoyInspectorExpanded && !imeOpen && inspectorBudget.canExpand
                            Column(Modifier.fillMaxSize()) {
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
                                    leadingHeaderItems = leadingHeaderItems,
                                    onBulkActionBarHeightChanged = { bulkBarHeight = it },
                                )
                                if (!isSplitHostActive) {
                                    PipBoyInventoryInspectorPane(
                                        target = liveFocusedTarget,
                                        inv = inv,
                                        host = host,
                                        wornWearables = wornWearables,
                                        wornAttachmentIds = wornAttachmentIds,
                                        isConnected = isConnected,
                                        isOutfitSwapBusy = isOutfitSwapBusy,
                                        mutationBusy = mutationBusy,
                                        isWidePane = false,
                                        expanded = effectiveInspectorExpanded,
                                        onToggleExpanded = { pipBoyInspectorExpanded = !pipBoyInspectorExpanded },
                                        onOpenFolder = ::openFolderFromTerminal,
                                        onOpenItem = handlePrimaryItemTap,
                                        onTeleportLandmark = { resolved -> confirmLandmarkTeleport = resolved },
                                        onAttachPicker = { item -> attachPickerItem = item },
                                        onWearFolderOutfit = ::wearFolderOutfitFromInspector,
                                        onRemoveFolderOutfit = ::removeFolderOutfitFromInspector,
                                        onOpenMoreSheet = { target -> activeSheetTarget = target },
                                        onOutfitNotice = showOutfitNotice,
                                        onOutfitError = showOutfitError,
                                        isOpenSimGrid = isOpenSimGrid,
                                        onEditGesture = { resolved -> editingGestureItem = resolved },
                                        onApplySettingsLocally = onApplySettingsLocallyFromInspector,
                                        modifier = if (effectiveInspectorExpanded) {
                                            Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = inspectorBudget.maxDockHeight)
                                        } else {
                                            Modifier.fillMaxWidth()
                                        },
                                        compactMaxFieldsHeight = inspectorBudget.maxFieldsHeight,
                                    )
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

@Composable
internal fun InventorySearchInputAndUtilityRow(
    host: ViewerHost,
    uiState: InventoryUiState,
    inv: InventoryState,
    isConnected: Boolean,
    crawlProgress: InventoryCrawlProgress,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    filterState: InventoryFilterState,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    visible: InventoryVisibleEntries,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
) {
    with(uiState) {
        ThemedTextField(
            value = filterQuery,
            onValueChange = {
                clearActiveSelection()
                onFilterQueryChange(it)
            },
            enabled = !mutationBusy,
            accessibilityLabel = stringResource(R.string.offline_hub_inventory_search_label),
            placeholder = {
                val allFoldersIndexed = !crawlProgress.isCrawling &&
                    crawlProgress.totalFolders > 0 &&
                    crawlProgress.loadedFolders >= crawlProgress.totalFolders
                val placeholderRes = if (allFoldersIndexed) {
                    R.string.inventory_search_placeholder
                } else {
                    R.string.social_info_search_loaded_folders_items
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
                        onClick = { clearSearchAndFilters() },
                        enabled = !mutationBusy,
                    ) {
                        Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(R.string.inventory_share_clear_search_cd))
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                .worldTextInputFocus(host.worldInput)
                .testTag("inventory_search_input"),
        )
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
        )
    }
}

@Composable
internal fun InventoryUtilityChipRow(
    uiState: InventoryUiState,
    inv: InventoryState,
    isConnected: Boolean,
    filterState: InventoryFilterState,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    visible: InventoryVisibleEntries,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp,
) {
    with(uiState) {
        // Compact utility row: Time window chips (in Recent mode) + Sort toggle + badged Filters + Clear
        val chipFilterSelection = remember(filterState, selectedAssetTypes) {
            InventoryChipFilterSelection(filterState = filterState, selectedAssetTypes = selectedAssetTypes)
        }
        val activeFilterCount = chipFilterSelection.activeFilterCount
        val filtersLabel = stringResource(R.string.commerce_grid_search_filters)
        val filtersBadgeAnnouncement = if (activeFilterCount > 0) {
            pluralStringResource(R.plurals.inventory_filters_active_cd, activeFilterCount, activeFilterCount)
        } else {
            filtersLabel
        }
        ThemedFlowActionRow(
            modifier = Modifier
                .padding(horizontal = horizontalPadding, vertical = 2.dp)
                .testTag("inventory_utility_row"),
        ) {
            if (visible.isRecentView) {
                for (window in RecentTimeWindow.entries) {
                    val selected = recentWindow == window
                    ThemedChip(
                        selected = selected,
                        enabled = !mutationBusy,
                        onClick = {
                            clearActiveSelection()
                            recentWindow = window
                        },
                        label = { Text(stringResource(window.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        shape = LocalLinkpointLook.current.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_recent_window_${window.name.lowercase()}"),
                    )
                }
            }
            ThemedChip(
                selected = sortOrder == InventorySortOrder.NEWEST_FIRST,
                enabled = !mutationBusy,
                onClick = {
                    sortOrder = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                        InventorySortOrder.NAME_ASC
                    } else {
                        InventorySortOrder.NEWEST_FIRST
                    }
                },
                label = {
                    Text(
                        text = stringResource(
                            if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                                R.string.social_info_inventory_sort_newest
                            } else {
                                R.string.social_info_inventory_sort_alpha
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (sortOrder == InventorySortOrder.NEWEST_FIRST) {
                            LinkpointIcons.Nav.ArrowDownward
                        } else {
                            Icons.Filled.SortByAlpha
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = LocalLinkpointLook.current.badgeShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_sort_toggle"),
            )
            if (filterState.tab != InventoryTab.LIBRARY) {
                ThemedChip(
                    selected = filterState.demosOnly,
                    enabled = !mutationBusy,
                    onClick = {
                        clearActiveSelection()
                        val next = InventoryChipFilterSelection(baseFilterState, selectedAssetTypes)
                            .toggleDemosOnly()
                        baseFilterState = next.filterState
                        selectedAssetTypes = next.selectedAssetTypes
                    },
                    label = { Text(stringResource(R.string.inventory_demo_filter_chip), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = if (filterState.demosOnly) {
                        {
                            Icon(
                                imageVector = LinkpointIcons.Status.Confirm,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                    shape = LocalLinkpointLook.current.badgeShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_demo_filter_chip"),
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
                    ThemedChip(
                        selected = false,
                        enabled = !mutationBusy,
                        onClick = { pendingDemoTrashPlan = demoTrashPlan },
                        label = {
                            Text(
                                text = stringResource(R.string.inventory_demo_trash_action, demoTrashPlan.totalTrashableCount),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        shape = LocalLinkpointLook.current.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_demo_trash_action"),
                    )
                }
            }
            ThemedChip(
                selected = activeFilterCount > 0,
                enabled = !mutationBusy,
                onClick = { showFilterSheet = true },
                label = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.SlidersHorizontal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = LocalLinkpointLook.current.badgeShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = filtersBadgeAnnouncement
                    }
                    .testTag("inventory_filters_button"),
            )
            if (activeFilterCount > 0) {
                ThemedChip(
                    selected = false,
                    enabled = !mutationBusy,
                    onClick = { clearSearchAndFilters() },
                    label = { Text(stringResource(R.string.inventory_multi_select_clear), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    shape = LocalLinkpointLook.current.badgeShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_filters_clear"),
                )
            }
        }
    }
}

@Composable
internal fun PipBoyFolderRow(
    folder: InventoryFolder,
    parentPath: String?,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    isPipBoyInverted: Boolean,
    busy: Boolean,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
    isUserProtected: Boolean = false,
    showSuitcaseBadge: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = LocalLinkpointLook.current.highContrast,
    )
    val fgColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurface
    val secondaryColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurfaceVariant
    val accentColor = if (isPipBoyInverted) cs.onPrimary else cs.primary
    val folderIcon = if (showSuitcaseBadge) {
        LinkpointIcons.Inventory.FolderFavorites
    } else {
        LinkpointIcons.Inventory.Folder
    }
    SafeListItem(
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = folder.name,
                    color = fgColor,
                    fontWeight = if (isPipBoyInverted) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showSuitcaseBadge) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = if (isPipBoyInverted) {
                            cs.onPrimary.copy(alpha = 0.18f)
                        } else {
                            cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
                        },
                        borderColor = if (isPipBoyInverted) cs.onPrimary else contrastTokens.badgeBorder,
                        modifier = Modifier.testTag("inventory_suitcase_badge_${folder.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = density.compactSpacing,
                                vertical = 2.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.Package,
                                contentDescription = stringResource(R.string.inventory_suitcase_badge_cd),
                                tint = accentColor,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.inventory_suitcase_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        supportingContent = if (parentPath != null) {
            {
                Text(
                    text = parentPath,
                    color = secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                PipBoyTerminalPromptPrefix(
                    glyph = if (isPipBoyInverted) ">" else " ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    testTagValue = if (isPipBoyInverted) "inventory_pipboy_cursor" else null,
                )
                if (isMultiSelectMode) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
                Icon(
                    imageVector = folderIcon,
                    contentDescription = stringResource(R.string.notecard_asset_type_folder),
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        trailingContent = if (isMultiSelectMode) {
            if (isUserProtected) {
                {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = stringResource(R.string.inventory_protected_folder_lock_cd),
                        tint = accentColor,
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("inventory_folder_protected_icon_${folder.id}"),
                    )
                }
            } else {
                null
            }
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    if (isUserProtected) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = stringResource(R.string.inventory_protected_folder_lock_cd),
                            tint = accentColor,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag("inventory_folder_protected_icon_${folder.id}"),
                        )
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(R.string.social_info_folder_actions),
                        entityName = folder.name,
                        enabled = !busy,
                        tint = fgColor,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = if (isPipBoyInverted) cs.primary else Color.Transparent,
        contentColor = fgColor,
        verticalPadding = 4.dp,
        minHeight = PIP_BOY_MIN_TOUCH_TARGET,
        modifier = modifier,
    )
}

@Composable
internal fun PipBoyItemRow(
    item: InventoryItem,
    subtitle: String,
    leadingIcon: ImageVector?,
    isWorn: Boolean,
    isAttached: Boolean,
    hasWornWearable: Boolean,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    isPipBoyInverted: Boolean,
    busy: Boolean,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = LocalLinkpointLook.current.highContrast,
    )
    val fgColor = if (isPipBoyInverted) cs.onPrimary else cs.onSurface
    val secondaryColor = when {
        isPipBoyInverted -> cs.onPrimary
        isWorn -> cs.primary
        else -> cs.onSurfaceVariant
    }
    SafeListItem(
        headlineContent = {
            Text(
                text = item.name,
                color = fgColor,
                fontWeight = if (isPipBoyInverted) FontWeight.Bold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                text = subtitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = secondaryColor,
            )
        },
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                PipBoyTerminalPromptPrefix(
                    glyph = if (isPipBoyInverted) ">" else " ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fgColor,
                    testTagValue = if (isPipBoyInverted) "inventory_pipboy_cursor" else null,
                )
                if (isMultiSelectMode) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
                if (leadingIcon != null) {
                    Icon(
                        leadingIcon,
                        contentDescription = null,
                        tint = secondaryColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        trailingContent = if (isMultiSelectMode) {
            null
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (isAttached && !hasWornWearable) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = LocalLinkpointLook.current.badgeShape,
                            containerColor = if (isPipBoyInverted) cs.onPrimary.copy(alpha = 0.18f) else cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f),
                            borderColor = if (isPipBoyInverted) cs.onPrimary else contrastTokens.badgeBorder,
                            modifier = Modifier.testTag("inventory_item_attached_badge"),
                        ) {
                            Text(
                                text = stringResource(R.string.social_info_attached_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPipBoyInverted) cs.onPrimary else cs.primary,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                            )
                        }
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(R.string.social_info_item_actions),
                        entityName = item.name,
                        enabled = !busy,
                        tint = fgColor,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = if (isPipBoyInverted) cs.primary else Color.Transparent,
        contentColor = fgColor,
        verticalPadding = 4.dp,
        minHeight = PIP_BOY_MIN_TOUCH_TARGET,
        modifier = modifier,
    )
}
