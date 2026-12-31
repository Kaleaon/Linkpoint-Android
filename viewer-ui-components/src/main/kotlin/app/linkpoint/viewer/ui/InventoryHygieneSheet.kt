package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkReplacementBatch
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DemoHygieneEntry
import app.linkpoint.viewer.data.DuplicateAssetCopy
import app.linkpoint.viewer.data.DuplicateAssetGroup
import app.linkpoint.viewer.data.EmptyFolderEntry
import app.linkpoint.viewer.data.FolderBloatEntry
import app.linkpoint.viewer.data.InventoryHygieneReport
import app.linkpoint.viewer.data.InventoryHygieneScanner
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class InventoryHygieneTab(
    @param:StringRes val labelRes: Int,
    val testTag: String,
) {
    DUPLICATES(ViewerResourceBridge.stringResByName("inventory_hygiene_tab_duplicates", "Duplicates"), "inventory_hygiene_tab_duplicates"),
    EMPTY_FOLDERS(ViewerResourceBridge.stringResByName("inventory_hygiene_tab_empty", "Empty"), "inventory_hygiene_tab_empty"),
    FOLDER_BLOAT(ViewerResourceBridge.stringResByName("inventory_hygiene_tab_bloat", "Bloat"), "inventory_hygiene_tab_bloat"),
    BROKEN_LINKS(ViewerResourceBridge.stringResByName("inventory_hygiene_tab_broken", "Broken"), "inventory_hygiene_tab_broken"),
    DEMOS(ViewerResourceBridge.stringResByName("inventory_hygiene_tab_demos", "Demos"), "inventory_hygiene_tab_demos"),
}

private val HygieneUuidSetSaver = listSaver<Set<UUID>, String>(
    save = { set -> set.map(UUID::toString) },
    restore = { saved ->
        saved.mapNotNullTo(LinkedHashSet()) { raw ->
            runCatching { UUID.fromString(raw) }.getOrNull()
        }
    },
)

data class DuplicateLinkRetargetBatch(
    val links: List<InventoryItem>,
    val replacementTarget: InventoryItem,
)

private sealed interface PendingHygieneAction {
    data class TrashDuplicates(
        val itemIds: List<UUID>,
        val retargetBatches: List<DuplicateLinkRetargetBatch>,
    ) : PendingHygieneAction {
        val totalRetargetableLinks: Int
            get() = retargetBatches.sumOf { it.links.size }
    }

    data class TrashEmptyFolders(
        val folderIds: List<UUID>,
        val displayCount: Int,
    ) : PendingHygieneAction

    data class DeleteBrokenLinks(
        val links: List<InventoryItem>,
    ) : PendingHygieneAction

    data class TrashDemos(
        val plan: InventoryActionLogic.DemoTrashPlan,
    ) : PendingHygieneAction
}

