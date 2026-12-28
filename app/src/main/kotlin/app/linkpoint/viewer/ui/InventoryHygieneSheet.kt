package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DemoHygieneEntry
import app.linkpoint.viewer.data.DuplicateAssetCopy
import app.linkpoint.viewer.data.DuplicateAssetGroup
import app.linkpoint.viewer.data.EmptyFolderEntry
import app.linkpoint.viewer.data.FolderBloatEntry
import app.linkpoint.viewer.data.InventoryHygieneReport
import app.linkpoint.viewer.data.InventoryHygieneScanner
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal enum class InventoryHygieneTab(
    @param:StringRes val labelRes: Int,
    val testTag: String,
) {
    DUPLICATES(R.string.inventory_hygiene_tab_duplicates, "inventory_hygiene_tab_duplicates"),
    EMPTY_FOLDERS(R.string.inventory_hygiene_tab_empty, "inventory_hygiene_tab_empty"),
    FOLDER_BLOAT(R.string.inventory_hygiene_tab_bloat, "inventory_hygiene_tab_bloat"),
    BROKEN_LINKS(R.string.inventory_hygiene_tab_broken, "inventory_hygiene_tab_broken"),
    DEMOS(R.string.inventory_hygiene_tab_demos, "inventory_hygiene_tab_demos"),
}

private val HygieneUuidSetSaver = listSaver<Set<UUID>, String>(
    save = { set -> set.map(UUID::toString) },
    restore = { saved ->
        saved.mapNotNullTo(LinkedHashSet()) { raw ->
            runCatching { UUID.fromString(raw) }.getOrNull()
        }
    },
)

