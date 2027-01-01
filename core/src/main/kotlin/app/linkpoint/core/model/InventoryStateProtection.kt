package app.linkpoint.core.model

import java.util.UUID

/** True when [folderId] is the root folder, a Library folder, or carries a protected system `typeDefault != -1` (excluding `FT_OUTFIT = 47`). */
internal fun InventoryState.isSystemProtectedFolderHelper(folderId: UUID): Boolean {
    if (folderId == rootId || isLibraryFolder(folderId)) return true
    val folder = folders[folderId] ?: return false
    return folder.isProtectedDefault
}

/**
 * Returns the first user-protected descendant folder strictly inside [folderId]'s subtree,
 * or `null` when no descendant is user-protected.
 */
internal fun InventoryState.firstProtectedDescendantHelper(folderId: UUID): InventoryFolder? {
    if (userProtectedFolderIds.isEmpty()) return null
    val subtree = subtreeFolderIds(folderId)
    for (id in subtree) {
        if (id == folderId) continue
        if (isUserProtectedFolder(id)) {
            folders[id]?.let { return it }
        }
    }
    return null
}

/**
 * Returns the nearest user-protected ancestor folder strictly above [folderId],
 * or `null` when no ancestor is user-protected.
 */
internal fun InventoryState.firstProtectedAncestorHelper(folderId: UUID): InventoryFolder? {
    if (userProtectedFolderIds.isEmpty()) return null
    val visited = HashSet<UUID>()
    val _ = visited.add(folderId)
    var cur: UUID? = folders[folderId]?.parentId
    while (cur != null && visited.add(cur)) {
        if (isUserProtectedFolder(cur)) {
            folders[cur]?.let { return it }
        }
        cur = folders[cur]?.parentId
    }
    return null
}

/**
 * Returns [folderId] itself when it is user-protected, otherwise the nearest user-protected
 * ancestor folder strictly above [folderId], or `null` when neither is user-protected.
 */
internal fun InventoryState.protectingUserFolderHelper(folderId: UUID): InventoryFolder? {
    if (userProtectedFolderIds.isEmpty()) return null
    if (isUserProtectedFolder(folderId)) {
        folders[folderId]?.let { return it }
    }
    return firstProtectedAncestor(folderId)
}

/** True when [folderId] is user-protected or resides inside a user-protected ancestor folder. */
internal fun InventoryState.isInUserProtectedSubtreeHelper(folderId: UUID): Boolean {
    if (userProtectedFolderIds.isEmpty()) return false
    return isUserProtectedFolder(folderId) || firstProtectedAncestor(folderId) != null
}

/**
 * True when [folderId] is an eligible personal custom folder that can be protected by the resident.
 * System folders, Library folders, Trash, Lost and Found, folders in Trash, and Current Outfit are excluded.
 */
internal fun InventoryState.canToggleUserProtectionHelper(folderId: UUID): Boolean {
    val folder = folders[folderId] ?: return false
    if (isSystemProtectedFolder(folderId)) return false
    if (isCurrentOutfitFolder(folderId)) return false
    val trashId = trashFolderId()
    val lostAndFoundId = lostAndFoundFolderId()
    if (folder.id == trashId || folder.id == lostAndFoundId) return false
    if (folder.typeDefault == 14 || folder.typeDefault == 16) return false
    if (isFolderInTrash(folderId)) return false
    return true
}

/**
 * Cycle-safe check returning true when [folderOrAncestorId] equals [ancestorId] or lies inside
 * [ancestorId]'s subtree.
 */
internal fun InventoryState.isInSubtreeHelper(
    folderOrAncestorId: UUID,
    ancestorId: UUID,
): Boolean {
    var cur: UUID? = folderOrAncestorId
    val visited = HashSet<UUID>()
    while (cur != null && visited.add(cur)) {
        if (cur == ancestorId) return true
        cur = folders[cur]?.parentId
    }
    return false
}

/** True when [item] resides directly in Trash or inside a subfolder under Trash. */
internal fun InventoryState.isItemInTrashHelper(item: InventoryItem): Boolean {
    if (trashFolderIdCached == null) return false
    return item.parentId in trashSubtreeIds
}

/**
 * True when [item] or its resolved `AT_LINK` target resides in Trash or inside a subfolder
 * under Trash. Callers that have already resolved [item] may pass [resolved] to avoid a
 * duplicate link lookup.
 */
internal fun InventoryState.isItemOrTargetInTrashHelper(
    item: InventoryItem,
    resolved: InventoryItem? = null,
): Boolean {
    if (trashFolderIdCached == null) return false
    if (isItemInTrash(item)) return true
    val target = resolved ?: resolveItem(item)
    return target !== item && isItemInTrash(target)
}

/** True when [folderId] is inside Trash (strictly below the Trash root itself). */
internal fun InventoryState.isFolderInTrashHelper(folderId: UUID): Boolean {
    val trash = trashFolderIdCached ?: return false
    return folderId != trash && folderId in trashSubtreeIds
}