/**
 * Unified whole-inventory hygiene bottom sheet surfacing duplicate assets, nested empty folders,
 * folder bloat rankings, broken links, and leftover demos in a single guided workflow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryHygieneSheet(
    host: ViewerHost,
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    isConnected: Boolean,
    isMutationBusy: Boolean,
    onJumpToFolder: (InventoryFolder) -> Unit,
    onJumpToItem: (InventoryItem) -> Unit,
    onTrashTargetsWithUndo: (folderIds: List<UUID>, itemIds: List<UUID>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
        inv.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }

    var findingsCount by remember { mutableIntStateOf(0) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.inventory_hygiene_title),
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "inventory_hygiene_close_btn",
        closeContentDescription = stringResource(ViewerResourceBridge.stringResByName("action_close", "Close")),
        headerActions = {
            HygieneFindingsBadge(findingsCount = findingsCount)
        },
        scrollableBody = false,
        compactBodyHeaderReserve = 180.dp,
        compactHeightScrollAdaptive = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("inventory_hygiene_sheet"),
    ) {
        InventoryHygieneSheetContent(
            inv = inv,
            crawlProgress = crawlProgress,
            activeWornItemIds = activeWornItemIds,
            isConnected = isConnected,
            isMutationBusy = isMutationBusy,
            onScanRemainingFolders = {
                host.session.startInventoryCrawl(essentialOnly = false, includeLibrary = true)
            },
            onJumpToFolder = { folder ->
                onDismiss()
                onJumpToFolder(folder)
            },
            onJumpToItem = { item ->
                onDismiss()
                onJumpToItem(item)
            },
            onTrashTargetsWithUndo = onTrashTargetsWithUndo,
            onReplaceLinkBatches = { batches ->
                host.session.replaceInventoryLinkBatchesAsync(batches = batches)
            },
            onDeleteLinks = { links ->
                host.session.deleteInventoryLinksAsync(links = links)
            },
            onDismiss = onDismiss,
            onFindingsCountChange = { findingsCount = it },
            showFindingsBadgeInStatusStrip = false,
            applyHorizontalPadding = false,
        )
    }
}

@Composable
fun InventoryHygieneSheetContent(
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    activeWornItemIds: Set<UUID>,
    isConnected: Boolean,
    isMutationBusy: Boolean,
    onScanRemainingFolders: () -> Unit,
    onJumpToFolder: (InventoryFolder) -> Unit,
    onJumpToItem: (InventoryItem) -> Unit,
    onTrashTargetsWithUndo: (folderIds: List<UUID>, itemIds: List<UUID>) -> Unit,
    onReplaceLinkBatches: suspend (batches: List<LinkReplacementBatch>) -> LinkBulkOperationResult,
    onDeleteLinks: suspend (links: List<InventoryItem>) -> LinkBulkOperationResult,
    onDismiss: () -> Unit = {},
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onFindingsCountChange: (Int) -> Unit = {},
    showFindingsBadgeInStatusStrip: Boolean = true,
    applyHorizontalPadding: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val density = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()

    val isCrawlComplete = remember(inv, crawlProgress) {
        InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
    }

    var activeTab by rememberSaveable { mutableStateOf(InventoryHygieneTab.DUPLICATES) }
    var report by remember { mutableStateOf<InventoryHygieneReport?>(null) }
    var isScanning by remember { mutableStateOf(true) }
    var isExecutingAction by remember { mutableStateOf(false) }
    var actionStatusMessage by remember { mutableStateOf<String?>(null) }
    var actionStatusIsError by remember { mutableStateOf(false) }

    var selectedDuplicateIds by rememberSaveable(stateSaver = HygieneUuidSetSaver) {
        mutableStateOf<Set<UUID>>(emptySet())
    }
    var initializedDuplicateGroupAssets by rememberSaveable(stateSaver = HygieneUuidSetSaver) {
        mutableStateOf<Set<UUID>>(emptySet())
    }
    var selectedEmptyFolderIds by rememberSaveable(stateSaver = HygieneUuidSetSaver) {
        mutableStateOf<Set<UUID>>(emptySet())
    }
    var initializedEmptyFolders by rememberSaveable { mutableStateOf(false) }
    var selectedBrokenLinkIds by rememberSaveable(stateSaver = HygieneUuidSetSaver) {
        mutableStateOf<Set<UUID>>(emptySet())
    }
    var selectedDemoIds by rememberSaveable(stateSaver = HygieneUuidSetSaver) {
        mutableStateOf<Set<UUID>>(emptySet())
    }

    var pendingAction by remember { mutableStateOf<PendingHygieneAction?>(null) }
    var retargetLinksOnTrash by remember { mutableStateOf(true) }

    // Off-main-thread scan; automatically cancels stale scans when InventoryState updates.
    LaunchedEffect(inv, isCrawlComplete, activeWornItemIds) {
        isScanning = true
        val scanned = withContext(scanDispatcher) {
            InventoryHygieneScanner.scan(
                state = inv,
                isCrawlComplete = isCrawlComplete,
                activeWornItemIds = activeWornItemIds,
                isDemoItem = { state, item -> InventoryActionLogic.isDemoItem(state, item) },
                isDemoFolder = InventoryActionLogic::isDemoFolder,
            )
        }
        report = scanned
        onFindingsCountChange(scanned.totalFindingsCount)
        isScanning = false

        // Sync selectable IDs with the latest report, auto-selecting default surplus for newly seen groups.
        val nextDupSelection = LinkedHashSet(selectedDuplicateIds)
        val nextSeenAssets = LinkedHashSet(initializedDuplicateGroupAssets)
        for (group in scanned.duplicateGroups) {
            val isNewGroup = nextSeenAssets.add(group.assetId)
            if (isNewGroup) {
                for (copy in group.copies) {
                    if (!copy.isLockedFromTrash && copy.isAutoSelectedForTrash) {
                        val _ = nextDupSelection.add(copy.item.id)
                    }
                }
            }
        }
        selectedDuplicateIds = sanitizeDuplicateSelection(scanned.duplicateGroups, nextDupSelection)
        initializedDuplicateGroupAssets = nextSeenAssets

        val validEmptyIds = scanned.emptyFolders.mapTo(LinkedHashSet()) { it.folder.id }
        if (!initializedEmptyFolders && validEmptyIds.isNotEmpty()) {
            selectedEmptyFolderIds = validEmptyIds
            initializedEmptyFolders = true
        } else {
            selectedEmptyFolderIds = selectedEmptyFolderIds.intersect(validEmptyIds)
        }

        val validBrokenIds = scanned.brokenLinks
            .filter { it.isDeletableInBulk }
            .mapTo(LinkedHashSet()) { it.linkItem.id }
        selectedBrokenLinkIds = selectedBrokenLinkIds.intersect(validBrokenIds)

        val validDemoIds = scanned.demoEntries
            .filterNot { it.isLockedFromTrash }
            .mapTo(LinkedHashSet()) { it.id }
        selectedDemoIds = selectedDemoIds.intersect(validDemoIds)
    }

    val currentReport = report
    val isBusy = isMutationBusy || isExecutingAction
    val actionFailedText = stringResource(UiComponentsR.string.inventory_hygiene_action_failed)
    val showActionFooter = currentReport != null &&
        activeTab != InventoryHygieneTab.FOLDER_BLOAT &&
        (activeTab != InventoryHygieneTab.EMPTY_FOLDERS || currentReport.isCrawlComplete)

    val findingsCount = currentReport?.totalFindingsCount ?: 0
    val tabOptions = InventoryHygieneTab.entries.map { tab ->
        ThemedSegmentedOption(
            value = tab,
            label = stringResource(tab.labelRes),
            testTag = tab.testTag,
        )
    }

    val renderActionFooter: @Composable () -> Unit = {
        if (currentReport != null && showActionFooter) {
            ThemedHorizontalDivider(
                modifier = Modifier.padding(top = density.compactSpacing),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = density.listSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                when (activeTab) {
                    InventoryHygieneTab.DUPLICATES -> {
                        val selectedCount = selectedDuplicateIds.size
                        ThemedButton(
                            onClick = {
                                val safeSelectedIds = filterDuplicateSelectionWithSurvivingCopies(
                                    groups = currentReport.duplicateGroups,
                                    selectedIds = selectedDuplicateIds,
                                )
                                if (safeSelectedIds.isEmpty()) return@ThemedButton
                                val chosenIds = safeSelectedIds.toList()
                                val retargetBatches = buildDuplicateRetargetBatches(
                                    inv = inv,
                                    groups = currentReport.duplicateGroups,
                                    selectedIds = safeSelectedIds,
                                )
                                retargetLinksOnTrash = retargetBatches.isNotEmpty()
                                pendingAction = PendingHygieneAction.TrashDuplicates(
                                    itemIds = chosenIds,
                                    retargetBatches = retargetBatches,
                                )
                            },
                            enabled = isConnected && !isBusy && selectedCount > 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_hygiene_trash_duplicates_btn"),
                        ) {
                            Text(
                                text = pluralStringResource(
                                    UiComponentsR.plurals.inventory_hygiene_move_copies_to_trash,
                                    selectedCount,
                                    selectedCount,
                                ),
                            )
                        }
                        Text(
                            text = stringResource(UiComponentsR.string.inventory_hygiene_reversible_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    InventoryHygieneTab.EMPTY_FOLDERS -> {
                        val selectedCount = selectedEmptyFolderIds.size
                        ThemedButton(
                            onClick = {
                                val roots = InventoryHygieneScanner.deduplicateFolderRoots(
                                    state = inv,
                                    folderIds = selectedEmptyFolderIds,
                                )
                                pendingAction = PendingHygieneAction.TrashEmptyFolders(
                                    folderIds = roots,
                                    displayCount = selectedCount,
                                )
                            },
                            enabled = isConnected && !isBusy && selectedCount > 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_hygiene_trash_empty_btn"),
                        ) {
                            Text(
                                text = pluralStringResource(
                                    UiComponentsR.plurals.inventory_hygiene_move_folders_to_trash,
                                    selectedCount,
                                    selectedCount,
                                ),
                            )
                        }
                        Text(
                            text = stringResource(UiComponentsR.string.inventory_hygiene_reversible_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    InventoryHygieneTab.BROKEN_LINKS -> {
                        val selectedLinks = remember(currentReport.brokenLinks, selectedBrokenLinkIds) {
                            currentReport.brokenLinks
                                .filter { it.isDeletableInBulk && it.linkItem.id in selectedBrokenLinkIds }
                                .map { it.linkItem }
                        }
                        val selectedCount = selectedLinks.size
                        ThemedButton(
                            onClick = {
                                pendingAction = PendingHygieneAction.DeleteBrokenLinks(selectedLinks)
                            },
                            enabled = isConnected && !isBusy && selectedCount > 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_hygiene_delete_broken_btn"),
                        ) {
                            Text(
                                text = pluralStringResource(
                                    UiComponentsR.plurals.inventory_hygiene_delete_broken_links,
                                    selectedCount,
                                    selectedCount,
                                ),
                            )
                        }
                        Text(
                            text = stringResource(UiComponentsR.string.inventory_hygiene_broken_links_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }

                    InventoryHygieneTab.DEMOS -> {
                        val selectedCount = selectedDemoIds.size
                        ThemedButton(
                            onClick = {
                                val targets = currentReport.demoEntries
                                    .filter { it.id in selectedDemoIds && !it.isLockedFromTrash }
                                    .mapNotNull { entry ->
                                        val folder = entry.folder
                                        val item = entry.item
                                        when {
                                            entry.isFolder && folder != null -> InventoryTarget.Folder(folder)
                                            !entry.isFolder && item != null -> InventoryTarget.Item(item)
                                            else -> null
                                        }
                                    }
                                val plan = InventoryActionLogic.planBulkDemoTrash(
                                    state = inv,
                                    targets = targets,
                                    activeWornItemIds = activeWornItemIds,
                                )
                                if (plan.totalTrashableCount > 0) {
                                    pendingAction = PendingHygieneAction.TrashDemos(plan)
                                }
                            },
                            enabled = isConnected && !isBusy && selectedCount > 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_hygiene_trash_demos_btn"),
                        ) {
                            Text(
                                text = pluralStringResource(
                                    UiComponentsR.plurals.inventory_hygiene_move_demos_to_trash,
                                    selectedCount,
                                    selectedCount,
                                ),
                            )
                        }
                        Text(
                            text = stringResource(UiComponentsR.string.inventory_hygiene_reversible_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    InventoryHygieneTab.FOLDER_BLOAT -> Unit
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val isCompactHeight = unifiedScroll || (constraints.hasBoundedHeight && maxHeight < COMPACT_HEIGHT_MIN_DP.dp)
        val embedChromeInList = isCompactHeight && currentReport != null

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (applyHorizontalPadding) {
                        Modifier.padding(horizontal = density.sectionSpacing)
                    } else {
                        Modifier
                    },
                )
                .testTag("inventory_hygiene_content"),
        ) {
            // Horizontal segmented tab strip
            ThemedSegmentedSelector(
                options = tabOptions,
                selectedValue = activeTab,
                onSelect = { activeTab = it },
                role = Role.Tab,
                scrollable = true,
                minTouchTargetHeight = 48.dp,
                rowTestTag = "inventory_hygiene_tab_row",
                sound = UiInteractionSound.TAB_SWITCH,
                modifier = Modifier.padding(bottom = density.listSpacing),
            )

            if (!embedChromeInList) {
                // Crawl status / notice strip
                HygieneCrawlStatusBanner(
                    isCrawlComplete = isCrawlComplete,
                    isCrawling = crawlProgress.isCrawling,
                    loadedFolders = currentReport?.loadedPersonalFolderCount ?: crawlProgress.loadedFolders,
                    totalFolders = currentReport?.totalPersonalFolderCount ?: crawlProgress.totalFolders,
                    isConnected = isConnected,
                    onScanRemainingFolders = onScanRemainingFolders,
                    findingsCount = if (showFindingsBadgeInStatusStrip) findingsCount else null,
                )

                actionStatusMessage?.let { statusMsg ->
                    ThemedInlineStatusBanner(
                        message = statusMsg,
                        tone = if (actionStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                        icon = if (actionStatusIsError) {
                            LinkpointIcons.Status.BadgeAlert
                        } else {
                            LinkpointIcons.Status.CheckCircle
                        },
                        modifier = Modifier
                            .padding(bottom = density.compactSpacing)
                            .testTag("inventory_hygiene_status_notice"),
                    )
                }
            }

            // Main scrollable content area
            if (isScanning && currentReport == null) {
                Box(
                    modifier = (if (unifiedScroll) Modifier else Modifier.weight(1f, fill = true))
                        .fillMaxWidth()
                        .padding(vertical = density.sectionSpacing),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.linkpointPoliteStatus(mergeDescendants = true),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CrystalLoader(
                            modifier = Modifier.size(20.dp),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                        Text(
                            text = stringResource(UiComponentsR.string.inventory_hygiene_scanning),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            } else if (currentReport != null) {
                LazyColumn(
                    modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f, fill = true))
                        .fillMaxWidth()
                        .testTag("inventory_hygiene_list"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                ) {
                    if (embedChromeInList) {
                        item(key = "hygiene_crawl_banner") {
                            HygieneCrawlStatusBanner(
                                isCrawlComplete = isCrawlComplete,
                                isCrawling = crawlProgress.isCrawling,
                                loadedFolders = currentReport.loadedPersonalFolderCount,
                                totalFolders = currentReport.totalPersonalFolderCount,
                                isConnected = isConnected,
                                onScanRemainingFolders = onScanRemainingFolders,
                                findingsCount = if (showFindingsBadgeInStatusStrip) findingsCount else null,
                            )
                        }
                        actionStatusMessage?.let { statusMsg ->
                            item(key = "hygiene_status_notice") {
                                ThemedInlineStatusBanner(
                                    message = statusMsg,
                                    tone = if (actionStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                                    icon = if (actionStatusIsError) {
                                        LinkpointIcons.Status.BadgeAlert
                                    } else {
                                        LinkpointIcons.Status.CheckCircle
                                    },
                                    modifier = Modifier
                                        .padding(bottom = density.compactSpacing)
                                        .testTag("inventory_hygiene_status_notice"),
                                )
                            }
                        }
                    }

                    when (activeTab) {
                        InventoryHygieneTab.DUPLICATES -> {
                            if (currentReport.duplicateGroups.isEmpty()) {
                                item(key = "dup_empty") {
                                    HygieneEmptyState(
                                        message = stringResource(UiComponentsR.string.inventory_hygiene_duplicates_empty),
                                        testTag = "inventory_hygiene_duplicates_empty",
                                    )
                                }
                            } else {
                                items(
                                    items = currentReport.duplicateGroups,
                                    key = { it.assetId.toString() },
                                ) { group ->
                                    DuplicateAssetGroupCard(
                                        group = group,
                                        selectedIds = selectedDuplicateIds,
                                        onToggleCopy = { itemId ->
                                            selectedDuplicateIds = if (itemId in selectedDuplicateIds) {
                                                selectedDuplicateIds - itemId
                                            } else {
                                                val remainingUnselected = group.copies.count { copy ->
                                                    copy.item.id != itemId && copy.item.id !in selectedDuplicateIds
                                                }
                                                if (remainingUnselected > 0) {
                                                    selectedDuplicateIds + itemId
                                                } else {
                                                    selectedDuplicateIds
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        InventoryHygieneTab.EMPTY_FOLDERS -> {
                            if (!currentReport.isCrawlComplete) {
                                item(key = "empty_blocked") {
                                    HygieneCrawlBlockedCard(
                                        isConnected = isConnected,
                                        isCrawling = crawlProgress.isCrawling,
                                        onScanRemainingFolders = onScanRemainingFolders,
                                    )
                                }
                            } else if (currentReport.emptyFolders.isEmpty()) {
                                item(key = "empty_none") {
                                    HygieneEmptyState(
                                        message = stringResource(UiComponentsR.string.inventory_hygiene_empty_folders_none),
                                        testTag = "inventory_hygiene_empty_folders_none",
                                    )
                                }
                            } else {
                                items(
                                    items = currentReport.emptyFolders,
                                    key = { it.folder.id.toString() },
                                ) { entry ->
                                    EmptyFolderHygieneRow(
                                        entry = entry,
                                        selected = entry.folder.id in selectedEmptyFolderIds,
                                        onToggle = {
                                            selectedEmptyFolderIds = if (entry.folder.id in selectedEmptyFolderIds) {
                                                selectedEmptyFolderIds - entry.folder.id
                                            } else {
                                                selectedEmptyFolderIds + entry.folder.id
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        InventoryHygieneTab.FOLDER_BLOAT -> {
                            if (currentReport.bloatFolders.isEmpty()) {
                                item(key = "bloat_empty") {
                                    HygieneEmptyState(
                                        message = stringResource(UiComponentsR.string.inventory_hygiene_bloat_empty),
                                        testTag = "inventory_hygiene_bloat_empty",
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = currentReport.bloatFolders,
                                    key = { _, entry -> entry.folder.id.toString() },
                                ) { index, entry ->
                                    FolderBloatRow(
                                        rank = index + 1,
                                        entry = entry,
                                        onClick = { onJumpToFolder(entry.folder) },
                                    )
                                }
                            }
                        }

                        InventoryHygieneTab.BROKEN_LINKS -> {
                            if (currentReport.brokenLinks.isEmpty()) {
                                item(key = "broken_empty") {
                                    HygieneEmptyState(
                                        message = stringResource(UiComponentsR.string.inventory_hygiene_broken_empty),
                                        testTag = "inventory_hygiene_broken_empty",
                                    )
                                }
                            } else {
                                items(
                                    items = currentReport.brokenLinks,
                                    key = { it.linkItem.id.toString() },
                                ) { entry ->
                                    BrokenLinkHygieneRow(
                                        entry = entry,
                                        selected = entry.linkItem.id in selectedBrokenLinkIds,
                                        onToggle = {
                                            if (entry.isDeletableInBulk) {
                                                val id = entry.linkItem.id
                                                selectedBrokenLinkIds = if (id in selectedBrokenLinkIds) {
                                                    selectedBrokenLinkIds - id
                                                } else {
                                                    selectedBrokenLinkIds + id
                                                }
                                            }
                                        },
                                        onJump = { onJumpToItem(entry.linkItem) },
                                    )
                                }
                            }
                        }

                        InventoryHygieneTab.DEMOS -> {
                            if (currentReport.demoEntries.isEmpty()) {
                                item(key = "demos_empty") {
                                    HygieneEmptyState(
                                        message = stringResource(UiComponentsR.string.inventory_hygiene_demos_empty),
                                        testTag = "inventory_hygiene_demos_empty",
                                    )
                                }
                            } else {
                                items(
                                    items = currentReport.demoEntries,
                                    key = { it.id.toString() },
                                ) { entry ->
                                    DemoHygieneRow(
                                        entry = entry,
                                        selected = entry.id in selectedDemoIds,
                                        onToggle = {
                                            if (!entry.isLockedFromTrash) {
                                                selectedDemoIds = if (entry.id in selectedDemoIds) {
                                                    selectedDemoIds - entry.id
                                                } else {
                                                    selectedDemoIds + entry.id
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (embedChromeInList && showActionFooter) {
                        item(key = "hygiene_action_footer") {
                            renderActionFooter()
                        }
                    }
                }
            }

            // Pinned bottom action footer for actionable tabs on standard/tall heights
            if (!embedChromeInList) {
                renderActionFooter()
            }
        }
    }

    // Confirmation dialog for destructive hygiene actions
    pendingAction?.let { action ->
        ThemedDialog(
            title = stringResource(UiComponentsR.string.inventory_hygiene_confirm_title),
            onDismissRequest = { pendingAction = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingAction = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_confirm_cancel"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingAction = null
                        when (action) {
                            is PendingHygieneAction.TrashDuplicates -> {
                                if (action.retargetBatches.isNotEmpty() && retargetLinksOnTrash) {
                                    isExecutingAction = true
                                    scope.launch {
                                        try {
                                            val batches = action.retargetBatches.map { batch ->
                                                LinkReplacementBatch(
                                                    links = batch.links,
                                                    replacementTarget = batch.replacementTarget,
                                                )
                                            }
                                            val res = onReplaceLinkBatches(batches)
                                            if (res.failedCount > 0 || res.cancelled) {
                                                actionStatusIsError = true
                                                actionStatusMessage = actionFailedText
                                            } else {
                                                onTrashTargetsWithUndo(emptyList(), action.itemIds)
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            actionStatusIsError = true
                                            actionStatusMessage = actionFailedText
                                        } finally {
                                            isExecutingAction = false
                                        }
                                    }
                                } else {
                                    onTrashTargetsWithUndo(emptyList(), action.itemIds)
                                }
                            }

                            is PendingHygieneAction.TrashEmptyFolders -> {
                                onTrashTargetsWithUndo(action.folderIds, emptyList())
                            }

                            is PendingHygieneAction.DeleteBrokenLinks -> {
                                isExecutingAction = true
                                scope.launch {
                                    try {
                                        val res = onDeleteLinks(action.links)
                                        if (res.failedCount == 0 && !res.cancelled) {
                                            val deletedCount = res.succeededCount
                                            actionStatusIsError = false
                                            actionStatusMessage = context.resources.getQuantityString(
                                                UiComponentsR.plurals.inventory_hygiene_broken_deleted_notice,
                                                deletedCount,
                                                deletedCount,
                                            )
                                        } else {
                                            actionStatusIsError = true
                                            actionStatusMessage = actionFailedText
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        actionStatusIsError = true
                                        actionStatusMessage = actionFailedText
                                    } finally {
                                        isExecutingAction = false
                                    }
                                }
                            }

                            is PendingHygieneAction.TrashDemos -> {
                                onTrashTargetsWithUndo(action.plan.folderIds, action.plan.itemIds)
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_confirm_ok"),
                ) {
                    Text(stringResource(UiComponentsR.string.inventory_hygiene_confirm_action))
                }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                val bodyText = when (action) {
                    is PendingHygieneAction.TrashDuplicates -> pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_confirm_duplicates_body,
                        action.itemIds.size,
                        action.itemIds.size,
                    )

                    is PendingHygieneAction.TrashEmptyFolders -> pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_confirm_empty_body,
                        action.displayCount,
                        action.displayCount,
                    )

                    is PendingHygieneAction.DeleteBrokenLinks -> pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_confirm_broken_body,
                        action.links.size,
                        action.links.size,
                    )

                    is PendingHygieneAction.TrashDemos -> pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_confirm_demos_body,
                        action.plan.totalTrashableCount,
                        action.plan.totalTrashableCount,
                    )
                }
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("inventory_hygiene_confirm_body"),
                )
                if (action is PendingHygieneAction.TrashDuplicates && action.totalRetargetableLinks > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .themedAudioToggleable(
                                value = retargetLinksOnTrash,
                                role = Role.Checkbox,
                                onValueChange = { retargetLinksOnTrash = it },
                            )
                            .testTag("inventory_hygiene_retarget_links_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        ThemedCheckbox(
                            checked = retargetLinksOnTrash,
                            onCheckedChange = null,
                        )
                        Text(
                            text = pluralStringResource(
                                UiComponentsR.plurals.inventory_hygiene_retarget_links_option,
                                action.totalRetargetableLinks,
                                action.totalRetargetableLinks,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

fun sanitizeDuplicateSelection(
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): Set<UUID> {
    if (selectedIds.isEmpty()) return emptySet()
    val sanitized = LinkedHashSet<UUID>(selectedIds.size)
    for (group in groups) {
        val groupSelected = ArrayList<UUID>()
        var hasUnselectedCopy = false
        for (copy in group.copies) {
            val isSelected = !copy.isLockedFromTrash && copy.item.id in selectedIds
            if (isSelected) {
                val _ = groupSelected.add(copy.item.id)
            } else {
                hasUnselectedCopy = true
            }
        }
        if (groupSelected.isEmpty()) continue
        if (!hasUnselectedCopy) {
            val keepId = group.copies.firstOrNull { it.item.id == group.recommendedKeepItemId }?.item?.id
                ?: group.copies.first().item.id
            for (id in groupSelected) {
                if (id != keepId) {
                    val _ = sanitized.add(id)
                }
            }
        } else {
            val _ = sanitized.addAll(groupSelected)
        }
    }
    return sanitized
}

fun filterDuplicateSelectionWithSurvivingCopies(
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): Set<UUID> {
    if (selectedIds.isEmpty()) return emptySet()
    val filtered = LinkedHashSet<UUID>(selectedIds.size)
    for (group in groups) {
        val hasSurvivingCopy = group.copies.any { it.item.id !in selectedIds }
        if (!hasSurvivingCopy) continue
        for (copy in group.copies) {
            if (!copy.isLockedFromTrash && copy.item.id in selectedIds) {
                val _ = filtered.add(copy.item.id)
            }
        }
    }
    return filtered
}

fun buildDuplicateRetargetBatches(
    inv: InventoryState,
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): List<DuplicateLinkRetargetBatch> {
    if (selectedIds.isEmpty()) return emptyList()
    val batches = ArrayList<DuplicateLinkRetargetBatch>()
    for (group in groups) {
        val selectedCopies = group.copies.filter { it.item.id in selectedIds && it.retargetableLinks.isNotEmpty() }
        if (selectedCopies.isEmpty()) continue
        val unselectedCopies = group.copies.filter { it.item.id !in selectedIds && !it.item.isLink }
        val keepCopy = unselectedCopies.firstOrNull { it.item.id == group.recommendedKeepItemId }?.item
            ?: unselectedCopies.firstOrNull()?.item
            ?: continue
        val linksToRetarget = ArrayList<InventoryItem>()
        for (copy in selectedCopies) {
            val _ = linksToRetarget.addAll(copy.retargetableLinks)
        }
        if (linksToRetarget.isNotEmpty()) {
            val _ = batches.add(
                DuplicateLinkRetargetBatch(
                    links = linksToRetarget.distinctBy { it.id },
                    replacementTarget = keepCopy,
                ),
            )
        }
    }
    return batches
}

@Composable
private fun HygieneFindingsBadge(
    findingsCount: Int,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = cs.surfaceContainerHigh,
        modifier = modifier.testTag("inventory_hygiene_findings_badge"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = if (findingsCount > 0) {
                pluralStringResource(
                    UiComponentsR.plurals.inventory_hygiene_findings_count,
                    findingsCount,
                    findingsCount,
                )
            } else {
                stringResource(UiComponentsR.string.inventory_hygiene_clean_badge)
            },
            style = MaterialTheme.typography.labelSmall,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier.padding(
                horizontal = density.textButtonHorizontalPadding,
                vertical = 2.dp,
            ),
        )
    }
}

@Composable
private fun HygieneCrawlStatusBanner(
    isCrawlComplete: Boolean,
    isCrawling: Boolean,
    loadedFolders: Int,
    totalFolders: Int,
    isConnected: Boolean,
    onScanRemainingFolders: () -> Unit,
    findingsCount: Int? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = look.cardShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = density.listSpacing)
            .testTag("inventory_hygiene_crawl_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (isCrawlComplete) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = pluralStringResource(
                        UiComponentsR.plurals.inventory_hygiene_folders_scanned,
                        totalFolders,
                        totalFolders,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (findingsCount != null) {
                    HygieneFindingsBadge(findingsCount = findingsCount)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.linkpointPoliteStatus(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = contentCs.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_crawl_incomplete_progress,
                            totalFolders,
                            loadedFolders,
                            totalFolders,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (findingsCount != null) {
                        HygieneFindingsBadge(findingsCount = findingsCount)
                    }
                }
                ThemedButton(
                    onClick = onScanRemainingFolders,
                    enabled = isConnected && !isCrawling,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_scan_remaining_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders", "Scan Remaining Folders")))
                }
            }
        }
    }
}

@Composable
private fun DuplicateAssetGroupCard(
    group: DuplicateAssetGroup,
    selectedIds: Set<UUID>,
    onToggleCopy: (UUID) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val selectedInGroup = group.copies.count { it.item.id in selectedIds }
    val unselectedInGroup = group.copies.size - selectedInGroup

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_dup_group_${group.assetId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = density.compactSpacing),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = LocaleFormatters.isolateBidi(group.displayName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    Text(
                        text = stringResource(
                            UiComponentsR.string.inventory_hygiene_dup_group_subtitle,
                            assetTypeDisplayName(group.assetType),
                            pluralStringResource(
                                UiComponentsR.plurals.inventory_hygiene_copy_count,
                                group.copyCount,
                                group.copyCount,
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                if (selectedInGroup > 0) {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_surplus_selected,
                            selectedInGroup,
                            selectedInGroup,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        modifier = Modifier
                            .padding(start = density.compactSpacing)
                            .testTag("inventory_hygiene_dup_selected_count_${group.assetId}"),
                    )
                }
            }
            group.copies.forEach { copy ->
                ThemedHorizontalDivider()
                val isSelected = copy.item.id in selectedIds
                val isLastUnselected = !isSelected && unselectedInGroup <= 1
                DuplicateCopyRow(
                    copy = copy,
                    selected = isSelected,
                    canSelect = !isLastUnselected,
                    onToggle = { onToggleCopy(copy.item.id) },
                )
            }
        }
    }
}

@Composable
private fun DuplicateCopyRow(
    copy: DuplicateAssetCopy,
    selected: Boolean,
    canSelect: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    val rowModifier = if (copy.isLockedFromTrash) {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(vertical = density.compactSpacing)
            .testTag("inventory_hygiene_dup_copy_locked_${copy.item.id}")
    } else {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .themedAudioToggleable(
                value = selected,
                enabled = canSelect,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(vertical = density.compactSpacing)
            .testTag("inventory_hygiene_dup_copy_${copy.item.id}")
    }

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (copy.isLockedFromTrash) {
            Icon(
                imageVector = LinkpointIcons.System.Locked,
                contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                tint = cs.secondary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = null,
                enabled = canSelect,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Text(
                text = LocaleFormatters.isolateBidi(copy.folderBreadcrumb),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                copy.isLockedFromTrash -> {
                    val lockLabel = when {
                        copy.isWorn -> stringResource(UiComponentsR.string.inventory_hygiene_badge_worn_protected)
                        !copy.canCopy -> stringResource(UiComponentsR.string.inventory_hygiene_badge_no_copy_protected)
                        else -> stringResource(UiComponentsR.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedTintedBadge(
                        text = lockLabel,
                        tintColor = cs.secondary,
                        tintAlpha = 0.15f,
                        useDefaultBorder = true,
                    )
                }

                copy.isRecommendedKeep -> {
                    val keepLabel = when {
                        copy.outfitLinkCount > 0 -> pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_keep_outfit_links,
                            copy.outfitLinkCount,
                            copy.outfitLinkCount,
                        )

                        copy.reverseLinkCount > 0 -> pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_keep_links,
                            copy.reverseLinkCount,
                            copy.reverseLinkCount,
                        )

                        else -> stringResource(UiComponentsR.string.inventory_hygiene_badge_keep)
                    }
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = cs.primaryContainer,
                    ) {
                        Text(
                            text = keepLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onPrimaryContainer,
                            modifier = Modifier.padding(
                                horizontal = density.textButtonHorizontalPadding,
                                vertical = 2.dp,
                            ),
                        )
                    }
                }

                else -> {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_copy_links_meta,
                            copy.reverseLinkCount,
                            copy.reverseLinkCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HygieneCrawlBlockedCard(
    isConnected: Boolean,
    isCrawling: Boolean,
    onScanRemainingFolders: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_blocked_notice"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_empty_crawl_blocked_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_empty_crawl_blocked_body),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = onScanRemainingFolders,
                enabled = isConnected && !isCrawling,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_hygiene_empty_blocked_scan_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders", "Scan Remaining Folders")))
            }
        }
    }
}

@Composable
private fun EmptyFolderHygieneRow(
    entry: EmptyFolderEntry,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_row_${entry.folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioToggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = null,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folder.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.nestedEmptyChildCount > 0) {
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_nested_empty_children,
                            entry.nestedEmptyChildCount,
                            entry.nestedEmptyChildCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderBloatRow(
    rank: Int,
    entry: FolderBloatEntry,
    onClick: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_bloat_row_${entry.folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioClickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.inventory_hygiene_bloat_rank, rank),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folder.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        UiComponentsR.string.inventory_hygiene_bloat_counts,
                        pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_item_count,
                            entry.totalDescendantItemCount,
                            entry.totalDescendantItemCount,
                        ),
                        pluralStringResource(
                            UiComponentsR.plurals.inventory_hygiene_subfolder_count,
                            entry.totalDescendantFolderCount,
                            entry.totalDescendantFolderCount,
                        ),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun BrokenLinkHygieneRow(
    entry: BrokenLinkEntry,
    selected: Boolean,
    onToggle: () -> Unit,
    onJump: () -> Unit,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_broken_row_${entry.linkItem.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (entry.isDeletableInBulk) {
                val selectLabel = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_bounds_select_mode", "Select"))
                val checkboxContentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                    action = selectLabel,
                    entity = entry.linkItem.name,
                    fallbackEntity = entry.folderBreadcrumb,
                )
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.semantics {
                        contentDescription = checkboxContentDescription
                    },
                )
            } else {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                    tint = contentCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.linkItem.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = brokenLinkReasonLabel(entry.reason),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.secondary,
                )
            }
            ThemedEntityIconButton(
                icon = LinkpointIcons.Nav.ChevronRight,
                actionLabel = stringResource(UiComponentsR.string.inventory_hygiene_jump_to_item_cd),
                entityName = entry.linkItem.name,
                fallbackEntity = entry.folderBreadcrumb,
                onClick = onJump,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("inventory_hygiene_broken_jump_${entry.linkItem.id}"),
            )
        }
    }
}

@Composable
private fun DemoHygieneRow(
    entry: DemoHygieneEntry,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_demo_row_${entry.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val rowModifier = if (entry.isLockedFromTrash) {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .themedAudioToggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                )
        }
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (entry.isLockedFromTrash) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(UiComponentsR.string.inventory_hygiene_locked_cd),
                    tint = contentCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = null,
                )
            }
            Icon(
                imageVector = if (entry.isFolder) LinkpointIcons.Inventory.Folder else LinkpointIcons.Inventory.Object,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.isLockedFromTrash) {
                    val lockLabel = if (entry.isWornOrHasWornDescendant) {
                        stringResource(UiComponentsR.string.inventory_hygiene_badge_worn_protected)
                    } else {
                        stringResource(UiComponentsR.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedTintedBadge(
                        text = lockLabel,
                        tintColor = contentCs.secondary,
                        tintAlpha = 0.15f,
                        useDefaultBorder = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun HygieneEmptyState(
    message: String,
    testTag: String,
) {
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.CheckCircle,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun assetTypeDisplayName(assetType: Int): String = when (assetType) {
    0 -> stringResource(UiComponentsR.string.inventory_hygiene_type_texture)
    1 -> stringResource(UiComponentsR.string.inventory_hygiene_type_sound)
    3 -> stringResource(UiComponentsR.string.inventory_hygiene_type_landmark)
    5 -> stringResource(UiComponentsR.string.inventory_hygiene_type_clothing)
    6 -> stringResource(UiComponentsR.string.inventory_hygiene_type_object)
    7 -> stringResource(UiComponentsR.string.inventory_hygiene_type_notecard)
    10 -> stringResource(UiComponentsR.string.inventory_hygiene_type_script)
    13 -> stringResource(UiComponentsR.string.inventory_hygiene_type_body_part)
    20 -> stringResource(UiComponentsR.string.inventory_hygiene_type_animation)
    21 -> stringResource(UiComponentsR.string.inventory_hygiene_type_gesture)
    49 -> stringResource(UiComponentsR.string.inventory_hygiene_type_mesh)
    else -> stringResource(UiComponentsR.string.inventory_hygiene_type_item)
}

@Composable
private fun brokenLinkReasonLabel(reason: BrokenLinkReason): String = when (reason) {
    BrokenLinkReason.TARGET_MISSING -> stringResource(UiComponentsR.string.inventory_hygiene_broken_target_missing)
    BrokenLinkReason.NULL_OR_ZERO_TARGET -> stringResource(UiComponentsR.string.inventory_hygiene_broken_null_target)
    BrokenLinkReason.SELF_OR_CYCLE -> stringResource(UiComponentsR.string.inventory_hygiene_broken_cycle)
}
