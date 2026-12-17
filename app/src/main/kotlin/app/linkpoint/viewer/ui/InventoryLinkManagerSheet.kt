package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Segmented tabs inside [InventoryLinkManagerSheet]. */
enum class LinkManagerTab {
    FIND_LINKS,
    REPLACE,
    BROKEN_LINKS,
}

/** Source item or folder descriptor passed into [InventoryLinkManagerSheet]. */
data class LinkManagerSource(
    val targetId: UUID,
    val displayName: String,
    val folderBreadcrumb: String,
    val isFolder: Boolean = false,
    val isBrokenSource: Boolean = false,
    val assetType: Int = InventoryActionLogic.ASSET_CLOTHING,
)

/** Launch configuration for opening [InventoryLinkManagerSheet] from menus, actions, or notices. */
data class LinkManagerLaunchRequest(
    val initialTab: LinkManagerTab = LinkManagerTab.FIND_LINKS,
    val source: LinkManagerSource? = null,
    val initialBrokenScope: BrokenLinkScope = BrokenLinkScope.MY_OUTFITS,
)

private enum class LinkManagerPickerMode {
    SOURCE,
    REPLACEMENT,
}

private data class PendingLinkDeleteConfirmation(
    val links: List<InventoryItem>,
)

/** Build a [LinkManagerSource] from an inventory item or link in [state]. */
internal fun linkManagerSourceForItem(state: InventoryState, item: InventoryItem): LinkManagerSource {
    val resolved = if (item.isLink) state.resolveItem(item) else item
    val isBrokenLink = item.isLink && (
        (item.assetType == InventoryActionLogic.ASSET_LINK && resolved.id == item.id) ||
            (item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER && state.resolveLinkedFolderId(item) == null)
        )
    val targetId = when {
        item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER -> item.assetId ?: item.id
        item.assetType == InventoryActionLogic.ASSET_LINK -> state.linkTargetId(item)
        else -> item.id
    }
    val breadcrumb = if (isBrokenLink) {
        InventoryLinkScanner.folderBreadcrumb(state, item.parentId)
    } else {
        InventoryLinkScanner.folderBreadcrumb(state, resolved.parentId)
    }
    val isFolder = item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER
    return LinkManagerSource(
        targetId = targetId,
        displayName = if (isBrokenLink) item.name else resolved.name.ifBlank { item.name },
        folderBreadcrumb = breadcrumb,
        isFolder = isFolder,
        isBrokenSource = isBrokenLink,
        assetType = if (isBrokenLink) item.assetType else state.effectiveAssetType(resolved),
    )
}

/** Build a [LinkManagerSource] from an inventory folder in [state]. */
internal fun linkManagerSourceForFolder(state: InventoryState, folderId: UUID): LinkManagerSource {
    val folder = state.folders[folderId]
    val parentBreadcrumb = folder?.parentId?.let { InventoryLinkScanner.folderBreadcrumb(state, it) } ?: "My Inventory"
    return LinkManagerSource(
        targetId = folderId,
        displayName = folder?.name?.ifBlank { "Folder" } ?: "Folder",
        folderBreadcrumb = parentBreadcrumb,
        isFolder = true,
        isBrokenSource = false,
        assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
    )
}

