package app.linkpoint.core.model

import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

/** Returns all personal (non-Library) system folders matching [typeDefault] in folder iteration order. */
internal fun InventoryState.personalSystemFoldersHelper(typeDefault: Int): List<InventoryFolder> {
    if (typeDefault < 0) return emptyList()
    val ids = folderIndex.personalFolderIdsByTypeDefault[typeDefault] ?: return emptyList()
    if (ids.isEmpty()) return emptyList()
    val result = ArrayList<InventoryFolder>(ids.size)
    for (id in ids) {
        folders[id]?.let { result.add(it) }
    }
    return result
}

/**
 * Extract landmark items from the `Favorites` system folder (`typeDefault == 23`),
 * resolving `AT_LINK` items through [landmarkIndex] without building [itemById].
 *
 * When [customOrder] is non-empty, items whose UUID appears in [customOrder] are placed first
 * in that exact sequence, and any newly added or unlisted Favorites are appended in
 * alphabetical order by lowercase name.
 */
internal fun InventoryState.extractFavoriteLandmarksHelper(customOrder: List<UUID> = emptyList()): List<InventoryItem> {
    val favFolderId = favoritesFolderId() ?: return emptyList()
    val index = landmarkIndex
    val candidates = index.candidatesByFolder[favFolderId] ?: return emptyList()
    val result = ArrayList<InventoryItem>(candidates.size)
    for (item in candidates) {
        if (effectiveAssetTypeForResolved(index.resolveItem(item)) == 3) {
            result += item
        }
    }
    if (result.size > 1) {
        val nameComparator = LocaleCollation.stringComparator()
        if (customOrder.isEmpty()) {
            result.sortWith(compareBy(nameComparator) { it.name })
        } else {
            val orderIndex = HashMap<UUID, Int>(customOrder.size)
            for (id in customOrder) {
                if (id !in orderIndex) {
                    orderIndex[id] = orderIndex.size
                }
            }
            result.sortWith { a, b ->
                val idxA = orderIndex[a.id]
                val idxB = orderIndex[b.id]
                when {
                    idxA != null && idxB != null -> idxA.compareTo(idxB)
                    idxA != null -> -1
                    idxB != null -> 1
                    else -> nameComparator.compare(a.name, b.name)
                }
            }
        }
    }
    return result
}

/**
 * Extract a hierarchical landmark folder tree rooted at the personal `Landmarks` system folder
 * (`typeDefault == 3`), excluding Trash and Library folders, and grouping non-Trash,
 * non-Library landmarks outside `Landmarks` under a virtual `Other Folders` node.
 */
