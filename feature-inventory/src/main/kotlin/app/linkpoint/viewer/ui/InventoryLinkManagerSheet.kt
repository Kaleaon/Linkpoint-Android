package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkBulkFailureKind
import app.linkpoint.core.inventory.LinkBulkOperationError
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.linkpointHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class LinkBulkAttemptMode {
    DELETE,
    REPLACE,
}

data class LinkBulkAttempt(
    val mode: LinkBulkAttemptMode,
    val linkIds: List<UUID>,
    val replacementTargetId: UUID? = null,
)

const val LINK_MANAGER_SAVED_UUID_CAP: Int = 512
const val LINK_SCAN_DEBOUNCE_MS: Long = 300L

val LinkManagerUuidSetSaver: Saver<Set<UUID>, LongArray> = Saver(
    save = { set ->
        val count = minOf(set.size, LINK_MANAGER_SAVED_UUID_CAP)
        val packed = LongArray(count * 2)
        var index = 0
        for (uuid in set) {
            if (index >= count) break
            packed[index * 2] = uuid.mostSignificantBits
            packed[index * 2 + 1] = uuid.leastSignificantBits
            index++
        }
        packed
    },
    restore = { saved ->
        val pairCount = minOf(saved.size / 2, LINK_MANAGER_SAVED_UUID_CAP)
        val restored = LinkedHashSet<UUID>(pairCount)
        for (i in 0 until pairCount) {
            val _ = restored.add(UUID(saved[i * 2], saved[i * 2 + 1]))
        }
        restored
    },
)

private val LinkManagerNullableUuidSaver: Saver<UUID?, Any> = Saver(
    save = { uuid -> uuid?.toString() ?: "" },
    restore = { saved ->
        (saved as? String)?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { UUID.fromString(raw) }.getOrNull()
        }
    },
)

val LinkManagerSourceSaver: Saver<LinkManagerSource?, Any> = Saver(
    save = { src ->
        if (src == null) {
            emptyList<Any>()
        } else {
            listOf(
                src.targetId.toString(),
                src.displayName,
                src.folderBreadcrumb,
                src.isFolder,
                src.isBrokenSource,
                src.assetType,
            )
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 6) return@Saver null
        val targetIdStr = list[0] as? String ?: return@Saver null
        val targetId = runCatching { UUID.fromString(targetIdStr) }.getOrNull() ?: return@Saver null
        val displayName = list[1] as? String ?: return@Saver null
        val folderBreadcrumb = list[2] as? String ?: return@Saver null
        val isFolder = list[3] as? Boolean ?: return@Saver null
        val isBrokenSource = list[4] as? Boolean ?: return@Saver null
        val assetType = (list[5] as? Number)?.toInt() ?: return@Saver null
        LinkManagerSource(
            targetId = targetId,
            displayName = displayName,
            folderBreadcrumb = folderBreadcrumb,
            isFolder = isFolder,
            isBrokenSource = isBrokenSource,
            assetType = assetType,
        )
    },
)

val LinkManagerLaunchRequestSaver: Saver<LinkManagerLaunchRequest?, Any> = Saver(
    save = { req ->
        if (req == null) {
            emptyList<Any>()
        } else {
            val out = ArrayList<Any>(9)
            out.add(req.initialTab.name)
            out.add(req.initialBrokenScope.name)
            val src = req.source
            if (src == null) {
                out.add(false)
            } else {
                out.add(true)
                out.add(src.targetId.toString())
                out.add(src.displayName)
                out.add(src.folderBreadcrumb)
                out.add(src.isFolder)
                out.add(src.isBrokenSource)
                out.add(src.assetType)
            }
            out
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 3) return@Saver null
        val tabName = list[0] as? String ?: return@Saver null
        val scopeName = list[1] as? String ?: return@Saver null
        val hasSource = list[2] as? Boolean ?: return@Saver null
        val initialTab = runCatching { LinkManagerTab.valueOf(tabName) }.getOrNull() ?: return@Saver null
        val initialBrokenScope = runCatching { BrokenLinkScope.valueOf(scopeName) }.getOrNull() ?: return@Saver null
        val source = if (hasSource) {
            if (list.size < 9) return@Saver null
            val targetIdStr = list[3] as? String ?: return@Saver null
            val targetId = runCatching { UUID.fromString(targetIdStr) }.getOrNull() ?: return@Saver null
            val displayName = list[4] as? String ?: return@Saver null
            val folderBreadcrumb = list[5] as? String ?: return@Saver null
            val isFolder = list[6] as? Boolean ?: return@Saver null
            val isBrokenSource = list[7] as? Boolean ?: return@Saver null
            val assetType = (list[8] as? Number)?.toInt() ?: return@Saver null
            LinkManagerSource(
                targetId = targetId,
                displayName = displayName,
                folderBreadcrumb = folderBreadcrumb,
                isFolder = isFolder,
                isBrokenSource = isBrokenSource,
                assetType = assetType,
            )
        } else {
            null
        }
        LinkManagerLaunchRequest(
            initialTab = initialTab,
            source = source,
            initialBrokenScope = initialBrokenScope,
        )
    },
)

