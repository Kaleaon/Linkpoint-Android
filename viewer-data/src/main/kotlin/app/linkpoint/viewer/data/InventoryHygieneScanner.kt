package app.linkpoint.viewer.data

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import java.util.Locale
import java.util.UUID

/**
 * Single copy inside a [DuplicateAssetGroup] annotated with safety and reference metadata.
 */
data class DuplicateAssetCopy(
    val item: InventoryItem,
    val folderBreadcrumb: String,
    val canCopy: Boolean,
    val isWorn: Boolean,
    val isInUserProtectedFolder: Boolean,
    val reverseLinkCount: Int,
    val outfitLinkCount: Int,
    val isRecommendedKeep: Boolean,
    val isLockedFromTrash: Boolean,
    val isAutoSelectedForTrash: Boolean,
)

/**
 * Group of two or more non-link personal inventory items sharing the same valid non-zero
 * [InventoryItem.assetId].
 */
data class DuplicateAssetGroup(
    val assetId: UUID,
    val displayName: String,
    val assetType: Int,
    val copies: List<DuplicateAssetCopy>,
    val recommendedKeepItemId: UUID,
    val defaultSurplusItemIds: List<UUID>,
) {
    val copyCount: Int
        get() = copies.size

    val trashableSurplusCount: Int
        get() = defaultSurplusItemIds.size
}

/**
 * Empty personal folder eligible for safe Trash cleanup.
 */
data class EmptyFolderEntry(
    val folder: InventoryFolder,
    val folderBreadcrumb: String,
    val isNestedUnderEmptyParent: Boolean,
    val nestedEmptyChildCount: Int,
)

/**
 * Personal folder ranked by recursive descendant item count for the Folder Bloat view.
 */
data class FolderBloatEntry(
    val folder: InventoryFolder,
    val folderBreadcrumb: String,
    val directItemCount: Int,
    val totalDescendantItemCount: Int,
    val totalDescendantFolderCount: Int,
)

/**
 * Demo folder or item detected across the personal inventory tree.
 */
data class DemoHygieneEntry(
    val id: UUID,
    val isFolder: Boolean,
    val folder: InventoryFolder? = null,
    val item: InventoryItem? = null,
    val name: String,
    val folderBreadcrumb: String,
    val isWornOrHasWornDescendant: Boolean = false,
    val isProtected: Boolean = false,
) {
    val isLockedFromTrash: Boolean
        get() = isWornOrHasWornDescendant || isProtected
}

/**
 * Per-category output caps for [InventoryHygieneScanner.scan], scaled by [DeviceTier] so
 * constrained devices stay within tighter memory budgets while still reporting exact totals.
 */