internal fun InventoryState.extractLandmarkFolderTreeHelper(): LandmarkFolderTree {
    val index = landmarkIndex
    val trashId = trashFolderId()
    val favId = favoritesFolderId()
    val landmarksRootId = landmarksFolderId()?.takeIf {
        it != trashId && !isFolderInTrash(it) && !isLibraryFolder(it)
    }
    val visitedLandmarksSubtree = HashSet<UUID>()
    val folderPathByItemId = LinkedHashMap<UUID, String>()
    val destinationFolders = ArrayList<LandmarkDestinationFolder>()
    val seenAssetIds = HashSet<UUID>()
    val seenNameDesc = HashSet<Pair<String, String>>()

    fun directLandmarksIn(folderId: UUID): List<InventoryItem> {
        val candidates = index.candidatesByFolder[folderId] ?: return emptyList()
        val list = ArrayList<InventoryItem>(candidates.size)
        for (item in candidates) {
            val resolved = index.resolveItem(item)
            if (effectiveAssetTypeForResolved(resolved) != 3) continue
            list += item
            resolved.assetId?.let {
                val _ = seenAssetIds.add(it)
            }
            val _ = seenNameDesc.add(item.name.lowercase() to item.description.lowercase())
        }
        if (list.size > 1) {
            list.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })
        }
        return list
    }

    fun buildSubfolderNode(
        folderId: UUID,
        parentPath: String,
        uiDepth: Int,
        pickerDepth: Int,
    ): LandmarkFolderNode {
        val _ = visitedLandmarksSubtree.add(folderId)
        val folder = folders[folderId]
        val folderName = folder?.name?.takeIf { it.isNotBlank() } ?: "Folder"
        val path = if (parentPath.isEmpty()) folderName else "$parentPath / $folderName"
        destinationFolders += LandmarkDestinationFolder(
            folderId = folderId,
            name = folderName,
            path = path,
            depth = pickerDepth,
        )
        val direct = directLandmarksIn(folderId)
        for (item in direct) {
            folderPathByItemId[item.id] = path
        }
        val childFolders = children(folderId)
            .filter { child ->
                child.id !in visitedLandmarksSubtree &&
                    child.id != trashId &&
                    !isFolderInTrash(child.id) &&
                    !isLibraryFolder(child.id)
            }
            .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
            .map { child ->
                buildSubfolderNode(
                    folderId = child.id,
                    parentPath = path,
                    uiDepth = uiDepth + 1,
                    pickerDepth = pickerDepth + 1,
                )
            }
        return LandmarkFolderNode(
            folderId = folderId,
            name = folderName,
            path = path,
            depth = uiDepth,
            isVirtualOther = false,
            isLoaded = folderId in loaded,
            directLandmarks = direct,
            subfolders = childFolders,
        )
    }

    val rootLandmarks: List<InventoryItem>
    val rootSubfolders: List<LandmarkFolderNode>
    if (landmarksRootId != null) {
        val _ = visitedLandmarksSubtree.add(landmarksRootId)
        val rootName = folders[landmarksRootId]?.name?.takeIf { it.isNotBlank() } ?: "Landmarks"
        destinationFolders += LandmarkDestinationFolder(
            folderId = landmarksRootId,
            name = rootName,
            path = rootName,
            depth = 0,
        )
        rootLandmarks = directLandmarksIn(landmarksRootId)
        for (item in rootLandmarks) {
            folderPathByItemId[item.id] = rootName
        }
        rootSubfolders = children(landmarksRootId)
            .filter { child ->
                child.id !in visitedLandmarksSubtree &&
                    child.id != trashId &&
                    !isFolderInTrash(child.id) &&
                    !isLibraryFolder(child.id)
            }
            .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
            .map { child ->
                buildSubfolderNode(
                    folderId = child.id,
                    parentPath = rootName,
                    uiDepth = 0,
                    pickerDepth = 1,
                )
            }
    } else {
        rootLandmarks = emptyList()
        rootSubfolders = emptyList()
    }

    fun folderPathFor(folderId: UUID): String {
        val segments = ArrayList<String>()
        var cur: UUID? = folderId
        val seen = HashSet<UUID>()
        while (cur != null && cur != rootId && seen.add(cur)) {
            val folder = folders[cur] ?: break
            val name = folder.name.trim()
            if (name.isNotEmpty()) {
                segments += name
            }
            cur = folder.parentId
        }
        if (segments.isEmpty()) return "Other Folders"
        segments.reverse()
        return segments.joinToString(" / ")
    }

    val otherLandmarks = ArrayList<InventoryItem>()
    for ((folderId, candidates) in index.candidatesByFolder) {
        if (
            folderId in visitedLandmarksSubtree ||
            folderId == trashId ||
            folderId == favId ||
            isFolderInTrash(folderId) ||
            isLibraryFolder(folderId)
        ) {
            continue
        }
        val checkOrphanLibrary = folderId !in folders
        val pathLabel = folderPathFor(folderId)
        for (item in candidates) {
            if (checkOrphanLibrary && isLibraryItem(item)) continue
            val resolved = index.resolveItem(item)
            if (effectiveAssetTypeForResolved(resolved) != 3) continue
            otherLandmarks += item
            folderPathByItemId[item.id] = pathLabel
            resolved.assetId?.let {
                val _ = seenAssetIds.add(it)
            }
            val _ = seenNameDesc.add(item.name.lowercase() to item.description.lowercase())
        }
    }
    if (favId != null) {
        val favCandidates = index.candidatesByFolder[favId]
        if (favCandidates != null) {
            val favLabel = folders[favId]?.name?.takeIf { it.isNotBlank() } ?: "Favorites"
            for (item in favCandidates) {
                val resolved = index.resolveItem(item)
                if (effectiveAssetTypeForResolved(resolved) != 3) continue
                val resolvedAsset = resolved.assetId
                val alreadyPresent = (resolvedAsset != null && resolvedAsset in seenAssetIds) ||
                    (item.name.lowercase() to item.description.lowercase()) in seenNameDesc
                if (!alreadyPresent) {
                    otherLandmarks += item
                    folderPathByItemId[item.id] = favLabel
                }
            }
        }
    }
    if (otherLandmarks.size > 1) {
        otherLandmarks.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })
    }
    val otherNode = if (otherLandmarks.isNotEmpty()) {
        LandmarkFolderNode(
            folderId = null,
            name = "Other Folders",
            path = "Other Folders",
            depth = 0,
            isVirtualOther = true,
            isLoaded = true,
            directLandmarks = otherLandmarks,
        )
    } else {
        null
    }
    return LandmarkFolderTree(
        rootFolderId = landmarksRootId,
        rootLandmarks = rootLandmarks,
        subfolders = rootSubfolders,
        otherFoldersNode = otherNode,
        folderPathByItemId = folderPathByItemId,
        destinationFolders = destinationFolders,
    )
}