fun computeRetryableLinks(
    inv: InventoryState,
    attempt: LinkBulkAttempt,
): Pair<List<InventoryItem>, InventoryItem?> = when (attempt.mode) {
    LinkBulkAttemptMode.DELETE -> {
        val remaining = attempt.linkIds.mapNotNull { id ->
            val item = inv.findItem(id) ?: return@mapNotNull null
            if (!item.isLink || inv.isItemInTrash(item) || inv.isItemInCurrentOutfit(item) || inv.isLibraryItem(item)) {
                return@mapNotNull null
            }
            item
        }
        remaining to null
    }

    LinkBulkAttemptMode.REPLACE -> {
        val target = attempt.replacementTargetId?.let(inv::findItem)?.takeIf { !it.isLink }
        if (target == null) {
            emptyList<InventoryItem>() to null
        } else {
            val remaining = attempt.linkIds.mapNotNull { id ->
                val item = inv.findItem(id) ?: return@mapNotNull null
                if (item.assetType != InventoryActionLogic.ASSET_LINK ||
                    inv.isItemInTrash(item) ||
                    inv.isItemInCurrentOutfit(item) ||
                    inv.isLibraryItem(item)
                ) {
                    return@mapNotNull null
                }
                if (inv.linkTargetId(item) == target.id) {
                    return@mapNotNull null
                }
                item
            }
            remaining to target
        }
    }
}

/** Build a [LinkManagerSource] from an inventory item or link in [state]. */
fun linkManagerSourceForItem(
    state: InventoryState,
    item: InventoryItem,
    defaultRootLabel: String = "",
    defaultFolderLabel: String = "",
): LinkManagerSource {
    if (item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER) {
        val linkedFolderId = state.resolveLinkedFolderId(item)
        if (linkedFolderId != null) {
            return linkManagerSourceForFolder(
                state = state,
                folderId = linkedFolderId,
                defaultRootLabel = defaultRootLabel,
                defaultFolderLabel = defaultFolderLabel,
            )
        }
        return LinkManagerSource(
            targetId = item.assetId ?: item.id,
            displayName = item.name,
            folderBreadcrumb = InventoryLinkScanner.folderBreadcrumb(state, item.parentId),
            isFolder = true,
            isBrokenSource = true,
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
        )
    }
    val resolved = if (item.isLink) state.resolveItem(item) else item
    val isBrokenLink = item.isLink && item.assetType == InventoryActionLogic.ASSET_LINK && resolved.id == item.id
    val targetId = if (item.assetType == InventoryActionLogic.ASSET_LINK) {
        state.linkTargetId(item)
    } else {
        item.id
    }
    val breadcrumb = if (isBrokenLink) {
        InventoryLinkScanner.folderBreadcrumb(state, item.parentId)
    } else {
        InventoryLinkScanner.folderBreadcrumb(state, resolved.parentId)
    }
    return LinkManagerSource(
        targetId = targetId,
        displayName = if (isBrokenLink) item.name else resolved.name.ifBlank { item.name },
        folderBreadcrumb = breadcrumb,
        isFolder = false,
        isBrokenSource = isBrokenLink,
        assetType = if (isBrokenLink) item.assetType else state.effectiveAssetType(resolved),
    )
}