/** True when [folderId] is OpenSim's `My Suitcase` folder (`FT_SUITCASE = 100`) or lies inside its subtree. */
internal fun InventoryState.isInSuitcaseHelper(folderId: UUID): Boolean {
    var cur: UUID? = folderId
    val visited = HashSet<UUID>()
    while (cur != null && visited.add(cur)) {
        val folder = folders[cur] ?: break
        if (folder.typeDefault == 100) return true
        cur = folder.parentId
    }
    val suitcaseId = suitcaseFolderId()
    return suitcaseId != null && isInSubtree(folderId, suitcaseId)
}

/** True when [item] (or its resolved `AT_LINK` target) resides inside `My Suitcase`. */
internal fun InventoryState.isItemInSuitcaseHelper(item: InventoryItem): Boolean {
    if (isInSuitcase(item.parentId)) return true
    val resolved = resolveItem(item)
    return resolved !== item && isInSuitcase(resolved.parentId)
}

/** True when [folderId] is the `Marketplace Listings` root (`FT_MARKETPLACE_LISTINGS = 53`) or one of its descendants. */
internal fun InventoryState.isInMarketplaceListingsHelper(folderId: UUID): Boolean {
    var cur: UUID? = folderId
    var steps = 0
    while (cur != null && steps < 64) {
        steps++
        val folder = folders[cur] ?: break
        if (folder.typeDefault == 53) return true
        cur = folder.parentId
    }
    val mktId = marketplaceListingsFolderId()
    return mktId != null && isInSubtree(folderId, mktId)
}

/** True when [item] (or its resolved `AT_LINK` target) resides inside `Marketplace Listings`. */
internal fun InventoryState.isItemInMarketplaceListingsHelper(item: InventoryItem): Boolean {
    if (isInMarketplaceListings(item.parentId)) return true
    val resolved = resolveItem(item)
    return resolved !== item && isInMarketplaceListings(resolved.parentId)
}

/**
 * Returns the set of actively worn inventory item IDs by unioning:
 * 1. [wornWearables] entry item IDs and their resolved `AT_LINK` targets when loaded,
 * 2. [wornAttachmentIds] and their resolved `AT_LINK` targets when loaded, and
 * 3. items and resolved `AT_LINK` targets inside the Current Outfit folder (`FT_CURRENT_OUTFIT = 46`),
 *    skipping folder links (`AT_LINK_FOLDER = 25`).
 */
internal fun InventoryState.activeWornItemIdsHelper(
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
): Set<UUID> {
    val result = LinkedHashSet<UUID>()
    val zeroUuid = UUID(0L, 0L)
    fun addWithResolved(id: UUID) {
        if (id == zeroUuid) return
        val _ = result.add(id)
        val found = findItem(id) ?: return
        if (found.assetType == 24) {
            val targetId = linkTargetId(found)
            if (targetId != zeroUuid) {
                val _ = result.add(targetId)
            }
        }
    }
    for (entries in wornWearables.values) {
        for (entry in entries) {
            addWithResolved(entry.itemId)
        }
    }
    for (attachmentId in wornAttachmentIds) {
        addWithResolved(attachmentId)
    }
    val cofId = currentOutfitFolderId()
    if (cofId != null) {
        for (folderId in subtreeFolderIds(cofId)) {
            for (raw in items[folderId].orEmpty()) {
                if (raw.assetType == 25 || effectiveAssetType(raw) == 25) continue
                if (raw.id != zeroUuid) {
                    val _ = result.add(raw.id)
                }
                if (raw.assetType == 24) {
                    val targetId = linkTargetId(raw)
                    if (targetId != zeroUuid) {
                        val _ = result.add(targetId)
                    }
                }
            }
        }
    }
    return result
}

/**
 * Returns the first loaded item inside [folderId]'s subtree whose ID is in [activeWornItemIds],
 * or `null` when no loaded descendant item is actively worn.
 *
 * Unloaded subfolders cannot be inspected for worn descendants until synced; this check
 * evaluates loaded subtree state only.
 */
internal fun InventoryState.firstWornDescendantItemHelper(
    folderId: UUID,
    activeWornItemIds: Set<UUID>,
): InventoryItem? {
    if (activeWornItemIds.isEmpty()) return null
    for (subId in subtreeFolderIds(folderId)) {
        val folderItems = items[subId] ?: continue
        for (item in folderItems) {
            if (item.id in activeWornItemIds) {
                return item
            }
        }
    }
    return null
}

/**
 * Returns the first loaded no-copy item (`!canOwnerCopy`) inside [folderId]'s subtree whose
 * ID is in [activeWornItemIds], or `null` when no loaded descendant is an actively worn
 * no-copy item.
 *
 * Unloaded subfolders cannot be inspected until synced; this check evaluates loaded subtree
 * state only.
 */
internal fun InventoryState.firstWornNoCopyDescendantItemHelper(
    folderId: UUID,
    activeWornItemIds: Set<UUID>,
): InventoryItem? {
    if (activeWornItemIds.isEmpty()) return null
    for (subId in subtreeFolderIds(folderId)) {
        val folderItems = items[subId] ?: continue
        for (item in folderItems) {
            if (!item.canOwnerCopy && item.id in activeWornItemIds) {
                return item
            }
        }
    }
    return null
}