/**
 * Unified modal Link Manager bottom sheet built on [ThemedBottomSheet] with Find Links, Replace,
 * and Broken Links tabs, on-demand background scanning, and safe cancellable batch operations.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InventoryLinkManagerSheet(
    host: ViewerHost,
    request: LinkManagerLaunchRequest,
    onJumpToLink: (linkItem: InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsState()
    val crawlProgress by session.inventoryCrawlProgress.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.link_manager_title),
        modifier = modifier.testTag("inventory_link_manager_sheet"),
    ) {
        InventoryLinkManagerSheetContent(
            inv = inv,
            crawlProgress = crawlProgress,
            request = request,
            onScanRemainingFolders = { session.startInventoryCrawl(essentialOnly = false) },
            onJumpToLink = { link ->
                onDismiss()
                onJumpToLink(link)
            },
            onReplaceLinks = { links, replacement, onProgress ->
                session.replaceInventoryLinksAsync(
                    links = links,
                    replacementTarget = replacement,
                    onProgress = onProgress,
                )
            },
            onDeleteLinks = { links, onProgress ->
                session.deleteInventoryLinksAsync(
                    links = links,
                    onProgress = onProgress,
                )
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun InventoryLinkManagerSheetContent(
    inv: InventoryState,
    crawlProgress: InventoryCrawlProgress,
    request: LinkManagerLaunchRequest,
    onScanRemainingFolders: () -> Unit,
    onJumpToLink: (InventoryItem) -> Unit,
    onReplaceLinks: suspend (
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit,
    ) -> LinkBulkOperationResult,
    onDeleteLinks: suspend (
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit,
    ) -> LinkBulkOperationResult,
    onDismiss: () -> Unit,
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var activeTab by remember(request) { mutableStateOf(request.initialTab) }
    var source by remember(request) { mutableStateOf(request.source) }
    var replacementItem by remember(request) { mutableStateOf<InventoryItem?>(null) }
    var deleteLinksOnly by remember(request) { mutableStateOf(false) }
    var brokenScope by remember(request) { mutableStateOf(request.initialBrokenScope) }

    var linkMatches by remember { mutableStateOf<List<LinkMatch>>(emptyList()) }
    var brokenLinks by remember { mutableStateOf<List<BrokenLinkEntry>>(emptyList()) }
    var selectedFindLinkIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var selectedReplaceLinkIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var selectedBrokenLinkIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var bulkProgress by remember { mutableStateOf<LinkBulkProgress?>(null) }
    var lastResult by remember { mutableStateOf<LinkBulkOperationResult?>(null) }
    var pendingDeleteConfirm by remember { mutableStateOf<PendingLinkDeleteConfirmation?>(null) }
    var pickerMode by remember { mutableStateOf<LinkManagerPickerMode?>(null) }

    val isRunning = activeJob?.isActive == true
    val isCrawlComplete = !crawlProgress.isCrawling &&
        inv.unloadedFolderCount == 0 &&
        InventoryActionLogic.unloadedLibraryFolderCount(inv) == 0

    // On-demand reverse-link & broken-link scan on a background dispatcher (no persistent index).
    LaunchedEffect(inv, source?.targetId, brokenScope, isCrawlComplete) {
        val currentSourceId = source?.targetId
        val (scannedMatches, scannedBroken) = withContext(scanDispatcher) {
            val matches = if (currentSourceId != null) {
                InventoryLinkScanner.findAllLinks(inv, currentSourceId)
            } else {
                emptyList()
            }
            val broken = InventoryLinkScanner.findBrokenLinks(
                state = inv,
                scope = brokenScope,
                isCrawlComplete = isCrawlComplete,
            )
            matches to broken
        }
        linkMatches = scannedMatches
        brokenLinks = scannedBroken
        val mutableMatchIds = scannedMatches.filter { it.isMutableInBulk }.mapTo(LinkedHashSet()) { it.linkItem.id }
        selectedReplaceLinkIds = if (selectedReplaceLinkIds.isEmpty()) {
            mutableMatchIds
        } else {
            val retained = selectedReplaceLinkIds.intersect(mutableMatchIds)
            retained.ifEmpty { mutableMatchIds }
        }
        selectedFindLinkIds = selectedFindLinkIds.intersect(mutableMatchIds)
        val deletableBrokenIds = scannedBroken.filter { it.isDeletableInBulk }.mapTo(LinkedHashSet()) { it.linkItem.id }
        selectedBrokenLinkIds = selectedBrokenLinkIds.intersect(deletableBrokenIds)
    }

    fun launchDelete(links: List<InventoryItem>) {
        if (isRunning || links.isEmpty()) return
        lastResult = null
        bulkProgress = LinkBulkProgress(
            completedFolders = 0,
            totalFolders = links.map { it.parentId }.distinct().size,
            succeededCount = 0,
            skippedCount = 0,
            failedCount = 0,
        )
        activeJob = scope.launch {
            try {
                val res = onDeleteLinks(links) { progress ->
                    bulkProgress = progress
                }
                lastResult = res
            } catch (_: CancellationException) {
                val snap = bulkProgress
                lastResult = LinkBulkOperationResult(
                    succeededCount = snap?.succeededCount ?: 0,
                    skippedCount = snap?.skippedCount ?: 0,
                    failedCount = snap?.failedCount ?: 0,
                    cancelled = true,
                    affectedFolderIds = emptySet(),
                )
            } catch (e: Exception) {
                val snap = bulkProgress
                lastResult = LinkBulkOperationResult(
                    succeededCount = snap?.succeededCount ?: 0,
                    skippedCount = snap?.skippedCount ?: 0,
                    failedCount = (snap?.failedCount ?: 0) + 1,
                    cancelled = false,
                    affectedFolderIds = emptySet(),
                    errors = listOf(e.message ?: "Link deletion failed"),
                )
            } finally {
                bulkProgress = null
                activeJob = null
            }
        }
    }

    fun launchReplace(links: List<InventoryItem>, target: InventoryItem) {
        if (isRunning || links.isEmpty()) return
        lastResult = null
        bulkProgress = LinkBulkProgress(
            completedFolders = 0,
            totalFolders = links.map { it.parentId }.distinct().size,
            succeededCount = 0,
            skippedCount = 0,
            failedCount = 0,
        )
        activeJob = scope.launch {
            try {
                val res = onReplaceLinks(links, target) { progress ->
                    bulkProgress = progress
                }
                lastResult = res
            } catch (_: CancellationException) {
                val snap = bulkProgress
                lastResult = LinkBulkOperationResult(
                    succeededCount = snap?.succeededCount ?: 0,
                    skippedCount = snap?.skippedCount ?: 0,
                    failedCount = snap?.failedCount ?: 0,
                    cancelled = true,
                    affectedFolderIds = emptySet(),
                )
            } catch (e: Exception) {
                val snap = bulkProgress
                lastResult = LinkBulkOperationResult(
                    succeededCount = snap?.succeededCount ?: 0,
                    skippedCount = snap?.skippedCount ?: 0,
                    failedCount = (snap?.failedCount ?: 0) + 1,
                    cancelled = false,
                    affectedFolderIds = emptySet(),
                    errors = listOf(e.message ?: "Link replacement failed"),
                )
            } finally {
                bulkProgress = null
                activeJob = null
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_manager_content"),
    ) {
        // 1. Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.link_manager_title),
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .linkpointHeading(),
            )
            ThemedIconButton(
                onClick = {
                    activeJob?.cancel()
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("link_manager_close"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.link_manager_close_cd),
                    tint = cs.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))

        // 2. Three-option Segmented Tab Bar
        LinkManagerSegmentedTabs(
            activeTab = activeTab,
            findCount = if (source != null) linkMatches.size else null,
            brokenCount = brokenLinks.size,
            onSelectTab = { activeTab = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )

        // 3. Inline Warning Banner when InventoryState.unloadedFolderCount > 0
        if (inv.unloadedFolderCount > 0) {
            UnloadedFoldersBanner(
                unloadedCount = inv.unloadedFolderCount,
                crawlProgress = crawlProgress,
                onScanRemaining = onScanRemainingFolders,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
            )
        }

        // 4. Bulk Operation Progress / Result Status Banner
        bulkProgress?.let { progress ->
            LinkManagerProgressBanner(
                progress = progress,
                onCancel = { activeJob?.cancel() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
            )
        }
        if (bulkProgress == null) {
            lastResult?.let { result ->
                LinkManagerResultBanner(
                    result = result,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 10.dp),
                )
            }
        }

        // 5. Tab Content Body
        when (activeTab) {
            LinkManagerTab.FIND_LINKS -> {
                val mutableMatches = remember(linkMatches) { linkMatches.filter { it.isMutableInBulk } }
                val selectedFindLinks = remember(mutableMatches, selectedFindLinkIds) {
                    mutableMatches.filter { it.linkItem.id in selectedFindLinkIds }.map { it.linkItem }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 420.dp)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "find_source_card") {
                        LinkManagerItemCard(
                            label = stringResource(R.string.link_manager_source_item),
                            title = source?.displayName ?: stringResource(R.string.link_manager_choose_source),
                            subtitle = source?.let { src ->
                                if (src.isBrokenSource) {
                                    pluralStringResource(R.plurals.link_manager_source_broken_summary, linkMatches.size, linkMatches.size)
                                } else {
                                    pluralStringResource(R.plurals.link_manager_source_summary, linkMatches.size, src.folderBreadcrumb, linkMatches.size)
                                }
                            } ?: stringResource(R.string.link_manager_empty_find_no_source),
                            isFolder = source?.isFolder == true,
                            isBroken = source?.isBrokenSource == true,
                            actionLabel = stringResource(R.string.link_manager_change),
                            onAction = { pickerMode = LinkManagerPickerMode.SOURCE },
                            cardTestTag = "link_manager_find_source_card",
                            actionTestTag = "link_manager_find_change_source",
                        )
                    }

                    if (source == null) {
                        item(key = "find_empty_no_source") {
                            EmptyStateNote(text = stringResource(R.string.link_manager_empty_find_no_source))
                        }
                    } else if (linkMatches.isEmpty()) {
                        item(key = "find_empty") {
                            EmptyStateNote(text = stringResource(R.string.link_manager_empty_find))
                        }
                    } else {
                        items(items = linkMatches, key = { it.linkItem.id }) { match ->
                            val isSelected = match.linkItem.id in selectedFindLinkIds
                            FindLinkRow(
                                match = match,
                                selected = isSelected,
                                enabled = !isRunning,
                                onToggleSelect = {
                                    if (match.isMutableInBulk) {
                                        selectedFindLinkIds = if (isSelected) {
                                            selectedFindLinkIds - match.linkItem.id
                                        } else {
                                            selectedFindLinkIds + match.linkItem.id
                                        }
                                    }
                                },
                                onJump = { onJumpToLink(match.linkItem) },
                            )
                        }
                    }
                    item(key = "find_bottom_spacer") { Spacer(modifier = Modifier.height(8.dp)) }
                }

                // Sticky Footer for Find Links multi-select deletion
                if (selectedFindLinks.isNotEmpty()) {
                    StickySheetFooter {
                        ThemedButton(
                            onClick = { pendingDeleteConfirm = PendingLinkDeleteConfirmation(selectedFindLinks) },
                            enabled = !isRunning,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.error,
                                contentColor = cs.onError,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("link_manager_find_delete_cta"),
                        ) {
                            Text(
                                text = stringResource(R.string.link_manager_delete_selected_cta, selectedFindLinks.size),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            LinkManagerTab.REPLACE -> {
                val mutableMatches = remember(linkMatches) { linkMatches.filter { it.isMutableInBulk } }
                val protectedCount = linkMatches.size - mutableMatches.size
                val selectedReplaceLinks = remember(mutableMatches, selectedReplaceLinkIds) {
                    mutableMatches.filter { it.linkItem.id in selectedReplaceLinkIds }.map { it.linkItem }
                }
                val validReplacement = replacementItem?.takeIf { !it.isLink && it.id != source?.targetId }
                val canExecute = !isRunning &&
                    source != null &&
                    selectedReplaceLinks.isNotEmpty() &&
                    (deleteLinksOnly || validReplacement != null)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 420.dp)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Source item card
                    item(key = "replace_source_card") {
                        LinkManagerItemCard(
                            label = stringResource(R.string.link_manager_source_item),
                            title = source?.displayName ?: stringResource(R.string.link_manager_choose_source),
                            subtitle = source?.let { src ->
                                if (src.isBrokenSource) {
                                    pluralStringResource(R.plurals.link_manager_source_broken_summary, mutableMatches.size, mutableMatches.size)
                                } else {
                                    pluralStringResource(R.plurals.link_manager_source_summary, mutableMatches.size, src.folderBreadcrumb, mutableMatches.size)
                                }
                            } ?: stringResource(R.string.link_manager_empty_find_no_source),
                            isFolder = source?.isFolder == true,
                            isBroken = source?.isBrokenSource == true,
                            actionLabel = stringResource(R.string.link_manager_change),
                            onAction = { if (!isRunning) pickerMode = LinkManagerPickerMode.SOURCE },
                            cardTestTag = "link_manager_source_card",
                            actionTestTag = "link_manager_change_source",
                        )
                    }

                    // Replacement item card (dimmed when Delete links only is active)
                    item(key = "replace_target_card") {
                        val replacementBreadcrumb = replacementItem?.let {
                            InventoryLinkScanner.folderBreadcrumb(inv, it.parentId)
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (deleteLinksOnly) 0.42f else 1f),
                        ) {
                            LinkManagerItemCard(
                                label = stringResource(R.string.link_manager_replacement_item),
                                title = replacementItem?.name ?: stringResource(R.string.link_manager_choose_replacement),
                                subtitle = replacementBreadcrumb
                                    ?: stringResource(R.string.link_manager_choose_replacement_subtitle),
                                isFolder = false,
                                isBroken = false,
                                accentIcon = replacementItem != null,
                                actionLabel = stringResource(R.string.link_manager_change),
                                actionEnabled = !deleteLinksOnly && !isRunning,
                                onAction = { if (!deleteLinksOnly && !isRunning) pickerMode = LinkManagerPickerMode.REPLACEMENT },
                                cardTestTag = "link_manager_replacement_card",
                                actionTestTag = "link_manager_change_replacement",
                            )
                        }
                    }

                    // Delete links only switch (FIRE-17695)
                    item(key = "replace_delete_only_toggle") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clickable(enabled = !isRunning, role = Role.Switch) {
                                        deleteLinksOnly = !deleteLinksOnly
                                    }
                                    .padding(vertical = 10.dp)
                                    .testTag("link_manager_delete_only_row"),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.link_manager_delete_links_only),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = cs.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.link_manager_delete_links_only_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                ThemedSwitch(
                                    checked = deleteLinksOnly,
                                    onCheckedChange = { if (!isRunning) deleteLinksOnly = it },
                                    enabled = !isRunning,
                                    modifier = Modifier.testTag("link_manager_delete_only_switch"),
                                )
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                        }
                    }

                    // Affected outfits & folders checkable preview list
                    item(key = "replace_affected_header") {
                        Text(
                            text = stringResource(R.string.link_manager_affected_folders, mutableMatches.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }

                    if (mutableMatches.isEmpty()) {
                        item(key = "replace_empty") {
                            EmptyStateNote(text = stringResource(R.string.link_manager_empty_replace))
                        }
                    } else {
                        item(key = "replace_affected_list") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = cs.surfaceContainerLow,
                                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    mutableMatches.forEachIndexed { index, match ->
                                        val checked = match.linkItem.id in selectedReplaceLinkIds
                                        ReplaceAffectedRow(
                                            match = match,
                                            checked = checked,
                                            enabled = !isRunning,
                                            onToggle = {
                                                selectedReplaceLinkIds = if (checked) {
                                                    selectedReplaceLinkIds - match.linkItem.id
                                                } else {
                                                    selectedReplaceLinkIds + match.linkItem.id
                                                }
                                            },
                                        )
                                        if (index < mutableMatches.lastIndex) {
                                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Subtle COF skipped info note
                    item(key = "replace_cof_note") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (protectedCount > 0) {
                                    pluralStringResource(R.plurals.link_manager_cof_skipped_note_with_count, protectedCount, protectedCount)
                                } else {
                                    stringResource(R.string.link_manager_cof_skipped_note)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }

                    item(key = "replace_bottom_spacer") { Spacer(modifier = Modifier.height(6.dp)) }
                }

                // Sticky Primary Action Footer
                StickySheetFooter {
                    val count = selectedReplaceLinks.size
                    val buttonColors = if (deleteLinksOnly) {
                        ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError,
                        )
                    } else {
                        ButtonDefaults.buttonColors(
                            containerColor = cs.primaryContainer,
                            contentColor = cs.onPrimaryContainer,
                        )
                    }
                    val label = if (deleteLinksOnly) {
                        pluralStringResource(R.plurals.link_manager_delete_cta, count, count)
                    } else {
                        pluralStringResource(R.plurals.link_manager_replace_cta, count, count)
                    }
                    ThemedButton(
                        onClick = {
                            if (deleteLinksOnly) {
                                pendingDeleteConfirm = PendingLinkDeleteConfirmation(selectedReplaceLinks)
                            } else if (validReplacement != null) {
                                launchReplace(selectedReplaceLinks, validReplacement)
                            }
                        },
                        enabled = canExecute,
                        shape = RoundedCornerShape(999.dp),
                        colors = buttonColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("link_manager_primary_cta"),
                    ) {
                        Text(text = label, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            LinkManagerTab.BROKEN_LINKS -> {
                val groupedBroken = remember(brokenLinks) {
                    brokenLinks.groupBy { it.folderBreadcrumb }
                }
                val selectedBrokenLinks = remember(brokenLinks, selectedBrokenLinkIds) {
                    brokenLinks.filter { it.isDeletableInBulk && it.linkItem.id in selectedBrokenLinkIds }
                        .map { it.linkItem }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                ) {
                    // Scope filter chips: My Outfits vs All Inventory
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedChip(
                            selected = brokenScope == BrokenLinkScope.MY_OUTFITS,
                            onClick = { brokenScope = BrokenLinkScope.MY_OUTFITS },
                            label = { Text(stringResource(R.string.link_manager_scope_my_outfits)) },
                            modifier = Modifier.testTag("link_manager_scope_my_outfits"),
                        )
                        ThemedChip(
                            selected = brokenScope == BrokenLinkScope.ALL_INVENTORY,
                            onClick = { brokenScope = BrokenLinkScope.ALL_INVENTORY },
                            label = { Text(stringResource(R.string.link_manager_scope_all_inventory)) },
                            modifier = Modifier.testTag("link_manager_scope_all_inventory"),
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (brokenLinks.isEmpty()) {
                            item(key = "broken_empty") {
                                EmptyStateNote(
                                    text = if (!isCrawlComplete) {
                                        stringResource(R.string.link_manager_empty_broken_partial)
                                    } else {
                                        stringResource(R.string.link_manager_empty_broken)
                                    },
                                )
                            }
                        } else {
                            groupedBroken.forEach { (breadcrumb, entries) ->
                                item(key = "broken_group_$breadcrumb") {
                                    Text(
                                        text = breadcrumb,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                                    )
                                }
                                items(items = entries, key = { it.linkItem.id }) { entry ->
                                    val checked = entry.linkItem.id in selectedBrokenLinkIds
                                    BrokenLinkRow(
                                        entry = entry,
                                        selected = checked,
                                        enabled = !isRunning,
                                        onToggleSelect = {
                                            if (entry.isDeletableInBulk) {
                                                selectedBrokenLinkIds = if (checked) {
                                                    selectedBrokenLinkIds - entry.linkItem.id
                                                } else {
                                                    selectedBrokenLinkIds + entry.linkItem.id
                                                }
                                            }
                                        },
                                        onReplaceSource = {
                                            source = linkManagerSourceForItem(inv, entry.linkItem)
                                            deleteLinksOnly = false
                                            activeTab = LinkManagerTab.REPLACE
                                        },
                                    )
                                }
                            }
                        }
                        item(key = "broken_bottom_spacer") { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }

                StickySheetFooter {
                    ThemedButton(
                        onClick = { pendingDeleteConfirm = PendingLinkDeleteConfirmation(selectedBrokenLinks) },
                        enabled = !isRunning && selectedBrokenLinks.isNotEmpty(),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("link_manager_broken_delete_cta"),
                    ) {
                        Text(
                            text = stringResource(R.string.link_manager_delete_selected_cta, selectedBrokenLinks.size),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    // Explicit destructive confirmation dialog for Delete links only & Broken Links bulk delete
    pendingDeleteConfirm?.let { pending ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.link_manager_confirm_delete_title),
            message = pluralStringResource(
                R.plurals.link_manager_confirm_delete_body,
                pending.links.size,
                pending.links.size,
            ),
            confirmLabel = stringResource(R.string.link_manager_confirm_delete_action),
            confirmTestTag = "link_manager_confirm_delete_ok",
            dismissTestTag = "link_manager_confirm_delete_cancel",
            onConfirm = {
                val linksToDelete = pending.links
                pendingDeleteConfirm = null
                launchDelete(linksToDelete)
            },
            onDismiss = { pendingDeleteConfirm = null },
        )
    }

    // Nested inventory item picker for Source or Replacement item
    pickerMode?.let { mode ->
        LinkManagerItemPickerSheet(
            inv = inv,
            title = if (mode == LinkManagerPickerMode.SOURCE) {
                stringResource(R.string.link_manager_picker_source_title)
            } else {
                stringResource(R.string.link_manager_picker_replacement_title)
            },
            allowLinks = mode == LinkManagerPickerMode.SOURCE,
            excludeItemId = if (mode == LinkManagerPickerMode.REPLACEMENT) source?.targetId else null,
            scanDispatcher = scanDispatcher,
            onSelect = { item ->
                if (mode == LinkManagerPickerMode.SOURCE) {
                    source = linkManagerSourceForItem(inv, item)
                } else {
                    replacementItem = item
                }
                pickerMode = null
            },
            onDismiss = { pickerMode = null },
        )
    }
}

@Composable
private fun LinkManagerSegmentedTabs(
    activeTab: LinkManagerTab,
    findCount: Int?,
    brokenCount: Int,
    onSelectTab: (LinkManagerTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(2.dp),
        ) {
            val findLabel = if (findCount != null) {
                stringResource(R.string.link_manager_tab_find_count, findCount)
            } else {
                stringResource(R.string.link_manager_tab_find)
            }
            val replaceLabel = stringResource(R.string.link_manager_tab_replace)
            val brokenLabel = if (brokenCount > 0) {
                stringResource(R.string.link_manager_tab_broken_count, brokenCount)
            } else {
                stringResource(R.string.link_manager_tab_broken)
            }

            SegmentedTabButton(
                label = findLabel,
                selected = activeTab == LinkManagerTab.FIND_LINKS,
                onClick = { onSelectTab(LinkManagerTab.FIND_LINKS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("link_manager_tab_find"),
            )
            SegmentedTabButton(
                label = replaceLabel,
                selected = activeTab == LinkManagerTab.REPLACE,
                onClick = { onSelectTab(LinkManagerTab.REPLACE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("link_manager_tab_replace"),
            )
            SegmentedTabButton(
                label = brokenLabel,
                selected = activeTab == LinkManagerTab.BROKEN_LINKS,
                onClick = { onSelectTab(LinkManagerTab.BROKEN_LINKS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("link_manager_tab_broken"),
            )
        }
    }
}

@Composable
private fun SegmentedTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val containerColor = if (selected) cs.primaryContainer else cs.surfaceContainerLow
    val contentColor = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .semantics { this.selected = selected }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun UnloadedFoldersBanner(
    unloadedCount: Int,
    crawlProgress: InventoryCrawlProgress,
    onScanRemaining: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = modifier.testTag("link_manager_unloaded_banner"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = cs.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (crawlProgress.isCrawling) {
                        stringResource(
                            R.string.link_manager_unloaded_crawling,
                            crawlProgress.loadedFolders,
                            crawlProgress.totalFolders,
                        )
                    } else {
                        pluralStringResource(R.plurals.link_manager_unloaded_warning, unloadedCount, unloadedCount)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            if (crawlProgress.isCrawling) {
                val fraction = if (crawlProgress.totalFolders > 0) {
                    (crawlProgress.loadedFolders.toFloat() / crawlProgress.totalFolders.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                ThemedButton(
                    onClick = onScanRemaining,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_scan_remaining"),
                ) {
                    Text(stringResource(R.string.link_manager_scan_remaining_folders))
                }
            }
        }
    }
}

@Composable
private fun LinkManagerProgressBanner(
    progress: LinkBulkProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.5f)),
        modifier = modifier
            .linkpointPoliteStatus()
            .testTag("link_manager_progress_banner"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(
                        R.plurals.link_manager_progress_running,
                        progress.totalFolders,
                        progress.completedFolders,
                        progress.totalFolders,
                        progress.succeededCount,
                        progress.skippedCount,
                        progress.failedCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_cancel_job"),
                ) {
                    Text(stringResource(R.string.link_manager_cancel))
                }
            }
            val fraction = if (progress.totalFolders > 0) {
                (progress.completedFolders.toFloat() / progress.totalFolders.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LinkManagerResultBanner(
    result: LinkBulkOperationResult,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val isError = result.failedCount > 0 || result.cancelled
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isError) cs.errorContainer.copy(alpha = 0.35f) else cs.primaryContainer.copy(alpha = 0.2f),
        border = BorderStroke(1.dp, if (isError) cs.error.copy(alpha = 0.6f) else cs.primary.copy(alpha = 0.4f)),
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .linkpointPoliteStatus()
            .testTag("link_manager_result_banner"),
    ) {
        Text(
            text = if (result.cancelled) {
                stringResource(
                    R.string.link_manager_status_cancelled,
                    result.succeededCount,
                    result.skippedCount,
                    result.failedCount,
                )
            } else {
                stringResource(
                    R.string.link_manager_status_done,
                    result.succeededCount,
                    result.skippedCount,
                    result.failedCount,
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun LinkManagerItemCard(
    label: String,
    title: String,
    subtitle: String,
    isFolder: Boolean,
    isBroken: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    cardTestTag: String,
    actionTestTag: String,
    accentIcon: Boolean = false,
    actionEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = onAction,
                enabled = actionEnabled,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(actionTestTag),
            ) {
                Text(actionLabel)
            }
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceContainerHigh,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(cardTestTag),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when {
                                isBroken -> cs.errorContainer.copy(alpha = 0.4f)
                                accentIcon -> cs.primaryContainer.copy(alpha = 0.2f)
                                else -> cs.surfaceContainerHighest
                            },
                        ),
                ) {
                    Icon(
                        imageVector = when {
                            isBroken -> Icons.Filled.LinkOff
                            isFolder -> Icons.Filled.Folder
                            else -> Icons.Filled.Checkroom
                        },
                        contentDescription = null,
                        tint = when {
                            isBroken -> cs.error
                            accentIcon -> cs.primary
                            else -> cs.onSurfaceVariant
                        },
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun FindLinkRow(
    match: LinkMatch,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onJump: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_manager_find_row_${match.linkItem.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                enabled = enabled && match.isMutableInBulk,
                modifier = Modifier.testTag("link_manager_find_cb_${match.linkItem.id}"),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = match.linkItem.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        match.isInCurrentOutfit -> "${match.folderBreadcrumb} · ${stringResource(R.string.link_manager_protected_cof)}"
                        match.isInLibrary -> "${match.folderBreadcrumb} · ${stringResource(R.string.link_manager_protected_library)}"
                        else -> match.folderBreadcrumb
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onJump,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("link_manager_jump_${match.linkItem.id}"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(stringResource(R.string.link_manager_jump))
            }
        }
    }
}

@Composable
private fun ReplaceAffectedRow(
    match: LinkMatch,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("link_manager_replace_row_${match.linkItem.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedCheckbox(
            checked = checked,
            onCheckedChange = { onToggle() },
            enabled = enabled,
            modifier = Modifier.testTag("link_manager_replace_cb_${match.linkItem.id}"),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = match.parentFolderName,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (match.preservesWearableLayerOrder) {
                    stringResource(R.string.link_manager_preserves_layer_order, match.folderBreadcrumb)
                } else {
                    match.folderBreadcrumb
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BrokenLinkRow(
    entry: BrokenLinkEntry,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onReplaceSource: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val reasonLabel = when (entry.reason) {
        BrokenLinkReason.NULL_OR_ZERO_TARGET -> stringResource(R.string.link_manager_broken_reason_null)
        BrokenLinkReason.SELF_OR_CYCLE -> stringResource(R.string.link_manager_broken_reason_cycle)
        BrokenLinkReason.TARGET_MISSING -> stringResource(R.string.link_manager_broken_reason_missing)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_manager_broken_row_${entry.linkItem.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedCheckbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                enabled = enabled && entry.isDeletableInBulk,
                modifier = Modifier.testTag("link_manager_broken_cb_${entry.linkItem.id}"),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.linkItem.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.isInCurrentOutfit) {
                        "$reasonLabel · ${stringResource(R.string.link_manager_protected_cof)}"
                    } else {
                        reasonLabel
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!entry.isFolderLink) {
                ThemedButton(
                    onClick = onReplaceSource,
                    enabled = enabled,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_replace_source_${entry.linkItem.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(stringResource(R.string.link_manager_replace_source))
                }
            }
        }
    }
}

@Composable
private fun StickySheetFooter(
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun EmptyStateNote(text: String) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkManagerItemPickerSheet(
    inv: InventoryState,
    title: String,
    allowLinks: Boolean,
    excludeItemId: UUID?,
    scanDispatcher: CoroutineDispatcher,
    onSelect: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var candidates by remember { mutableStateOf<List<Pair<InventoryItem, String>>>(emptyList()) }

    LaunchedEffect(inv, query, allowLinks, excludeItemId) {
        val q = query.trim().lowercase()
        candidates = withContext(scanDispatcher) {
            val breadcrumbCache = HashMap<UUID, String>()
            val out = ArrayList<Pair<InventoryItem, String>>()
            for ((_, items) in inv.items) {
                for (item in items) {
                    if (!allowLinks && item.isLink) continue
                    if (excludeItemId != null && item.id == excludeItemId) continue
                    if (inv.isItemInTrash(item) || inv.isItemInCurrentOutfit(item)) continue
                    if (q.isNotEmpty() && !item.name.lowercase().contains(q)) continue
                    val crumb = breadcrumbCache.getOrPut(item.parentId) {
                        InventoryLinkScanner.folderBreadcrumb(inv, item.parentId)
                    }
                    out += item to crumb
                    if (out.size >= 200) break
                }
                if (out.size >= 200) break
            }
            out.sortBy { it.first.name.lowercase() }
            out
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = title,
        modifier = Modifier.testTag("link_manager_item_picker_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("link_manager_picker_close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.link_manager_close_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            ThemedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.link_manager_picker_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_manager_picker_search"),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (candidates.isEmpty()) {
                    item(key = "picker_empty") {
                        EmptyStateNote(text = stringResource(R.string.link_manager_picker_empty))
                    }
                } else {
                    items(items = candidates, key = { it.first.id }) { (item, breadcrumb) ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = cs.surfaceContainerLow,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clickable(role = Role.Button) { onSelect(item) }
                                .testTag("link_manager_picker_item_${item.id}"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Inventory2,
                                    contentDescription = null,
                                    tint = cs.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = breadcrumb,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