/** Build a [LinkManagerSource] from an inventory folder in [state]. */
fun linkManagerSourceForFolder(
    state: InventoryState,
    folderId: UUID,
    defaultRootLabel: String = "",
    defaultFolderLabel: String = "",
): LinkManagerSource {
    val folder = state.folders[folderId]
    val parentBreadcrumb = folder?.parentId?.let { InventoryLinkScanner.folderBreadcrumb(state, it) } ?: defaultRootLabel
    return LinkManagerSource(
        targetId = folderId,
        displayName = folder?.name?.ifBlank { defaultFolderLabel } ?: defaultFolderLabel,
        folderBreadcrumb = parentBreadcrumb,
        isFolder = true,
        isBrokenSource = false,
        assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
    )
}

/** Link row columns for the resolved sheet spec: two at studio widths, else one. */
fun linkManagerColumnCount(twoColumn: Boolean): Int = if (twoColumn) 2 else 1

/**
 * Maximum item count rendered non-lazily inside a unified-scroll [Column] for dynamic inventory
 * link lists before falling back to a bounded [LazyColumn] so large inventories stay responsive.
 */
const val LINK_MANAGER_UNIFIED_NON_LAZY_CAP: Int = 80
val LINK_MANAGER_UNIFIED_BOUNDED_LIST_MIN_HEIGHT = 120.dp
val LINK_MANAGER_UNIFIED_BOUNDED_LIST_MAX_HEIGHT = 320.dp

