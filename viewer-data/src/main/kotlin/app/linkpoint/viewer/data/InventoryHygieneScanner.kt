package app.linkpoint.viewer.data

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
    val retargetableLinks: List<InventoryItem> = emptyList(),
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
) {
    /** Total findings across actionable cleanup categories (surplus duplicates, empty folders, broken links, demos). */
    val totalFindingsCount: Int
        get() = duplicateGroups.sumOf { it.copies.size - 1 } +
            emptyFolders.size +
            brokenLinks.size +
            demoEntries.size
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
    private const val DEFAULT_BLOAT_LIMIT: Int = 100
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
        bloatLimit: Int = DEFAULT_BLOAT_LIMIT,
    ): InventoryHygieneReport {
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
        val mutableReverseLinksByTarget = HashMap<UUID, LinkedHashMap<UUID, InventoryItem>>()
        val itemsByAssetId = HashMap<UUID, MutableList<InventoryItem>>()
        val candidateDemoItems = ArrayList<InventoryItem>()
        val seenDuplicateItemIds = HashSet<UUID>()
        val seenDemoItemIds = HashSet<UUID>()

        for ((folderId, folderItems) in state.items) {
            val folderInTrash = folderId == trashId || state.isFolderInTrash(folderId)
            val folderExcludedForPersonal = folderInTrash ||
                folderId == state.libraryRootId ||
                state.isLibraryFolder(folderId) ||
                state.isCurrentOutfitFolder(folderId)

            for (item in folderItems) {
                if (item.isLink) {
                    if (folderInTrash || state.isItemInTrash(item)) continue
                    if (item.assetType == InventoryLinkScanner.ASSET_LINK) {
                        val inMyOutfits = myOutfitsId != null && state.isInSubtree(item.parentId, myOutfitsId)
                        val isMutableInBulk = !state.isItemInCurrentOutfit(item) &&
                            !state.isLibraryItem(item) &&
                            !state.isLibraryFolder(item.parentId)
                        val rawTarget = item.assetId
                        val resolvedTarget = state.linkTargetId(item)
                        if (rawTarget != null && rawTarget != ZERO_UUID) {
                            val _ = reverseLinksByTarget.getOrPut(rawTarget) { HashSet() }.add(item.id)
                            if (inMyOutfits) {
                                val _ = outfitLinksByTarget.getOrPut(rawTarget) { HashSet() }.add(item.id)
                            }
                            if (isMutableInBulk) {
                                val bucket = mutableReverseLinksByTarget.getOrPut(rawTarget) { LinkedHashMap() }
                                if (item.id !in bucket) {
                                    bucket[item.id] = item
                                }
                            }
                        }
                        if (resolvedTarget != ZERO_UUID && resolvedTarget != item.id) {
                            val _ = reverseLinksByTarget.getOrPut(resolvedTarget) { HashSet() }.add(item.id)
                            if (inMyOutfits) {
                                val _ = outfitLinksByTarget.getOrPut(resolvedTarget) { HashSet() }.add(item.id)
                            }
                            if (isMutableInBulk) {
                                val bucket = mutableReverseLinksByTarget.getOrPut(resolvedTarget) { LinkedHashMap() }
                                if (item.id !in bucket) {
                                    bucket[item.id] = item
                                }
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
        val duplicateGroups = ArrayList<DuplicateAssetGroup>()
        for ((assetId, groupItems) in itemsByAssetId) {
            if (groupItems.size < 2) continue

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
                    retargetableLinks = mutableReverseLinksByTarget[item.id]?.values?.toList().orEmpty(),
                )
            }

            val defaultSurplusIds = copies
                .filter { it.isAutoSelectedForTrash }
                .map { it.item.id }

            duplicateGroups += DuplicateAssetGroup(
                assetId = assetId,
                displayName = sortedForKeep.first().name,
                assetType = sortedForKeep.first().assetType,
                copies = copies,
                recommendedKeepItemId = recommendedKeepId,
                defaultSurplusItemIds = defaultSurplusIds,
            )
        }
        duplicateGroups.sortWith(
            compareByDescending<DuplicateAssetGroup> { it.trashableSurplusCount }
                .thenByDescending { it.copyCount }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
                .thenBy { it.assetId.toString() },
        )

        // Bottom-up folder metrics for Folder Bloat and Empty Folders (cycle-safe iterative postorder).
        val metricsByFolder = computeFolderMetrics(
            state = state,
            personalFolderIds = personalFolderIds,
            trashId = trashId,
            lostAndFoundId = lostAndFoundId,
            isExcluded = ::isExcludedPersonalFolder,
        )

        val emptyFolders = if (!isCrawlComplete) {
            emptyList()
        } else {
            val emptySet = metricsByFolder.entries
                .asSequence()
                .filter { (_, metric) -> metric.isEmptyCandidate }
                .map { it.key }
                .toHashSet()

            emptySet.mapNotNull { folderId ->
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

        val bloatFolders = metricsByFolder.entries
            .asSequence()
            .filter { (folderId, metric) ->
                folderId != state.rootId && metric.totalDescendantItemCount > 0
            }
            .mapNotNull { (folderId, metric) ->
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
            .take(bloatLimit.coerceAtLeast(1))
            .toList()

        // Reuse InventoryLinkScanner.findBrokenLinks with BrokenLinkScope.ALL_INVENTORY.
        val brokenLinks = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.ALL_INVENTORY,
            isCrawlComplete = isCrawlComplete,
        )

        // Collect demo folders and standalone demo items (omitting items already covered by a demo folder).
        val demoFolderIds = LinkedHashSet<UUID>()
        val demoEntries = ArrayList<DemoHygieneEntry>()
        for (folderId in personalFolderIds) {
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
                demoEntries += DemoHygieneEntry(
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
            if (hasDemoAncestor(item.parentId)) continue
            val isWorn = item.id in activeWornItemIds
            val inUserProtected = isUserProtectedSubtree(item.parentId)
            demoEntries += DemoHygieneEntry(
                id = item.id,
                isFolder = false,
                item = item,
                name = item.name,
                folderBreadcrumb = breadcrumbFor(item.parentId),
                isWornOrHasWornDescendant = isWorn,
                isProtected = inUserProtected,
            )
        }

        demoEntries.sortWith(
            compareBy<DemoHygieneEntry> { it.isLockedFromTrash }
                .thenByDescending { it.isFolder }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.id.toString() },
        )

        return InventoryHygieneReport(
            duplicateGroups = duplicateGroups,
            emptyFolders = emptyFolders,
            bloatFolders = bloatFolders,
            brokenLinks = brokenLinks,
            demoEntries = demoEntries,
            isCrawlComplete = isCrawlComplete,
            loadedPersonalFolderCount = loadedPersonalFolderCount,
            totalPersonalFolderCount = totalPersonalFolderCount,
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
    ): Map<UUID, FolderMetric> {
        val metrics = HashMap<UUID, FolderMetric>(personalFolderIds.size)
        val personalSet = personalFolderIds.toHashSet()
        val stateStack = ArrayList<Pair<UUID, Boolean>>(personalFolderIds.size)
        val activePath = HashSet<UUID>()

        for (rootCandidate in personalFolderIds) {
            if (rootCandidate in metrics) continue
            val _ = stateStack.add(rootCandidate to false)
            while (stateStack.isNotEmpty()) {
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