data class InventoryHygieneScanLimits(
    val duplicateGroupsLimit: Int = STANDARD_DUPLICATE_GROUPS_LIMIT,
    val emptyFoldersLimit: Int = STANDARD_EMPTY_FOLDERS_LIMIT,
    val bloatLimit: Int = STANDARD_BLOAT_LIMIT,
    val brokenLinksLimit: Int = STANDARD_BROKEN_LINKS_LIMIT,
    val demoEntriesLimit: Int = STANDARD_DEMO_ENTRIES_LIMIT,
) {
    companion object {
        const val CONSTRAINED_DUPLICATE_GROUPS_LIMIT: Int = 100
        const val STANDARD_DUPLICATE_GROUPS_LIMIT: Int = 250
        const val HIGH_END_DUPLICATE_GROUPS_LIMIT: Int = 500

        const val CONSTRAINED_EMPTY_FOLDERS_LIMIT: Int = 100
        const val STANDARD_EMPTY_FOLDERS_LIMIT: Int = 250
        const val HIGH_END_EMPTY_FOLDERS_LIMIT: Int = 500

        const val CONSTRAINED_BLOAT_LIMIT: Int = 50
        const val STANDARD_BLOAT_LIMIT: Int = 100
        const val HIGH_END_BLOAT_LIMIT: Int = 150

        const val CONSTRAINED_BROKEN_LINKS_LIMIT: Int = 100
        const val STANDARD_BROKEN_LINKS_LIMIT: Int = 250
        const val HIGH_END_BROKEN_LINKS_LIMIT: Int = 500

        const val CONSTRAINED_DEMO_ENTRIES_LIMIT: Int = 100
        const val STANDARD_DEMO_ENTRIES_LIMIT: Int = 250
        const val HIGH_END_DEMO_ENTRIES_LIMIT: Int = 500

        val CONSTRAINED: InventoryHygieneScanLimits = InventoryHygieneScanLimits(
            duplicateGroupsLimit = CONSTRAINED_DUPLICATE_GROUPS_LIMIT,
            emptyFoldersLimit = CONSTRAINED_EMPTY_FOLDERS_LIMIT,
            bloatLimit = CONSTRAINED_BLOAT_LIMIT,
            brokenLinksLimit = CONSTRAINED_BROKEN_LINKS_LIMIT,
            demoEntriesLimit = CONSTRAINED_DEMO_ENTRIES_LIMIT,
        )

        val STANDARD: InventoryHygieneScanLimits = InventoryHygieneScanLimits(
            duplicateGroupsLimit = STANDARD_DUPLICATE_GROUPS_LIMIT,
            emptyFoldersLimit = STANDARD_EMPTY_FOLDERS_LIMIT,
            bloatLimit = STANDARD_BLOAT_LIMIT,
            brokenLinksLimit = STANDARD_BROKEN_LINKS_LIMIT,
            demoEntriesLimit = STANDARD_DEMO_ENTRIES_LIMIT,
        )

        val HIGH_END: InventoryHygieneScanLimits = InventoryHygieneScanLimits(
            duplicateGroupsLimit = HIGH_END_DUPLICATE_GROUPS_LIMIT,
            emptyFoldersLimit = HIGH_END_EMPTY_FOLDERS_LIMIT,
            bloatLimit = HIGH_END_BLOAT_LIMIT,
            brokenLinksLimit = HIGH_END_BROKEN_LINKS_LIMIT,
            demoEntriesLimit = HIGH_END_DEMO_ENTRIES_LIMIT,
        )

        fun forDeviceTier(deviceTier: DeviceTier): InventoryHygieneScanLimits = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED
            DeviceTier.STANDARD -> STANDARD
            DeviceTier.HIGH_END -> HIGH_END
        }
    }
}

/**
 * Aggregated whole-inventory hygiene audit report produced off the main thread from an immutable
 * [InventoryState] snapshot.
 */
data class InventoryHygieneReport(
    val duplicateGroups: List<DuplicateAssetGroup> = emptyList(),
    val emptyFolders: List<EmptyFolderEntry> = emptyList(),
    val bloatFolders: List<FolderBloatEntry> = emptyList(),
    val brokenLinks: List<BrokenLinkEntry> = emptyList(),
    val demoEntries: List<DemoHygieneEntry> = emptyList(),
    val isCrawlComplete: Boolean = false,
    val loadedPersonalFolderCount: Int = 0,
    val totalPersonalFolderCount: Int = 0,
    val totalDuplicateGroupCount: Int = duplicateGroups.size,
    val totalDuplicateSurplusCopyCount: Int = duplicateGroups.sumOf { it.copies.size - 1 },
    val totalEmptyFolderCount: Int = emptyFolders.size,
    val totalBloatFolderCount: Int = bloatFolders.size,
    val totalBrokenLinkCount: Int = brokenLinks.size,
    val totalDemoEntryCount: Int = demoEntries.size,
) {
    /** Total findings across actionable cleanup categories (surplus duplicates, empty folders, broken links, demos). */
    val totalFindingsCount: Int
        get() = totalDuplicateSurplusCopyCount +
            totalEmptyFolderCount +
            totalBrokenLinkCount +
            totalDemoEntryCount
}

/**
 * Pure, off-main-thread whole-inventory hygiene scanner.
 *
 * Scans an immutable [InventoryState] snapshot without mutating or retaining persistent indices in
 * [InventoryState]. Excludes Library, Trash, and Current Outfit from duplicate, empty-folder,
 * bloat, and demo findings, and gates empty-folder sweeps and target-missing broken-link checks
 * on [isCrawlComplete] so unloaded folders never produce false positives.
 */