/**
 * Unified modal Link Manager bottom sheet built on [ThemedBottomSheet] with Find Links, Replace,
 * and Broken Links tabs, on-demand background scanning, and safe cancellable batch operations.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryLinkManagerSheet(
    host: ViewerHost,
    request: LinkManagerLaunchRequest,
    onJumpToLink: (linkItem: InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(FeatureInventoryR.string.link_manager_title),
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 160.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        modifier = modifier.testTag("inventory_link_manager_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        RlvaInventoryGate(
            host = host,
            title = stringResource(FeatureInventoryR.string.link_manager_title),
            lockedTestTag = "inventory_link_manager_rlva_locked",
            embeddedInSheet = true,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
        ) {
            val inv by session.inventory.collectAsStateWithLifecycle()
            val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
            val sheetSpec = LocalAdaptiveSheetSpec.current
            InventoryLinkManagerSheetContent(
                inv = inv,
                crawlProgress = crawlProgress,
                request = request,
                onScanRemainingFolders = {
                    if (!host.rlvaEnabled.value || session.rlva.canOpenInventory()) {
                        session.startInventoryCrawl(essentialOnly = false, includeLibrary = true)
                    }
                },
                onJumpToLink = { link ->
                    if (!host.rlvaEnabled.value || session.rlva.canOpenInventory()) {
                        onDismiss()
                        onJumpToLink(link)
                    }
                },
                onReplaceLinks = { links, replacement, onProgress ->
                    if (host.rlvaEnabled.value && !session.rlva.canOpenInventory()) {
                        LinkBulkOperationResult(
                            succeededCount = 0,
                            skippedCount = links.size,
                            failedCount = 0,
                            cancelled = true,
                            affectedFolderIds = emptySet(),
                        )
                    } else {
                        session.replaceInventoryLinksAsync(
                            links = links,
                            replacementTarget = replacement,
                            onProgress = onProgress,
                        )
                    }
                },
                onDeleteLinks = { links, onProgress ->
                    if (host.rlvaEnabled.value && !session.rlva.canOpenInventory()) {
                        LinkBulkOperationResult(
                            succeededCount = 0,
                            skippedCount = links.size,
                            failedCount = 0,
                            cancelled = true,
                            affectedFolderIds = emptySet(),
                        )
                    } else {
                        session.deleteInventoryLinksAsync(links = links, onProgress = onProgress)
                    }
                },
                onDismiss = onDismiss,
                twoColumn = sheetSpec.twoColumn,
            )
        }
    }
}

@Composable
fun InventoryLinkManagerSheetContent(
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
    twoColumn: Boolean = LocalAdaptiveSheetSpec.current.twoColumn,
    findAllLinks: (InventoryState, UUID, () -> Boolean) -> List<LinkMatch> = InventoryLinkScanner::findAllLinks,
    findBrokenLinks: (InventoryState, BrokenLinkScope, Boolean, () -> Boolean) -> List<BrokenLinkEntry> =
        InventoryLinkScanner::findBrokenLinks,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val columnCount = linkManagerColumnCount(twoColumn)

    var activeTab by rememberSaveable(request) { mutableStateOf(request.initialTab) }
    var source by rememberSaveable(request, stateSaver = LinkManagerSourceSaver) { mutableStateOf(request.source) }
    var replacementItemId by rememberSaveable(request, stateSaver = LinkManagerNullableUuidSaver) { mutableStateOf<UUID?>(null) }
    val replacementItem = remember(inv, replacementItemId) { replacementItemId?.let(inv::findItem) }
    var deleteLinksOnly by rememberSaveable(request) { mutableStateOf(false) }
    var brokenScope by rememberSaveable(request) { mutableStateOf(request.initialBrokenScope) }

    var linkMatches by remember { mutableStateOf<List<LinkMatch>>(emptyList()) }
    var scannedFindSourceId by remember { mutableStateOf<UUID?>(null) }
    var brokenLinks by remember { mutableStateOf<List<BrokenLinkEntry>>(emptyList()) }
    var hasScannedBrokenLinks by remember { mutableStateOf(false) }
    var selectedFindLinkIds by rememberSaveable(stateSaver = LinkManagerUuidSetSaver) { mutableStateOf<Set<UUID>>(emptySet()) }
    var replaceSelectionDefaultAll by rememberSaveable(request) { mutableStateOf(true) }
    var replaceSelectionDeltaIds by rememberSaveable(stateSaver = LinkManagerUuidSetSaver) { mutableStateOf<Set<UUID>>(emptySet()) }
    var initializedReplaceSourceId by rememberSaveable(request, stateSaver = LinkManagerNullableUuidSaver) {
        mutableStateOf<UUID?>(null)
    }
    var selectedBrokenLinkIds by rememberSaveable(stateSaver = LinkManagerUuidSetSaver) { mutableStateOf<Set<UUID>>(emptySet()) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var bulkProgress by remember { mutableStateOf<LinkBulkProgress?>(null) }
    var lastResult by remember { mutableStateOf<LinkBulkOperationResult?>(null) }
    var lastAttempt by remember(request) { mutableStateOf<LinkBulkAttempt?>(null) }
    var pendingDeleteConfirmSource by rememberSaveable(request) { mutableStateOf<LinkManagerTab?>(null) }
    val pendingDeleteConfirmLinks = remember(
        pendingDeleteConfirmSource,
        linkMatches,
        brokenLinks,
        selectedFindLinkIds,
        replaceSelectionDefaultAll,
        replaceSelectionDeltaIds,
        selectedBrokenLinkIds,
    ) {
        when (pendingDeleteConfirmSource) {
            LinkManagerTab.FIND_LINKS -> {
                linkMatches
                    .filter { it.isMutableInBulk && it.linkItem.id in selectedFindLinkIds }
                    .map { it.linkItem }
                    .takeIf { it.isNotEmpty() }
            }

            LinkManagerTab.REPLACE -> {
                linkMatches
                    .filter {
                        it.isMutableInBulk && if (replaceSelectionDefaultAll) {
                            it.linkItem.id !in replaceSelectionDeltaIds
                        } else {
                            it.linkItem.id in replaceSelectionDeltaIds
                        }
                    }
                    .map { it.linkItem }
                    .takeIf { it.isNotEmpty() }
            }

            LinkManagerTab.BROKEN_LINKS -> {
                brokenLinks
                    .filter { it.isDeletableInBulk && it.linkItem.id in selectedBrokenLinkIds }
                    .map { it.linkItem }
                    .takeIf { it.isNotEmpty() }
            }

            null -> null
        }
    }
    var pickerMode by rememberSaveable { mutableStateOf<LinkManagerPickerMode?>(null) }

    val isRunning = activeJob?.isActive == true
    val isCrawlComplete = InventoryActionLogic.isFullCrawlComplete(inv, crawlProgress)
    val isCrawling = crawlProgress.isCrawling
    val isFindOrReplaceTab = activeTab == LinkManagerTab.FIND_LINKS || activeTab == LinkManagerTab.REPLACE
    val isBrokenTab = activeTab == LinkManagerTab.BROKEN_LINKS

    // On-demand reverse-link scan gated on Find Links / Replace tabs and debounced during crawls.
    val sourceTargetId = source?.targetId
    var lastFindTabActive by remember { mutableStateOf(false) }
    var lastFindSourceId by remember { mutableStateOf(sourceTargetId) }
    LaunchedEffect(isFindOrReplaceTab, inv, sourceTargetId, isCrawling) {
        if (!isFindOrReplaceTab) {
            lastFindTabActive = false
            return@LaunchedEffect
        }
        val tabSwitchedToFindOrReplace = !lastFindTabActive
        val sourceChanged = lastFindSourceId != sourceTargetId
        lastFindTabActive = true
        lastFindSourceId = sourceTargetId

        val currentSourceId = sourceTargetId
        if (currentSourceId == null) {
            linkMatches = emptyList()
            scannedFindSourceId = null
            initializedReplaceSourceId = null
            replaceSelectionDefaultAll = true
            replaceSelectionDeltaIds = emptySet()
            selectedFindLinkIds = emptySet()
            return@LaunchedEffect
        }

        if (isCrawling && !tabSwitchedToFindOrReplace && !sourceChanged) {
            delay(LINK_SCAN_DEBOUNCE_MS)
        }
        val scannedMatches = withContext(scanDispatcher) {
            val ctx = coroutineContext
            findAllLinks(inv, currentSourceId) { ctx.isActive }
        }
        linkMatches = scannedMatches
        scannedFindSourceId = currentSourceId
        if (initializedReplaceSourceId != currentSourceId) {
            replaceSelectionDefaultAll = true
            replaceSelectionDeltaIds = emptySet()
            initializedReplaceSourceId = currentSourceId
        }
        if (replaceSelectionDeltaIds.isNotEmpty() || selectedFindLinkIds.isNotEmpty()) {
            val mutableMatchIds = scannedMatches.filter { it.isMutableInBulk }.mapTo(LinkedHashSet()) { it.linkItem.id }
            if (replaceSelectionDeltaIds.isNotEmpty()) {
                replaceSelectionDeltaIds = replaceSelectionDeltaIds.intersect(mutableMatchIds)
            }
            if (selectedFindLinkIds.isNotEmpty()) {
                selectedFindLinkIds = selectedFindLinkIds.intersect(mutableMatchIds)
            }
        }
    }

    // On-demand broken-link scan gated on the Broken Links tab and debounced during crawls.
    var lastBrokenTabActive by remember { mutableStateOf(false) }
    var lastBrokenScope by remember { mutableStateOf(brokenScope) }
    LaunchedEffect(isBrokenTab, inv, brokenScope, isCrawlComplete, isCrawling) {
        if (!isBrokenTab) {
            lastBrokenTabActive = false
            return@LaunchedEffect
        }
        val tabSwitchedToBroken = !lastBrokenTabActive
        val scopeChanged = lastBrokenScope != brokenScope
        lastBrokenTabActive = true
        lastBrokenScope = brokenScope

        if (isCrawling && !tabSwitchedToBroken && !scopeChanged) {
            delay(LINK_SCAN_DEBOUNCE_MS)
        }
        val scannedBroken = withContext(scanDispatcher) {
            val ctx = coroutineContext
            findBrokenLinks(inv, brokenScope, isCrawlComplete) { ctx.isActive }
        }
        brokenLinks = scannedBroken
        hasScannedBrokenLinks = true
        if (selectedBrokenLinkIds.isNotEmpty()) {
            val deletableBrokenIds = scannedBroken.filter { it.isDeletableInBulk }.mapTo(LinkedHashSet()) { it.linkItem.id }
            selectedBrokenLinkIds = selectedBrokenLinkIds.intersect(deletableBrokenIds)
        }
    }

    val context = LocalContext.current

    fun launchDelete(links: List<InventoryItem>) {
        if (isRunning || links.isEmpty()) return
        lastAttempt = LinkBulkAttempt(
            mode = LinkBulkAttemptMode.DELETE,
            linkIds = links.map { it.id },
        )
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
                    errors = listOf(
                        LinkBulkOperationError(
                            kind = LinkBulkFailureKind.UNEXPECTED_DELETE_FAILED,
                            detail = e.toUserFacingError(
                                context = context,
                                fallbackResId = UiComponentsR.string.link_manager_error_unexpected_delete,
                                logTag = "InventoryLinkManagerSheet",
                            ),
                        ),
                    ),
                )
            } finally {
                bulkProgress = null
                activeJob = null
            }
        }
    }

    fun launchReplace(links: List<InventoryItem>, target: InventoryItem) {
        if (isRunning || links.isEmpty()) return
        lastAttempt = LinkBulkAttempt(
            mode = LinkBulkAttemptMode.REPLACE,
            linkIds = links.map { it.id },
            replacementTargetId = target.id,
        )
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
                    errors = listOf(
                        LinkBulkOperationError(
                            kind = LinkBulkFailureKind.UNEXPECTED_REPLACE_FAILED,
                            detail = e.toUserFacingError(
                                context = context,
                                fallbackResId = UiComponentsR.string.link_manager_error_unexpected_replace,
                                logTag = "InventoryLinkManagerSheet",
                            ),
                        ),
                    ),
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
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(FeatureInventoryR.string.link_manager_title),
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
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(FeatureInventoryR.string.link_manager_close_cd),
                    tint = cs.onSurfaceVariant,
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // 2. Three-option Segmented Tab Bar
        LinkManagerSegmentedTabs(
            activeTab = activeTab,
            findCount = if (source != null && scannedFindSourceId == source?.targetId) linkMatches.size else null,
            brokenCount = if (hasScannedBrokenLinks) brokenLinks.size else 0,
            onSelectTab = { newTab ->
                if (newTab != activeTab) {
                    pendingDeleteConfirmSource = null
                    activeTab = newTab
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
        )

        // 3. Inline Warning Banner when any personal or Library folder remains unloaded
        val totalUnloadedCount = inv.unloadedFolderCount + inv.unloadedLibraryFolderCount
        if (totalUnloadedCount > 0) {
            UnloadedFoldersBanner(
                unloadedCount = totalUnloadedCount,
                crawlProgress = crawlProgress,
                onScanRemaining = onScanRemainingFolders,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }

        // 4. Bulk Operation Progress / Result Status Banner
        bulkProgress?.let { progress ->
            LinkManagerProgressBanner(
                progress = progress,
                onCancel = { activeJob?.cancel() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }
        if (bulkProgress == null) {
            lastResult?.let { result ->
                val retryPlan = remember(inv, lastAttempt, result) {
                    val attempt = lastAttempt
                    if (attempt != null && (result.failedCount > 0 || result.cancelled)) {
                        computeRetryableLinks(inv, attempt)
                    } else {
                        emptyList<InventoryItem>() to null
                    }
                }
                val retryLinks = retryPlan.first
                val retryTarget = retryPlan.second
                val retryAction: (() -> Unit)? = when {
                    isRunning || retryLinks.isEmpty() -> null

                    lastAttempt?.mode == LinkBulkAttemptMode.DELETE -> {
                        { launchDelete(retryLinks) }
                    }

                    lastAttempt?.mode == LinkBulkAttemptMode.REPLACE && retryTarget != null -> {
                        { launchReplace(retryLinks, retryTarget) }
                    }

                    else -> null
                }
                LinkManagerResultBanner(
                    result = result,
                    onRetryFailed = retryAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                        .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                )
            }
        }

        // 5. Tab Content Body
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        when (activeTab) {
            LinkManagerTab.FIND_LINKS -> {
                val mutableMatches = remember(linkMatches) { linkMatches.filter { it.isMutableInBulk } }
                val selectedFindLinks = remember(mutableMatches, selectedFindLinkIds) {
                    mutableMatches.filter { it.linkItem.id in selectedFindLinkIds }.map { it.linkItem }
                }

                val density = LocalLinkpointLook.current.densityTokens
                val cardStackSpacing = LocalLinkpointLook.current.cardStackSpacing
                val bottomSpacerHeight = LocalLinkpointDensity.current.itemSpacing
                val sourceCard: @Composable () -> Unit = {
                    LinkManagerItemCard(
                        label = stringResource(FeatureInventoryR.string.link_manager_source_item),
                        title = source?.displayName ?: stringResource(FeatureInventoryR.string.link_manager_choose_source),
                        subtitle = source?.let { src ->
                            if (src.isBrokenSource) {
                                pluralStringResource(FeatureInventoryR.plurals.link_manager_source_broken_summary, linkMatches.size, linkMatches.size)
                            } else {
                                pluralStringResource(FeatureInventoryR.plurals.link_manager_source_summary, linkMatches.size, src.folderBreadcrumb, linkMatches.size)
                            }
                        } ?: stringResource(FeatureInventoryR.string.link_manager_empty_find_no_source),
                        isFolder = source?.isFolder == true,
                        isBroken = source?.isBrokenSource == true,
                        actionLabel = stringResource(FeatureInventoryR.string.link_manager_change),
                        onAction = { pickerMode = LinkManagerPickerMode.SOURCE },
                        cardTestTag = "link_manager_find_source_card",
                        actionTestTag = "link_manager_find_change_source",
                    )
                }
                val renderSingleMatch: @Composable (LinkMatch, Modifier) -> Unit = { match, rowModifier ->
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
                        modifier = rowModifier,
                    )
                }
                val renderChunkedRow: @Composable (List<LinkMatch>) -> Unit = { rowMatches ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        rowMatches.forEach { match ->
                            renderSingleMatch(match, Modifier.weight(1f))
                        }
                        if (rowMatches.size < columnCount) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                val latestSourceCard by rememberUpdatedState(sourceCard)
                val movableSourceCard = remember {
                    movableContentOf { latestSourceCard() }
                }
                if (unifiedScroll && linkMatches.size <= LINK_MANAGER_UNIFIED_NON_LAZY_CAP) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.screenPadding),
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                    ) {
                        movableSourceCard()
                        if (source == null) {
                            EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_find_no_source))
                        } else if (linkMatches.isEmpty()) {
                            EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_find))
                        } else if (columnCount == 1) {
                            for (match in linkMatches) {
                                key(match.linkItem.id) {
                                    renderSingleMatch(match, Modifier)
                                }
                            }
                        } else {
                            for (rowMatches in linkMatches.chunked(columnCount)) {
                                key(rowMatches.first().linkItem.id) {
                                    renderChunkedRow(rowMatches)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(bottomSpacerHeight))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (unifiedScroll) {
                                    Modifier.heightIn(
                                        min = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MIN_HEIGHT,
                                        max = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MAX_HEIGHT,
                                    )
                                } else {
                                    Modifier.weight(1f, fill = false)
                                },
                            )
                            .padding(horizontal = density.screenPadding),
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                    ) {
                        item(key = "find_source_card") {
                            movableSourceCard()
                        }

                        if (source == null) {
                            item(key = "find_empty_no_source") {
                                EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_find_no_source))
                            }
                        } else if (linkMatches.isEmpty()) {
                            item(key = "find_empty") {
                                EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_find))
                            }
                        } else if (columnCount == 1) {
                            items(items = linkMatches, key = { it.linkItem.id }) { match ->
                                renderSingleMatch(match, Modifier)
                            }
                        } else {
                            items(
                                items = linkMatches.chunked(columnCount),
                                key = { it.first().linkItem.id },
                            ) { rowMatches ->
                                renderChunkedRow(rowMatches)
                            }
                        }
                        item(key = "find_bottom_spacer") { Spacer(modifier = Modifier.height(bottomSpacerHeight)) }
                    }
                }

                // Sticky Footer for Find Links multi-select deletion
                if (selectedFindLinks.isNotEmpty()) {
                    StickySheetFooter {
                        ThemedButton(
                            onClick = { pendingDeleteConfirmSource = LinkManagerTab.FIND_LINKS },
                            enabled = !isRunning,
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
                                text = stringResource(FeatureInventoryR.string.link_manager_delete_selected_cta, selectedFindLinks.size),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            LinkManagerTab.REPLACE -> {
                LinkManagerReplaceTab(
                    columnCount = columnCount,
                    inv = inv,
                    source = source,
                    replacementItem = replacementItem,
                    deleteLinksOnly = deleteLinksOnly,
                    linkMatches = linkMatches,
                    replaceSelectionDefaultAll = replaceSelectionDefaultAll,
                    replaceSelectionDeltaIds = replaceSelectionDeltaIds,
                    isRunning = isRunning,
                    onPickSource = { pickerMode = LinkManagerPickerMode.SOURCE },
                    onPickReplacement = { pickerMode = LinkManagerPickerMode.REPLACEMENT },
                    onDeleteLinksOnlyChange = { deleteLinksOnly = it },
                    onToggleLinkSelection = { linkId, checked ->
                        if (replaceSelectionDefaultAll) {
                            val nextExcluded = if (checked) {
                                replaceSelectionDeltaIds + linkId
                            } else {
                                replaceSelectionDeltaIds - linkId
                            }
                            val anyRemainingSelected = linkMatches.any {
                                it.isMutableInBulk && it.linkItem.id !in nextExcluded
                            }
                            if (anyRemainingSelected) {
                                replaceSelectionDeltaIds = nextExcluded
                            } else {
                                replaceSelectionDefaultAll = false
                                replaceSelectionDeltaIds = emptySet()
                            }
                        } else {
                            val nextIncluded = if (checked) {
                                replaceSelectionDeltaIds - linkId
                            } else {
                                replaceSelectionDeltaIds + linkId
                            }
                            val allMutableSelected = linkMatches.any { it.isMutableInBulk } &&
                                linkMatches.all { !it.isMutableInBulk || it.linkItem.id in nextIncluded }
                            if (allMutableSelected) {
                                replaceSelectionDefaultAll = true
                                replaceSelectionDeltaIds = emptySet()
                            } else {
                                replaceSelectionDeltaIds = nextIncluded
                            }
                        }
                    },
                    onRequestDelete = { _ -> pendingDeleteConfirmSource = LinkManagerTab.REPLACE },
                    onLaunchReplace = { links, target -> launchReplace(links, target) },
                )
            }

            LinkManagerTab.BROKEN_LINKS -> {
                LinkManagerBrokenLinksTab(
                    columnCount = columnCount,
                    brokenLinks = brokenLinks,
                    brokenScope = brokenScope,
                    selectedBrokenLinkIds = selectedBrokenLinkIds,
                    isCrawlComplete = isCrawlComplete,
                    isRunning = isRunning,
                    onBrokenScopeChange = { brokenScope = it },
                    onToggleBrokenSelection = { linkId, checked ->
                        selectedBrokenLinkIds = if (checked) {
                            selectedBrokenLinkIds - linkId
                        } else {
                            selectedBrokenLinkIds + linkId
                        }
                    },
                    onReplaceSource = { linkItem ->
                        pendingDeleteConfirmSource = null
                        source = linkManagerSourceForItem(inv, linkItem)
                        deleteLinksOnly = false
                        activeTab = LinkManagerTab.REPLACE
                    },
                    onRequestDelete = { _ -> pendingDeleteConfirmSource = LinkManagerTab.BROKEN_LINKS },
                )
            }
        }
    }

    // Explicit destructive confirmation dialog for Delete links only & Broken Links bulk delete
    pendingDeleteConfirmLinks?.let { pendingLinks ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureInventoryR.string.link_manager_confirm_delete_title),
            message = pluralStringResource(
                FeatureInventoryR.plurals.link_manager_confirm_delete_body,
                pendingLinks.size,
                pendingLinks.size,
            ),
            confirmLabel = stringResource(FeatureInventoryR.string.link_manager_confirm_delete_action),
            confirmTestTag = "link_manager_confirm_delete_ok",
            dismissTestTag = "link_manager_confirm_delete_cancel",
            onConfirm = {
                pendingDeleteConfirmSource = null
                launchDelete(pendingLinks)
            },
            onDismiss = { pendingDeleteConfirmSource = null },
        )
    }

    // Nested inventory item picker for Source or Replacement item
    pickerMode?.let { mode ->
        val allowFolderLinks = mode == LinkManagerPickerMode.SOURCE &&
            (activeTab != LinkManagerTab.REPLACE || deleteLinksOnly)
        LinkManagerItemPickerSheet(
            inv = inv,
            title = if (mode == LinkManagerPickerMode.SOURCE) {
                stringResource(FeatureInventoryR.string.link_manager_picker_source_title)
            } else {
                stringResource(FeatureInventoryR.string.link_manager_picker_replacement_title)
            },
            allowLinks = mode == LinkManagerPickerMode.SOURCE,
            allowFolderLinks = allowFolderLinks,
            allowLibraryItems = mode == LinkManagerPickerMode.SOURCE,
            excludeItemId = if (mode == LinkManagerPickerMode.REPLACEMENT) source?.targetId else null,
            scanDispatcher = scanDispatcher,
            onSelect = { item ->
                if (mode == LinkManagerPickerMode.SOURCE) {
                    pendingDeleteConfirmSource = null
                    source = linkManagerSourceForItem(inv, item)
                } else {
                    replacementItemId = item.id
                }
                pickerMode = null
            },
            onDismiss = { pickerMode = null },
        )
    }
}