/**
 * Extract all non-Trash, non-Library landmarks across loaded inventory folders, preferring entries
 * outside `Favorites` (`typeDefault == 23`) to avoid duplicating pinned copies while
 * still including landmarks that only live inside `Favorites`, without building [itemById].
 */
internal fun InventoryState.extractAllLandmarksHelper(): List<InventoryItem> {
    val index = landmarkIndex
    if (index.candidatesByFolder.isEmpty()) return emptyList()
    val trashId = trashFolderId()
    val favId = favoritesFolderId()
    val primary = ArrayList<InventoryItem>()
    val seenAssetIds = HashSet<UUID>()
    val seenNameDesc = HashSet<Pair<String, String>>()
    for ((folderId, candidates) in index.candidatesByFolder) {
        if (folderId == trashId || folderId == favId || isFolderInTrash(folderId) || isLibraryFolder(folderId)) continue
        val checkOrphanLibrary = folderId !in folders
        for (item in candidates) {
            if (checkOrphanLibrary && isLibraryItem(item)) continue
            val resolved = index.resolveItem(item)
            if (effectiveAssetTypeForResolved(resolved) != 3) continue
            primary += item
            resolved.assetId?.let { seenAssetIds += it }
            seenNameDesc += item.name.lowercase() to item.description.lowercase()
        }
    }
    if (favId != null) {
        val favCandidates = index.candidatesByFolder[favId]
        if (favCandidates != null) {
            for (item in favCandidates) {
                val resolved = index.resolveItem(item)
                if (effectiveAssetTypeForResolved(resolved) != 3) continue
                val resolvedAsset = resolved.assetId
                val alreadyPresent = (resolvedAsset != null && resolvedAsset in seenAssetIds) ||
                    (item.name.lowercase() to item.description.lowercase()) in seenNameDesc
                if (!alreadyPresent) {
                    primary += item
                }
            }
        }
    }
    if (primary.size > 1) {
        primary.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })
    }
    return primary
}

/** Deduplicated list of all currently loaded items across loaded folders. Excludes Library items by default. */
internal fun InventoryState.allLoadedItemsHelper(
    excludeTrash: Boolean = false,
    excludeLibrary: Boolean = true,
): List<InventoryItem> {
    val seen = HashSet<UUID>()
    val result = ArrayList<InventoryItem>()
    for ((folderId, folderItems) in items) {
        if (excludeLibrary && isLibraryFolder(folderId)) continue
        for (item in folderItems) {
            if (excludeLibrary && isLibraryItem(item)) continue
            if (excludeTrash && isItemInTrash(item)) continue
            if (seen.add(item.id)) {
                result.add(item)
            }
        }
    }
    return result
}

/** Deduplicated list of all currently loaded Library items. */
internal fun InventoryState.allLoadedLibraryItemsHelper(): List<InventoryItem> {
    if (libraryRootId == null) return emptyList()
    val seen = HashSet<UUID>()
    val result = ArrayList<InventoryItem>()
    for ((folderId, folderItems) in items) {
        if (!isLibraryFolder(folderId)) continue
        for (item in folderItems) {
            if (seen.add(item.id)) {
                result.add(item)
            }
        }
    }
    return result
}