/**
 * Typed counterpart of [destinationValidationError] for localized UI notices.
 *
 * Rejects:
 * - Unknown folder IDs not present in [folders]
 * - Library folders (`isLibraryFolder`)
 * - Current Outfit (`typeDefault == 46`) and any of its descendants
 * - Trash (`typeDefault == 14`) and its descendants unless [allowTrash] is true
 * - [movingFolderId] itself or any of its descendants (to prevent folder cycles)
 */
internal fun InventoryState.destinationValidationReasonHelper(
    destinationFolderId: UUID,
    movingFolderId: UUID? = null,
    allowTrash: Boolean = false,
): SessionNoticeReason? {
    val destination = folders[destinationFolderId]
        ?: return SessionNoticeReason.DestinationFolderNotFound
    if (isLibraryFolder(destination.id)) {
        return SessionNoticeReason.CannotPlaceInLibrary
    }
    if (isInCurrentOutfit(destination.id)) {
        return SessionNoticeReason.CannotPlaceInCurrentOutfit
    }
    if (!allowTrash) {
        val trash = trashFolderId()
        if (destination.typeDefault == 14 || (trash != null && isInSubtree(destination.id, trash))) {
            return SessionNoticeReason.UseMoveToTrashForTrash
        }
    }
    if (movingFolderId != null && isInSubtree(destination.id, movingFolderId)) {
        return SessionNoticeReason.CannotMoveFolderIntoSelf(folders[movingFolderId]?.name)
    }
    return null
}

internal fun InventoryState.destinationValidationErrorHelper(
    destinationFolderId: UUID,
    movingFolderId: UUID? = null,
    allowTrash: Boolean = false,
): String? = when (
    val reason = destinationValidationReason(
        destinationFolderId = destinationFolderId,
        movingFolderId = movingFolderId,
        allowTrash = allowTrash,
    )
) {
    null -> null

    SessionNoticeReason.DestinationFolderNotFound -> "Destination folder not found."

    SessionNoticeReason.CannotPlaceInLibrary -> "Cannot place items or folders in the Library."

    SessionNoticeReason.CannotPlaceInCurrentOutfit -> "Cannot place items or folders in Current Outfit."

    SessionNoticeReason.UseMoveToTrashForTrash -> "Use Move to Trash to move items or folders into Trash."

    is SessionNoticeReason.CannotMoveFolderIntoSelf -> if (reason.folderName != null) {
        "Cannot move \"${reason.folderName}\" into itself or one of its subfolders."
    } else {
        "Cannot move a folder into itself or one of its subfolders."
    }

    else -> null
}

/** Collects [folderId] and all loaded/known descendant folder UUIDs recursively. */
internal fun InventoryState.subtreeFolderIdsHelper(folderId: UUID): Set<UUID> {
    val result = LinkedHashSet<UUID>()
    val queue = ArrayDeque<UUID>()
    queue.add(folderId)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        if (!result.add(current)) continue
        for (childId in folderIndex.childIdsByParent[current].orEmpty()) {
            if (childId !in result) {
                queue.add(childId)
            }
        }
    }
    return result
}

/**
 * Prunes redundant descendants from a bulk selection: removes any folder whose strict ancestor
 * is also selected, and removes any item whose `parentId` resides inside a selected folder
 * subtree. Preserves input order and deduplicates IDs.
 */
internal fun InventoryState.pruneSelectedDescendantsHelper(
    folderIds: Collection<UUID>,
    itemIds: Collection<UUID>,
): Pair<List<UUID>, List<UUID>> {
    val uniqueFolders = folderIds.distinct()
    val uniqueItems = itemIds.distinct()
    if (uniqueFolders.isEmpty()) return uniqueFolders to uniqueItems

    val activeFolders = uniqueFolders.toHashSet()
    val prunedFolders = uniqueFolders.filter { fid ->
        var cur = folders[fid]?.parentId
        val visited = HashSet<UUID>()
        visited.add(fid)
        var coveredByAncestor = false
        while (cur != null && visited.add(cur)) {
            if (cur in activeFolders) {
                coveredByAncestor = true
                break
            }
            cur = folders[cur]?.parentId
        }
        if (coveredByAncestor) {
            activeFolders.remove(fid)
        }
        !coveredByAncestor
    }

    val topFolderSet = prunedFolders.toHashSet()
    val prunedItems = uniqueItems.filter { iid ->
        val item = findItem(iid) ?: return@filter true
        var cur: UUID? = item.parentId
        val visited = HashSet<UUID>()
        var coveredByFolder = false
        while (cur != null && visited.add(cur)) {
            if (cur in topFolderSet) {
                coveredByFolder = true
                break
            }
            cur = folders[cur]?.parentId
        }
        !coveredByFolder
    }

    return prunedFolders to prunedItems
}