object InventoryHygieneScanner {
    private val ZERO_UUID: UUID = UUID(0L, 0L)
    private val DEMO_MARKER_REGEX = Regex("""(?i)(?:^|[^a-z])(?:demo|try[\s_-]+me)(?:[^a-z]|$)""")

    fun defaultIsDemoText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return DEMO_MARKER_REGEX.containsMatchIn(text)
    }

    fun defaultIsDemoFolder(folder: InventoryFolder): Boolean = defaultIsDemoText(folder.name)

    fun defaultIsDemoItem(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean {
        val resolved = state.resolveItem(item)
        if (defaultIsDemoText(item.name) || defaultIsDemoText(item.description)) return true
        if (resolved !== item && (defaultIsDemoText(resolved.name) || defaultIsDemoText(resolved.description))) return true
        if (hasDemoUserAncestorFolder(state, item.parentId, ::defaultIsDemoFolder)) return true
        if (resolved !== item && resolved.parentId != item.parentId &&
            hasDemoUserAncestorFolder(state, resolved.parentId, ::defaultIsDemoFolder)
        ) {
            return true
        }
        return false
    }

    /**
     * Deduplicates [folderIds] so any folder whose ancestor is already present in [folderIds]
     * is omitted (moving the ancestor to Trash moves its nested empty children atomically).
     */
    fun deduplicateFolderRoots(
        state: InventoryState,
        folderIds: Collection<UUID>,
    ): List<UUID> {
        if (folderIds.size <= 1) return folderIds.toList()
        val idSet = folderIds.toHashSet()
        return folderIds.filterNot { folderId ->
            var cursor = state.folders[folderId]?.parentId
            val visited = HashSet<UUID>()
            var coveredByAncestor = false
            while (cursor != null && visited.add(cursor)) {
                if (cursor in idSet) {
                    coveredByAncestor = true
                    break
                }
                cursor = state.folders[cursor]?.parentId
            }
            coveredByAncestor
        }
    }

    fun scan(
        state: InventoryState,
        isCrawlComplete: Boolean,
        activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
        isDemoItem: (InventoryState, InventoryItem) -> Boolean = ::defaultIsDemoItem,
        isDemoFolder: (InventoryFolder) -> Boolean = ::defaultIsDemoFolder,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        limits: InventoryHygieneScanLimits = InventoryHygieneScanLimits.forDeviceTier(deviceTier),
        bloatLimit: Int = limits.bloatLimit,
        duplicateGroupsLimit: Int = limits.duplicateGroupsLimit,
        emptyFoldersLimit: Int = limits.emptyFoldersLimit,
        brokenLinksLimit: Int = limits.brokenLinksLimit,
        demoEntriesLimit: Int = limits.demoEntriesLimit,
        checkCancelled: () -> Unit = {},
    ): InventoryHygieneReport {
        checkCancelled()
        val myOutfitsId = state.personalSystemFolderId(InventoryLinkScanner.FOLDER_TYPE_MY_OUTFITS)
        val trashId = state.trashFolderId()
        val lostAndFoundId = state.lostAndFoundFolderId()
        val breadcrumbCache = HashMap<UUID, String>()

        fun breadcrumbFor(folderId: UUID): String = breadcrumbCache.getOrPut(folderId) {
            InventoryLinkScanner.folderBreadcrumb(state, folderId)
        }

        fun isExcludedPersonalFolder(folderId: UUID): Boolean = folderId == state.libraryRootId ||
            state.isLibraryFolder(folderId) ||
            folderId == trashId ||
            state.isFolderInTrash(folderId) ||
            state.isCurrentOutfitFolder(folderId)

        fun isUserProtectedSubtree(folderId: UUID): Boolean {
            if (state.userProtectedFolderIds.isEmpty()) return false
            var cursor: UUID? = folderId
            val visited = HashSet<UUID>()
            while (cursor != null && visited.add(cursor)) {
                if (state.isUserProtectedFolder(cursor)) return true
                cursor = state.folders[cursor]?.parentId
            }
            return false
        }

        // Single pass over folders: count personal loaded/total folders and collect personal folder IDs.
        var loadedPersonalFolderCount = 0
        var totalPersonalFolderCount = 0
        val personalFolderIds = ArrayList<UUID>(state.folders.size)
        for ((folderId, _) in state.folders) {
            checkCancelled()
            if (isExcludedPersonalFolder(folderId)) continue
            totalPersonalFolderCount++
            if (folderId in state.loaded) {
                loadedPersonalFolderCount++
            }
            val _ = personalFolderIds.add(folderId)
        }

        // Single pass over items:
        // 1) Index reverse links (total & My Outfits) matching InventoryLinkScanner.findAllLinks semantics.
        // 2) Bucket non-link personal items by non-null, non-zero assetId for duplicate detection.
        // 3) Collect demo items outside excluded containers.
        val reverseLinksByTarget = HashMap<UUID, HashSet<UUID>>()
        val outfitLinksByTarget = HashMap<UUID, HashSet<UUID>>()
        val itemsByAssetId = HashMap<UUID, MutableList<InventoryItem>>()
        val candidateDemoItems = ArrayList<InventoryItem>()
        val seenDuplicateItemIds = HashSet<UUID>()
        val seenDemoItemIds = HashSet<UUID>()

        for ((folderId, folderItems) in state.items) {
            checkCancelled()
            val folderInTrash = folderId == trashId || state.isFolderInTrash(folderId)
            val folderExcludedForPersonal = folderInTrash ||
                folderId == state.libraryRootId ||
                state.isLibraryFolder(folderId) ||
                state.isCurrentOutfitFolder(folderId)

            for (item in folderItems) {
                checkCancelled()
                if (item.isLink) {
                    if (folderInTrash || state.isItemInTrash(item)) continue
                    if (item.assetType == InventoryLinkScanner.ASSET_LINK) {
                        val inMyOutfits = myOutfitsId != null && state.isInSubtree(item.parentId, myOutfitsId)
                        val rawTarget = item.assetId
                        val resolvedTarget = state.linkTargetId(item)
                        if (rawTarget != null && rawTarget != ZERO_UUID) {
                            val _ = reverseLinksByTarget.getOrPut(rawTarget) { HashSet() }.add(item.id)
                            if (inMyOutfits) {
                                val _ = outfitLinksByTarget.getOrPut(rawTarget) { HashSet() }.add(item.id)
                            }
                        }
                        if (resolvedTarget != ZERO_UUID && resolvedTarget != item.id) {
                            val _ = reverseLinksByTarget.getOrPut(resolvedTarget) { HashSet() }.add(item.id)
                            if (inMyOutfits) {
                                val _ = outfitLinksByTarget.getOrPut(resolvedTarget) { HashSet() }.add(item.id)
                            }
                        }
                    }
                    continue
                }

                if (folderExcludedForPersonal ||
                    state.isLibraryItem(item) ||
                    state.isItemInTrash(item) ||
                    state.isItemInCurrentOutfit(item)
                ) {
                    continue
                }

                val assetId = item.assetId
                if (assetId != null && assetId != ZERO_UUID && seenDuplicateItemIds.add(item.id)) {
                    val _ = itemsByAssetId.getOrPut(assetId) { ArrayList() }.add(item)
                }

                if (seenDemoItemIds.add(item.id) && isDemoItem(state, item)) {
                    val _ = candidateDemoItems.add(item)
                }
            }
        }

        // Build duplicate groups with safety guards and Keep recommendation.
        val allDuplicateGroups = ArrayList<DuplicateAssetGroup>()
        var totalDuplicateSurplusCopyCount = 0
        for ((assetId, groupItems) in itemsByAssetId) {
            checkCancelled()
            if (groupItems.size < 2) continue
            totalDuplicateSurplusCopyCount += groupItems.size - 1

            val sortedForKeep = groupItems.sortedWith(
                compareByDescending<InventoryItem> { it.id in activeWornItemIds }
                    .thenByDescending { reverseLinksByTarget[it.id]?.size ?: 0 }
                    .thenByDescending { outfitLinksByTarget[it.id]?.size ?: 0 }
                    .thenByDescending { !it.canCopy }
                    .thenByDescending { isUserProtectedSubtree(it.parentId) }
                    .thenBy { breadcrumbFor(it.parentId).lowercase(Locale.ROOT) }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
                    .thenBy { it.id.toString() },
            )
            val recommendedKeepId = sortedForKeep.first().id

            val copies = sortedForKeep.map { item ->
                val isWorn = item.id in activeWornItemIds
                val inUserProtected = isUserProtectedSubtree(item.parentId)
                val reverseLinks = reverseLinksByTarget[item.id]?.size ?: 0
                val outfitLinks = outfitLinksByTarget[item.id]?.size ?: 0
                val isKeep = item.id == recommendedKeepId
                val isLocked = !item.canCopy || isWorn || inUserProtected
                val isAutoSelected = !isKeep && !isLocked
                DuplicateAssetCopy(
                    item = item,
                    folderBreadcrumb = breadcrumbFor(item.parentId),
                    canCopy = item.canCopy,
                    isWorn = isWorn,
                    isInUserProtectedFolder = inUserProtected,
                    reverseLinkCount = reverseLinks,
                    outfitLinkCount = outfitLinks,
                    isRecommendedKeep = isKeep,
                    isLockedFromTrash = isLocked,
                    isAutoSelectedForTrash = isAutoSelected,
                )
            }

            val defaultSurplusIds = copies
                .filter { it.isAutoSelectedForTrash }
                .map { it.item.id }

            allDuplicateGroups += DuplicateAssetGroup(
                assetId = assetId,
                displayName = sortedForKeep.first().name,
                assetType = sortedForKeep.first().assetType,
                copies = copies,
                recommendedKeepItemId = recommendedKeepId,
                defaultSurplusItemIds = defaultSurplusIds,
            )
        }
        checkCancelled()
        allDuplicateGroups.sortWith(
            compareByDescending<DuplicateAssetGroup> { it.trashableSurplusCount }
                .thenByDescending { it.copyCount }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
                .thenBy { it.assetId.toString() },
        )
        val totalDuplicateGroupCount = allDuplicateGroups.size
        val duplicateGroups = allDuplicateGroups.take(duplicateGroupsLimit.coerceAtLeast(1))

        // Bottom-up folder metrics for Folder Bloat and Empty Folders (cycle-safe iterative postorder).
        val metricsByFolder = computeFolderMetrics(
            state = state,
            personalFolderIds = personalFolderIds,
            trashId = trashId,
            lostAndFoundId = lostAndFoundId,
            isExcluded = ::isExcludedPersonalFolder,
            checkCancelled = checkCancelled,
        )

        val allEmptyFolders = if (!isCrawlComplete) {
            emptyList()
        } else {
            val emptySet = metricsByFolder.entries
                .asSequence()
                .filter { (_, metric) -> metric.isEmptyCandidate }
                .map { it.key }
                .toHashSet()

            emptySet.mapNotNull { folderId ->
                checkCancelled()
                val folder = state.folders[folderId] ?: return@mapNotNull null
                val metric = metricsByFolder[folderId] ?: return@mapNotNull null
                EmptyFolderEntry(
                    folder = folder,
                    folderBreadcrumb = breadcrumbFor(folderId),
                    isNestedUnderEmptyParent = folder.parentId in emptySet,
                    nestedEmptyChildCount = metric.totalDescendantFolderCount,
                )
            }.sortedWith(
                compareBy<EmptyFolderEntry> { it.isNestedUnderEmptyParent }
                    .thenBy { it.folderBreadcrumb.lowercase(Locale.ROOT) }
                    .thenBy { it.folder.id.toString() },
            )
        }
        val totalEmptyFolderCount = allEmptyFolders.size
        val emptyFolders = allEmptyFolders.take(emptyFoldersLimit.coerceAtLeast(1))

        val allBloatFolders = metricsByFolder.entries
            .asSequence()
            .filter { (folderId, metric) ->
                checkCancelled()
                folderId != state.rootId && metric.totalDescendantItemCount > 0
            }
            .mapNotNull { (folderId, metric) ->
                checkCancelled()
                val folder = state.folders[folderId] ?: return@mapNotNull null
                FolderBloatEntry(
                    folder = folder,
                    folderBreadcrumb = breadcrumbFor(folderId),
                    directItemCount = metric.directItemCount,
                    totalDescendantItemCount = metric.totalDescendantItemCount,
                    totalDescendantFolderCount = metric.totalDescendantFolderCount,
                )
            }
            .sortedWith(
                compareByDescending<FolderBloatEntry> { it.totalDescendantItemCount }
                    .thenByDescending { it.totalDescendantFolderCount }
                    .thenBy { it.folderBreadcrumb.lowercase(Locale.ROOT) }
                    .thenBy { it.folder.id.toString() },
            )
            .toList()
        val totalBloatFolderCount = allBloatFolders.size
        val bloatFolders = allBloatFolders.take(bloatLimit.coerceAtLeast(1))

        // Reuse InventoryLinkScanner.findBrokenLinks with BrokenLinkScope.ALL_INVENTORY.
        val allBrokenLinks = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.ALL_INVENTORY,
            isCrawlComplete = isCrawlComplete,
            checkCancelled = checkCancelled,
        )
        val totalBrokenLinkCount = allBrokenLinks.size
        val brokenLinks = allBrokenLinks.take(brokenLinksLimit.coerceAtLeast(1))

        // Collect demo folders and standalone demo items (omitting items already covered by a demo folder).
        val demoFolderIds = LinkedHashSet<UUID>()
        val allDemoEntries = ArrayList<DemoHygieneEntry>()
        for (folderId in personalFolderIds) {
            checkCancelled()
            val folder = state.folders[folderId] ?: continue
            if (folder.id == state.rootId ||
                folder.id == lostAndFoundId ||
                folder.isProtectedDefault ||
                state.isProtectedFolder(folder.id)
            ) {
                continue
            }
            if (isDemoFolder(folder)) {
                val _ = demoFolderIds.add(folder.id)
                val hasWorn = state.hasWornDescendant(folder.id, activeWornItemIds)
                val hasProtectedChild = state.hasProtectedDescendant(folder.id)
                allDemoEntries += DemoHygieneEntry(
                    id = folder.id,
                    isFolder = true,
                    folder = folder,
                    name = folder.name,
                    folderBreadcrumb = breadcrumbFor(folder.id),
                    isWornOrHasWornDescendant = hasWorn,
                    isProtected = hasProtectedChild,
                )
            }
        }

        fun hasDemoAncestor(startParentId: UUID?): Boolean {
            var cursor = startParentId
            val visited = HashSet<UUID>()
            while (cursor != null && visited.add(cursor)) {
                if (cursor in demoFolderIds) return true
                cursor = state.folders[cursor]?.parentId
            }
            return false
        }

        for (item in candidateDemoItems) {
            checkCancelled()
            if (hasDemoAncestor(item.parentId)) continue
            val isWorn = item.id in activeWornItemIds
            val inUserProtected = isUserProtectedSubtree(item.parentId)
            allDemoEntries += DemoHygieneEntry(
                id = item.id,
                isFolder = false,
                item = item,
                name = item.name,
                folderBreadcrumb = breadcrumbFor(item.parentId),
                isWornOrHasWornDescendant = isWorn,
                isProtected = inUserProtected,
            )
        }

        checkCancelled()
        allDemoEntries.sortWith(
            compareBy<DemoHygieneEntry> { it.isLockedFromTrash }
                .thenByDescending { it.isFolder }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.id.toString() },
        )
        val totalDemoEntryCount = allDemoEntries.size
        val demoEntries = allDemoEntries.take(demoEntriesLimit.coerceAtLeast(1))

        return InventoryHygieneReport(
            duplicateGroups = duplicateGroups,
            emptyFolders = emptyFolders,
            bloatFolders = bloatFolders,
            brokenLinks = brokenLinks,
            demoEntries = demoEntries,
            isCrawlComplete = isCrawlComplete,
            loadedPersonalFolderCount = loadedPersonalFolderCount,
            totalPersonalFolderCount = totalPersonalFolderCount,
            totalDuplicateGroupCount = totalDuplicateGroupCount,
            totalDuplicateSurplusCopyCount = totalDuplicateSurplusCopyCount,
            totalEmptyFolderCount = totalEmptyFolderCount,
            totalBloatFolderCount = totalBloatFolderCount,
            totalBrokenLinkCount = totalBrokenLinkCount,
            totalDemoEntryCount = totalDemoEntryCount,
        )
    }

    private data class FolderMetric(
        val directItemCount: Int,
        val totalDescendantItemCount: Int,
        val totalDescendantFolderCount: Int,
        val isEmptyCandidate: Boolean,
    )

    private fun computeFolderMetrics(
        state: InventoryState,
        personalFolderIds: List<UUID>,
        trashId: UUID?,
        lostAndFoundId: UUID?,
        isExcluded: (UUID) -> Boolean,
        checkCancelled: () -> Unit = {},
    ): Map<UUID, FolderMetric> {
        val metrics = HashMap<UUID, FolderMetric>(personalFolderIds.size)
        val personalSet = personalFolderIds.toHashSet()
        val stateStack = ArrayList<Pair<UUID, Boolean>>(personalFolderIds.size)
        val activePath = HashSet<UUID>()

        for (rootCandidate in personalFolderIds) {
            checkCancelled()
            if (rootCandidate in metrics) continue
            val _ = stateStack.add(rootCandidate to false)
            while (stateStack.isNotEmpty()) {
                checkCancelled()
                val (folderId, expanded) = stateStack.removeAt(stateStack.lastIndex)
                if (!expanded) {
                    if (folderId in metrics || !activePath.add(folderId)) continue
                    val _ = stateStack.add(folderId to true)
                    for (child in state.children(folderId)) {
                        val childId = child.id
                        if (childId in personalSet && childId !in metrics && childId !in activePath) {
                            val _ = stateStack.add(childId to false)
                        }
                    }
                } else {
                    val _ = activePath.remove(folderId)
                    if (folderId in metrics) continue
                    val folder = state.folders[folderId]
                    val directItems = state.items[folderId]?.size ?: 0
                    val allChildren = state.children(folderId)

                    var totalItems = directItems
                    var totalSubfolders = 0
                    var allChildrenEmptyCandidates = true

                    for (child in allChildren) {
                        val childId = child.id
                        if (isExcluded(childId)) {
                            allChildrenEmptyCandidates = false
                            continue
                        }
                        val childMetric = metrics[childId]
                        if (childMetric == null) {
                            allChildrenEmptyCandidates = false
                        } else {
                            totalItems += childMetric.totalDescendantItemCount
                            totalSubfolders += 1 + childMetric.totalDescendantFolderCount
                            if (!childMetric.isEmptyCandidate) {
                                allChildrenEmptyCandidates = false
                            }
                        }
                    }

                    val isSelfSweepable = folder != null &&
                        folderId != state.rootId &&
                        folderId != trashId &&
                        folderId != lostAndFoundId &&
                        folder.typeDefault != 14 &&
                        folder.typeDefault != 16 &&
                        !folder.isProtectedDefault &&
                        !state.isProtectedFolder(folderId) &&
                        !isExcluded(folderId) &&
                        folderId in state.loaded

                    val isEmptyCandidate = isSelfSweepable && directItems == 0 && allChildrenEmptyCandidates

                    metrics[folderId] = FolderMetric(
                        directItemCount = directItems,
                        totalDescendantItemCount = totalItems,
                        totalDescendantFolderCount = totalSubfolders,
                        isEmptyCandidate = isEmptyCandidate,
                    )
                }
            }
        }
        return metrics
    }

    private fun hasDemoUserAncestorFolder(
        state: InventoryState,
        startFolderId: UUID?,
        isDemoFolder: (InventoryFolder) -> Boolean,
    ): Boolean {
        var cursor = startFolderId
        val visited = HashSet<UUID>()
        while (cursor != null && visited.add(cursor)) {
            val folder = state.folders[cursor] ?: break
            if (
                folder.isProtectedDefault ||
                state.isProtectedFolder(folder.id) ||
                state.isLibraryFolder(folder.id) ||
                state.isCurrentOutfitFolder(folder.id) ||
                folder.id == state.rootId ||
                folder.id == state.libraryRootId
            ) {
                break
            }
            if (isDemoFolder(folder)) return true
            cursor = folder.parentId
        }
        return false
    }
}