internal data class DuplicateLinkRetargetBatch(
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
internal fun InventoryHygieneSheet(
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

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.inventory_hygiene_title),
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
            onReplaceLinks = { links, replacement ->
                host.session.replaceInventoryLinksAsync(
                    links = links,
                    replacementTarget = replacement,
                )
            },
            onDeleteLinks = { links ->
                host.session.deleteInventoryLinksAsync(links = links)
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun InventoryHygieneSheetContent(
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    activeWornItemIds: Set<UUID>,
    isConnected: Boolean,
    isMutationBusy: Boolean,
    onScanRemainingFolders: () -> Unit,
    onJumpToFolder: (InventoryFolder) -> Unit,
    onJumpToItem: (InventoryItem) -> Unit,
    onTrashTargetsWithUndo: (folderIds: List<UUID>, itemIds: List<UUID>) -> Unit,
    onReplaceLinks: suspend (links: List<InventoryItem>, replacementTarget: InventoryItem) -> LinkBulkOperationResult,
    onDeleteLinks: suspend (links: List<InventoryItem>) -> LinkBulkOperationResult,
    onDismiss: () -> Unit,
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
    val scope = rememberCoroutineScope()

    val isCrawlComplete = remember(inv, crawlProgress) {
        InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
    }

    var activeTab by rememberSaveable { mutableStateOf(InventoryHygieneTab.DUPLICATES) }
    var report by remember { mutableStateOf<InventoryHygieneReport?>(null) }
    var isScanning by remember { mutableStateOf(true) }
    var isExecutingAction by remember { mutableStateOf(false) }
    var actionStatusMessage by remember { mutableStateOf<String?>(null) }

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
        isScanning = false

        // Sync selectable IDs with the latest report, auto-selecting default surplus for newly seen groups.
        val validSelectableDupIds = HashSet<UUID>()
        val nextDupSelection = LinkedHashSet(selectedDuplicateIds)
        val nextSeenAssets = LinkedHashSet(initializedDuplicateGroupAssets)
        for (group in scanned.duplicateGroups) {
            val isNewGroup = nextSeenAssets.add(group.assetId)
            for (copy in group.copies) {
                if (!copy.isLockedFromTrash) {
                    val _ = validSelectableDupIds.add(copy.item.id)
                    if (isNewGroup && copy.isAutoSelectedForTrash) {
                        val _ = nextDupSelection.add(copy.item.id)
                    }
                }
            }
        }
        nextDupSelection.retainAll(validSelectableDupIds)
        selectedDuplicateIds = nextDupSelection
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
    val brokenDeletedPlural = currentReport?.brokenLinks?.size ?: 0
    val actionFailedText = stringResource(R.string.inventory_hygiene_action_failed)
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (unifiedScroll) Modifier else Modifier.heightIn(max = 640.dp))
            .padding(horizontal = density.sectionSpacing)
            .testTag("inventory_hygiene_content"),
    ) {
        // Header row: title + findings pill + close button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.compactSpacing),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.inventory_hygiene_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.linkpointHeading(),
                )
                val findingsCount = currentReport?.totalFindingsCount ?: 0
                ThemedSurface(
                    shape = look.badgeShape,
                    containerColor = cs.surfaceContainerHigh,
                    modifier = Modifier.testTag("inventory_hygiene_findings_badge"),
                ) {
                    Text(
                        text = if (findingsCount > 0) {
                            pluralStringResource(
                                R.plurals.inventory_hygiene_findings_count,
                                findingsCount,
                                findingsCount,
                            )
                        } else {
                            stringResource(R.string.inventory_hygiene_clean_badge)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = density.textButtonHorizontalPadding,
                            vertical = 2.dp,
                        ),
                    )
                }
            }
            ThemedIconButton(
                onClick = {
                    emitModalCloseAudio?.invoke()
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_hygiene_close_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = cs.onSurfaceVariant,
                )
            }
        }

        // Horizontal segmented tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.listSpacing)
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .testTag("inventory_hygiene_tab_row"),
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            for (tab in InventoryHygieneTab.entries) {
                val isSelected = activeTab == tab
                ThemedSurface(
                    shape = look.chipShape,
                    containerColor = if (isSelected) {
                        cs.primaryContainer
                    } else {
                        cs.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { activeTab = tab },
                        )
                        .testTag(tab.testTag),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(
                            horizontal = density.controlHorizontalPadding,
                            vertical = density.compactSpacing,
                        ),
                    ) {
                        Text(
                            text = stringResource(tab.labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Crawl status / notice strip
        HygieneCrawlStatusBanner(
            isCrawlComplete = isCrawlComplete,
            isCrawling = crawlProgress.isCrawling,
            loadedFolders = currentReport?.loadedPersonalFolderCount ?: crawlProgress.loadedFolders,
            totalFolders = currentReport?.totalPersonalFolderCount ?: crawlProgress.totalFolders,
            isConnected = isConnected,
            onScanRemainingFolders = onScanRemainingFolders,
        )

        actionStatusMessage?.let { statusMsg ->
            Text(
                text = statusMsg,
                style = MaterialTheme.typography.bodySmall,
                color = cs.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = density.compactSpacing)
                    .linkpointPoliteStatus()
                    .testTag("inventory_hygiene_status_notice"),
            )
        }

        // Main scrollable content area
        if (isScanning && currentReport == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = true))
                    .padding(vertical = density.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CrystalLoader(
                        modifier = Modifier.size(20.dp),
                        variant = CrystalLoaderVariant.Inline,
                        contentDescription = null,
                    )
                    Text(
                        text = stringResource(R.string.inventory_hygiene_scanning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else if (currentReport != null) {
            if (unifiedScroll) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inventory_hygiene_list"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    when (activeTab) {
                        InventoryHygieneTab.DUPLICATES -> {
                            if (currentReport.duplicateGroups.isEmpty()) {
                                HygieneEmptyState(
                                    message = stringResource(R.string.inventory_hygiene_duplicates_empty),
                                    testTag = "inventory_hygiene_duplicates_empty",
                                )
                            } else {
                                for (group in currentReport.duplicateGroups) {
                                    key(group.assetId.toString()) {
                                        DuplicateAssetGroupCard(
                                            group = group,
                                            selectedIds = selectedDuplicateIds,
                                            onToggleCopy = { itemId ->
                                                selectedDuplicateIds = if (itemId in selectedDuplicateIds) {
                                                    selectedDuplicateIds - itemId
                                                } else {
                                                    selectedDuplicateIds + itemId
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        InventoryHygieneTab.EMPTY_FOLDERS -> {
                            if (!currentReport.isCrawlComplete) {
                                HygieneCrawlBlockedCard(
                                    isConnected = isConnected,
                                    isCrawling = crawlProgress.isCrawling,
                                    onScanRemainingFolders = onScanRemainingFolders,
                                )
                            } else if (currentReport.emptyFolders.isEmpty()) {
                                HygieneEmptyState(
                                    message = stringResource(R.string.inventory_hygiene_empty_folders_none),
                                    testTag = "inventory_hygiene_empty_folders_none",
                                )
                            } else {
                                for (entry in currentReport.emptyFolders) {
                                    key(entry.folder.id.toString()) {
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
                        }

                        InventoryHygieneTab.FOLDER_BLOAT -> {
                            if (currentReport.bloatFolders.isEmpty()) {
                                HygieneEmptyState(
                                    message = stringResource(R.string.inventory_hygiene_bloat_empty),
                                    testTag = "inventory_hygiene_bloat_empty",
                                )
                            } else {
                                currentReport.bloatFolders.forEachIndexed { index, entry ->
                                    key(entry.folder.id.toString()) {
                                        FolderBloatRow(
                                            rank = index + 1,
                                            entry = entry,
                                            onClick = { onJumpToFolder(entry.folder) },
                                        )
                                    }
                                }
                            }
                        }

                        InventoryHygieneTab.BROKEN_LINKS -> {
                            if (currentReport.brokenLinks.isEmpty()) {
                                HygieneEmptyState(
                                    message = stringResource(R.string.inventory_hygiene_broken_empty),
                                    testTag = "inventory_hygiene_broken_empty",
                                )
                            } else {
                                for (entry in currentReport.brokenLinks) {
                                    key(entry.linkItem.id.toString()) {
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
                        }

                        InventoryHygieneTab.DEMOS -> {
                            if (currentReport.demoEntries.isEmpty()) {
                                HygieneEmptyState(
                                    message = stringResource(R.string.inventory_hygiene_demos_empty),
                                    testTag = "inventory_hygiene_demos_empty",
                                )
                            } else {
                                for (entry in currentReport.demoEntries) {
                                    key(entry.id.toString()) {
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
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = true)
                        .testTag("inventory_hygiene_list"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    when (activeTab) {
                        InventoryHygieneTab.DUPLICATES -> {
                            if (currentReport.duplicateGroups.isEmpty()) {
                                item(key = "dup_empty") {
                                    HygieneEmptyState(
                                        message = stringResource(R.string.inventory_hygiene_duplicates_empty),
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
                                                selectedDuplicateIds + itemId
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
                                        message = stringResource(R.string.inventory_hygiene_empty_folders_none),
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
                                        message = stringResource(R.string.inventory_hygiene_bloat_empty),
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
                                        message = stringResource(R.string.inventory_hygiene_broken_empty),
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
                                        message = stringResource(R.string.inventory_hygiene_demos_empty),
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
                }
            }
        }

        // Pinned bottom action footer for actionable tabs
        if (currentReport != null && activeTab != InventoryHygieneTab.FOLDER_BLOAT) {
            val showEmptyAction = activeTab != InventoryHygieneTab.EMPTY_FOLDERS || currentReport.isCrawlComplete
            if (showEmptyAction) {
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
                                    val chosenIds = selectedDuplicateIds.toList()
                                    val retargetBatches = buildDuplicateRetargetBatches(
                                        inv = inv,
                                        groups = currentReport.duplicateGroups,
                                        selectedIds = selectedDuplicateIds,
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
                                        R.plurals.inventory_hygiene_move_copies_to_trash,
                                        selectedCount,
                                        selectedCount,
                                    ),
                                )
                            }
                            Text(
                                text = stringResource(R.string.inventory_hygiene_reversible_caption),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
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
                                        R.plurals.inventory_hygiene_move_folders_to_trash,
                                        selectedCount,
                                        selectedCount,
                                    ),
                                )
                            }
                            Text(
                                text = stringResource(R.string.inventory_hygiene_reversible_caption),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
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
                                        R.plurals.inventory_hygiene_delete_broken_links,
                                        selectedCount,
                                        selectedCount,
                                    ),
                                )
                            }
                            Text(
                                text = stringResource(R.string.inventory_hygiene_broken_links_caption),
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
                                        R.plurals.inventory_hygiene_move_demos_to_trash,
                                        selectedCount,
                                        selectedCount,
                                    ),
                                )
                            }
                            Text(
                                text = stringResource(R.string.inventory_hygiene_reversible_caption),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }

                        InventoryHygieneTab.FOLDER_BLOAT -> Unit
                    }
                }
            }
        }
    }

    // Confirmation dialog for destructive hygiene actions
    pendingAction?.let { action ->
        val brokenDeletedSuccessTemplate = pluralStringResource(
            R.plurals.inventory_hygiene_broken_deleted_notice,
            brokenDeletedPlural.coerceAtLeast(1),
            brokenDeletedPlural.coerceAtLeast(1),
        )
        ThemedDialog(
            title = stringResource(R.string.inventory_hygiene_confirm_title),
            onDismissRequest = { pendingAction = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingAction = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_confirm_cancel"),
                ) {
                    Text(stringResource(R.string.action_cancel))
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
                                            for (batch in action.retargetBatches) {
                                                val _ = onReplaceLinks(batch.links, batch.replacementTarget)
                                            }
                                            onTrashTargetsWithUndo(emptyList(), action.itemIds)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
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
                                        actionStatusMessage = if (res.failedCount == 0) {
                                            brokenDeletedSuccessTemplate
                                        } else {
                                            actionFailedText
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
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
                    Text(stringResource(R.string.inventory_hygiene_confirm_action))
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                val bodyText = when (action) {
                    is PendingHygieneAction.TrashDuplicates -> pluralStringResource(
                        R.plurals.inventory_hygiene_confirm_duplicates_body,
                        action.itemIds.size,
                        action.itemIds.size,
                    )

                    is PendingHygieneAction.TrashEmptyFolders -> pluralStringResource(
                        R.plurals.inventory_hygiene_confirm_empty_body,
                        action.displayCount,
                        action.displayCount,
                    )

                    is PendingHygieneAction.DeleteBrokenLinks -> pluralStringResource(
                        R.plurals.inventory_hygiene_confirm_broken_body,
                        action.links.size,
                        action.links.size,
                    )

                    is PendingHygieneAction.TrashDemos -> pluralStringResource(
                        R.plurals.inventory_hygiene_confirm_demos_body,
                        action.plan.totalTrashableCount,
                        action.plan.totalTrashableCount,
                    )
                }
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("inventory_hygiene_confirm_body"),
                )
                if (action is PendingHygieneAction.TrashDuplicates && action.totalRetargetableLinks > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .audioClickable(role = Role.Checkbox) {
                                retargetLinksOnTrash = !retargetLinksOnTrash
                            }
                            .testTag("inventory_hygiene_retarget_links_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        ThemedCheckbox(
                            checked = retargetLinksOnTrash,
                            onCheckedChange = { retargetLinksOnTrash = it },
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.inventory_hygiene_retarget_links_option,
                                action.totalRetargetableLinks,
                                action.totalRetargetableLinks,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

internal fun buildDuplicateRetargetBatches(
    inv: InventoryState,
    groups: List<DuplicateAssetGroup>,
    selectedIds: Set<UUID>,
): List<DuplicateLinkRetargetBatch> {
    if (selectedIds.isEmpty()) return emptyList()
    val batches = ArrayList<DuplicateLinkRetargetBatch>()
    for (group in groups) {
        val selectedCopies = group.copies.filter { it.item.id in selectedIds && it.reverseLinkCount > 0 }
        if (selectedCopies.isEmpty()) continue
        val keepCopy = group.copies.firstOrNull { it.item.id !in selectedIds && !it.item.isLink }?.item
            ?: inv.findItem(group.recommendedKeepItemId)?.takeUnless { it.isLink }
            ?: continue
        val linksToRetarget = ArrayList<InventoryItem>()
        for (copy in selectedCopies) {
            val matches = InventoryLinkScanner.findAllLinks(inv, copy.item.id)
            for (match in matches) {
                if (match.isMutableInBulk && match.linkItem.assetType == InventoryLinkScanner.ASSET_LINK) {
                    val _ = linksToRetarget.add(match.linkItem)
                }
            }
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
private fun HygieneCrawlStatusBanner(
    isCrawlComplete: Boolean,
    isCrawling: Boolean,
    loadedFolders: Int,
    totalFolders: Int,
    isConnected: Boolean,
    onScanRemainingFolders: () -> Unit,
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
        if (isCrawlComplete) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.inventory_hygiene_folders_scanned,
                        totalFolders,
                        totalFolders,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = cs.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(
                            R.string.inventory_hygiene_crawl_incomplete_progress,
                            loadedFolders,
                            totalFolders,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                ThemedButton(
                    onClick = onScanRemainingFolders,
                    enabled = isConnected && !isCrawling,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_hygiene_scan_remaining_btn"),
                ) {
                    Text(stringResource(R.string.link_manager_scan_remaining_folders))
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val selectedInGroup = group.copies.count { it.item.id in selectedIds }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_dup_group_${group.assetId}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = LocaleFormatters.isolateBidi(group.displayName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.inventory_hygiene_dup_group_subtitle,
                            assetTypeDisplayName(group.assetType),
                            pluralStringResource(
                                R.plurals.inventory_hygiene_copy_count,
                                group.copyCount,
                                group.copyCount,
                            ),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                if (selectedInGroup > 0) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.inventory_hygiene_surplus_selected,
                            selectedInGroup,
                            selectedInGroup,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        modifier = Modifier
                            .padding(start = density.compactSpacing)
                            .testTag("inventory_hygiene_dup_selected_count_${group.assetId}"),
                    )
                }
            }
            group.copies.forEach { copy ->
                ThemedHorizontalDivider()
                DuplicateCopyRow(
                    copy = copy,
                    selected = copy.item.id in selectedIds,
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
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    val rowModifier = if (copy.isLockedFromTrash) {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = density.cardPadding, vertical = density.compactSpacing)
            .testTag("inventory_hygiene_dup_copy_locked_${copy.item.id}")
    } else {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .audioClickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = density.cardPadding, vertical = density.compactSpacing)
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
                contentDescription = stringResource(R.string.inventory_hygiene_locked_cd),
                tint = cs.secondary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = { onToggle() },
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
                        copy.isWorn -> stringResource(R.string.inventory_hygiene_badge_worn_protected)
                        !copy.canCopy -> stringResource(R.string.inventory_hygiene_badge_no_copy_protected)
                        else -> stringResource(R.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = cs.secondary.copy(alpha = 0.15f),
                    ) {
                        Text(
                            text = lockLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.secondary,
                            modifier = Modifier.padding(
                                horizontal = density.textButtonHorizontalPadding,
                                vertical = 2.dp,
                            ),
                        )
                    }
                }

                copy.isRecommendedKeep -> {
                    val keepLabel = when {
                        copy.outfitLinkCount > 0 -> pluralStringResource(
                            R.plurals.inventory_hygiene_keep_outfit_links,
                            copy.outfitLinkCount,
                            copy.outfitLinkCount,
                        )

                        copy.reverseLinkCount > 0 -> pluralStringResource(
                            R.plurals.inventory_hygiene_keep_links,
                            copy.reverseLinkCount,
                            copy.reverseLinkCount,
                        )

                        else -> stringResource(R.string.inventory_hygiene_badge_keep)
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
                            R.plurals.inventory_hygiene_copy_links_meta,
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_blocked_notice"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.inventory_hygiene_empty_crawl_blocked_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(R.string.inventory_hygiene_empty_crawl_blocked_body),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = onScanRemainingFolders,
                enabled = isConnected && !isCrawling,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_hygiene_empty_blocked_scan_btn"),
            ) {
                Text(stringResource(R.string.link_manager_scan_remaining_folders))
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_empty_row_${entry.folder.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .audioClickable(role = Role.Checkbox, onClick = onToggle)
                .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = { onToggle() },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folder.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.nestedEmptyChildCount > 0) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.inventory_hygiene_nested_empty_children,
                            entry.nestedEmptyChildCount,
                            entry.nestedEmptyChildCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_bloat_row_${entry.folder.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .audioClickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.inventory_hygiene_bloat_rank, rank),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folder.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.inventory_hygiene_bloat_counts,
                        pluralStringResource(
                            R.plurals.inventory_hygiene_item_count,
                            entry.totalDescendantItemCount,
                            entry.totalDescendantItemCount,
                        ),
                        pluralStringResource(
                            R.plurals.inventory_hygiene_subfolder_count,
                            entry.totalDescendantFolderCount,
                            entry.totalDescendantFolderCount,
                        ),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = stringResource(R.string.inventory_hygiene_jump_to_folder_cd),
                tint = cs.onSurfaceVariant,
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_broken_row_${entry.linkItem.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = density.cardPadding, vertical = density.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (entry.isDeletableInBulk) {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggle() },
                )
            } else {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(R.string.inventory_hygiene_locked_cd),
                    tint = cs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.linkItem.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = brokenLinkReasonLabel(entry.reason),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.secondary,
                )
            }
            ThemedIconButton(
                onClick = onJump,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_hygiene_broken_jump_${entry.linkItem.id}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronRight,
                    contentDescription = stringResource(R.string.inventory_hygiene_jump_to_item_cd),
                    tint = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DemoHygieneRow(
    entry: DemoHygieneEntry,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inventory_hygiene_demo_row_${entry.id}"),
    ) {
        val rowModifier = if (entry.isLockedFromTrash) {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = density.cardPadding, vertical = density.compactSpacing)
        } else {
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .audioClickable(role = Role.Checkbox, onClick = onToggle)
                .padding(horizontal = density.cardPadding, vertical = density.compactSpacing)
        }
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (entry.isLockedFromTrash) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(R.string.inventory_hygiene_locked_cd),
                    tint = cs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggle() },
                )
            }
            Icon(
                imageVector = if (entry.isFolder) LinkpointIcons.Inventory.Folder else LinkpointIcons.Inventory.Object,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = LocaleFormatters.isolateBidi(entry.name),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = LocaleFormatters.isolateBidi(entry.folderBreadcrumb),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.isLockedFromTrash) {
                    val lockLabel = if (entry.isWornOrHasWornDescendant) {
                        stringResource(R.string.inventory_hygiene_badge_worn_protected)
                    } else {
                        stringResource(R.string.inventory_hygiene_badge_folder_protected)
                    }
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = cs.secondary.copy(alpha = 0.15f),
                    ) {
                        Text(
                            text = lockLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.secondary,
                            modifier = Modifier.padding(
                                horizontal = density.textButtonHorizontalPadding,
                                vertical = 2.dp,
                            ),
                        )
                    }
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.CheckCircle,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun assetTypeDisplayName(assetType: Int): String = when (assetType) {
    0 -> stringResource(R.string.inventory_hygiene_type_texture)
    1 -> stringResource(R.string.inventory_hygiene_type_sound)
    3 -> stringResource(R.string.inventory_hygiene_type_landmark)
    5 -> stringResource(R.string.inventory_hygiene_type_clothing)
    6 -> stringResource(R.string.inventory_hygiene_type_object)
    7 -> stringResource(R.string.inventory_hygiene_type_notecard)
    10 -> stringResource(R.string.inventory_hygiene_type_script)
    13 -> stringResource(R.string.inventory_hygiene_type_body_part)
    20 -> stringResource(R.string.inventory_hygiene_type_animation)
    21 -> stringResource(R.string.inventory_hygiene_type_gesture)
    49 -> stringResource(R.string.inventory_hygiene_type_mesh)
    else -> stringResource(R.string.inventory_hygiene_type_item)
}

@Composable
private fun brokenLinkReasonLabel(reason: BrokenLinkReason): String = when (reason) {
    BrokenLinkReason.TARGET_MISSING -> stringResource(R.string.inventory_hygiene_broken_target_missing)
    BrokenLinkReason.NULL_OR_ZERO_TARGET -> stringResource(R.string.inventory_hygiene_broken_null_target)
    BrokenLinkReason.SELF_OR_CYCLE -> stringResource(R.string.inventory_hygiene_broken_cycle)
}
