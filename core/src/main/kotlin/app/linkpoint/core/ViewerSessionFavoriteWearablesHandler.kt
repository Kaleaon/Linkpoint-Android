package app.linkpoint.core

import app.linkpoint.core.model.FavoriteWearableEntry
import app.linkpoint.core.model.FavoriteWearablesSnapshot
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

internal object FavoriteWearablesFolders {
    const val FIRESTORM_FOLDER_NAME = "#Firestorm"
    const val WEARABLE_FAVORITES_FOLDER_NAME = "#Wearable Favorites"
    const val ASSET_CLOTHING = 5
    const val ASSET_OBJECT = 6
    const val ASSET_LINK = 24
    const val ASSET_MESH = 49
    const val INV_TYPE_OBJECT = 6
    const val INV_TYPE_ATTACHMENT = 17
    const val INV_TYPE_WEARABLE = 18
    const val INV_TYPE_MESH = 22
}

internal fun InventoryState.findFirestormFolderId(): UUID? {
    val personalRoot = rootId ?: return null
    val trashId = trashFolderId()
    return folders.values.firstOrNull { folder ->
        folder.parentId == personalRoot &&
            folder.id != trashId &&
            !isLibraryFolder(folder.id) &&
            !isFolderInTrash(folder.id) &&
            folder.name.equals(FavoriteWearablesFolders.FIRESTORM_FOLDER_NAME, ignoreCase = true)
    }?.id
}

internal fun InventoryState.findFavoriteWearablesRootFolderId(): UUID? {
    val firestormId = findFirestormFolderId() ?: return null
    return folders.values.firstOrNull { folder ->
        folder.parentId == firestormId &&
            !isLibraryFolder(folder.id) &&
            !isFolderInTrash(folder.id) &&
            folder.name.equals(FavoriteWearablesFolders.WEARABLE_FAVORITES_FOLDER_NAME, ignoreCase = true)
    }?.id
}

internal fun InventoryState.extractFavoriteWearablesSnapshot(): FavoriteWearablesSnapshot {
    val firestormId = findFirestormFolderId()
    val rootFavId = findFavoriteWearablesRootFolderId()
        ?: return FavoriteWearablesSnapshot(
            firestormFolderId = firestormId,
            loadedFolderIds = if (firestormId != null && firestormId in loaded) setOf(firestormId) else emptySet(),
        )

    val subfolders = folders.values
        .filter { folder ->
            folder.parentId == rootFavId &&
                !isLibraryFolder(folder.id) &&
                !isFolderInTrash(folder.id)
        }
        .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })

    val folderOrder = ArrayList<Pair<UUID, String>>(1 + subfolders.size)
    folderOrder.add(rootFavId to "")
    for (subfolder in subfolders) {
        folderOrder.add(subfolder.id to subfolder.name)
    }

    val loadedIds = LinkedHashSet<UUID>()
    if (firestormId != null && firestormId in loaded) {
        val _ = loadedIds.add(firestormId)
    }
    val entries = ArrayList<FavoriteWearableEntry>()
    val favoriteTargetIds = LinkedHashSet<UUID>()

    for ((folderId, folderName) in folderOrder) {
        if (folderId in loaded) {
            val _ = loadedIds.add(folderId)
        }
        val folderItems = items[folderId].orEmpty()
        for (item in folderItems) {
            val entry = toFavoriteWearableEntry(item, folderId, folderName) ?: continue
            entries.add(entry)
            if (!entry.isBroken) {
                val _ = favoriteTargetIds.add(entry.targetItemId)
            }
        }
    }

    return FavoriteWearablesSnapshot(
        firestormFolderId = firestormId,
        rootFolderId = rootFavId,
        subfolders = subfolders,
        entries = entries,
        favoriteTargetIds = favoriteTargetIds,
        loadedFolderIds = loadedIds,
    )
}

private fun InventoryState.toFavoriteWearableEntry(
    item: InventoryItem,
    folderId: UUID,
    folderName: String,
): FavoriteWearableEntry? {
    if (item.assetType == FavoriteWearablesFolders.ASSET_LINK) {
        val rawTargetId = item.assetId
        if (rawTargetId == null || rawTargetId == Messages.NULL_UUID) {
            return FavoriteWearableEntry(
                linkItem = item,
                resolvedItem = null,
                targetItemId = item.id,
                folderId = folderId,
                folderName = folderName,
                isBroken = true,
                effectiveAssetType = inferAssetTypeFromLink(item),
                displayName = item.name,
                creationDate = item.creationDate,
            )
        }
        val target = findItem(rawTargetId)
        val isBroken = target == null || isItemInTrash(target)
        if (!isBroken && !InventoryState.isFavoriteWearableAssetType(target.assetType)) {
            return null
        }
        val effectiveType = target?.assetType ?: inferAssetTypeFromLink(item)
        val displayName = target?.name?.takeIf { it.isNotBlank() } ?: item.name
        return FavoriteWearableEntry(
            linkItem = item,
            resolvedItem = if (isBroken) null else target,
            targetItemId = rawTargetId,
            folderId = folderId,
            folderName = folderName,
            isBroken = isBroken,
            effectiveAssetType = effectiveType,
            displayName = displayName,
            creationDate = item.creationDate,
        )
    }

    if (!item.isLink && InventoryState.isFavoriteWearableAssetType(item.assetType)) {
        return FavoriteWearableEntry(
            linkItem = item,
            resolvedItem = item,
            targetItemId = item.id,
            folderId = folderId,
            folderName = folderName,
            isBroken = false,
            effectiveAssetType = item.assetType,
            displayName = item.name,
            creationDate = item.creationDate,
        )
    }

    return null
}

private fun inferAssetTypeFromLink(linkItem: InventoryItem): Int = when (linkItem.invType) {
    FavoriteWearablesFolders.INV_TYPE_OBJECT,
    FavoriteWearablesFolders.INV_TYPE_ATTACHMENT,
    -> FavoriteWearablesFolders.ASSET_OBJECT

    FavoriteWearablesFolders.INV_TYPE_MESH -> FavoriteWearablesFolders.ASSET_MESH

    FavoriteWearablesFolders.INV_TYPE_WEARABLE -> FavoriteWearablesFolders.ASSET_CLOTHING

    else -> FavoriteWearablesFolders.ASSET_CLOTHING
}

internal fun ViewerSession.publishDerivedFavoriteWearables() {
    synchronized(favoriteWearablesPublishLock) {
        val effective = _inventory.value
        if (effective === lastPublishedFavoriteWearablesState) return
        lastPublishedFavoriteWearablesState = effective
        val nextSnapshot = effective.extractFavoriteWearablesSnapshot()
        if (nextSnapshot != _favoriteWearablesSnapshot.value) {
            _favoriteWearablesSnapshot.value = nextSnapshot
        }
        if (nextSnapshot.entries != _favoriteWearables.value) {
            _favoriteWearables.value = nextSnapshot.entries
        }
        if (nextSnapshot.subfolders != _favoriteWearableSubfolders.value) {
            _favoriteWearableSubfolders.value = nextSnapshot.subfolders
        }
    }
}

internal suspend fun ViewerSession.ensureFavoriteWearablesLoadedAsyncImpl(): UUID? {
    if (_state.value != app.linkpoint.core.model.ConnectionState.CONNECTED) {
        return _inventory.value.findFavoriteWearablesRootFolderId()
    }
    var inv = _inventory.value
    val rootId = inv.rootId
    if (rootId != null && rootId !in inv.loaded) {
        fetchInventoryFolder(rootId, force = false)
        inv = _inventory.value
    }
    val firestormId = inv.findFirestormFolderId() ?: return null
    if (firestormId !in inv.loaded) {
        fetchInventoryFolder(firestormId, force = false)
        inv = _inventory.value
    }
    val rootFavId = inv.findFavoriteWearablesRootFolderId() ?: return null
    if (rootFavId !in inv.loaded) {
        fetchInventoryFolder(rootFavId, force = false)
        inv = _inventory.value
    }
    val subfoldersToFetch = inv.folders.values
        .filter { it.parentId == rootFavId && !inv.isLibraryFolder(it.id) && !inv.isFolderInTrash(it.id) && it.id !in inv.loaded }
        .map { it.id }
    if (subfoldersToFetch.isNotEmpty()) {
        val _ = fetchInventoryFoldersBatchImpl(subfoldersToFetch, requireAllRequested = false)
        inv = _inventory.value
    }
    val allLinks = inv.extractFavoriteWearablesSnapshot().entries
        .map { it.linkItem }
        .filter { it.isLink }
    if (allLinks.isNotEmpty()) {
        ensureLinkTargetsLoaded(allLinks)
    }
    publishDerivedFavoriteWearables()
    return rootFavId
}

internal suspend fun ViewerSession.resolveOrCreateFavoriteWearablesFolderAsyncImpl(): UUID {
    requireConnected()
    var inv = _inventory.value
    val personalRootId = inv.rootId
        ?: throw IllegalStateException("Inventory root folder is not loaded.")
    if (personalRootId !in inv.loaded) {
        fetchInventoryFolder(personalRootId, force = false)
        inv = _inventory.value
    }
    val firestormId = inv.findFirestormFolderId()
        ?: createInventoryFolderAsync(
            parentId = personalRootId,
            name = FavoriteWearablesFolders.FIRESTORM_FOLDER_NAME,
            folderType = -1,
        )
    inv = _inventory.value
    if (firestormId !in inv.loaded) {
        fetchInventoryFolder(firestormId, force = false)
        inv = _inventory.value
    }
    val rootFavId = inv.findFavoriteWearablesRootFolderId()
        ?: createInventoryFolderAsync(
            parentId = firestormId,
            name = FavoriteWearablesFolders.WEARABLE_FAVORITES_FOLDER_NAME,
            folderType = -1,
        )
    publishDerivedFavoriteWearables()
    return rootFavId
}

internal suspend fun ViewerSession.addFavoriteWearableAsyncImpl(
    itemId: UUID,
    subfolderId: UUID? = null,
): UUID {
    requireConnected()
    val state = _inventory.value
    val rawItem = state.findItem(itemId)
        ?: throw IllegalArgumentException("Item not found: $itemId")
    val targetItem = if (rawItem.isLink) {
        val resolved = state.resolveItem(rawItem)
        if (resolved.id != rawItem.id) resolved else rawItem
    } else {
        rawItem
    }
    requireLinkTargetEligible(state, targetItem)
    require(InventoryState.isFavoriteWearableAssetType(targetItem.assetType)) {
        "Only clothing, body parts, and attachments can be added to Favorite Wearables."
    }

    val rootFavId = resolveOrCreateFavoriteWearablesFolderAsyncImpl()
    val _ = ensureFavoriteWearablesLoadedAsyncImpl()
    val refreshed = _inventory.value
    val snapshot = refreshed.extractFavoriteWearablesSnapshot()

    // Deduplicate by resolved target item UUID across root and subfolders.
    snapshot.entries.firstOrNull { entry ->
        !entry.isBroken && entry.targetItemId == targetItem.id
    }?.let { existing ->
        return existing.linkItem.id
    }

    val destinationFolderId = if (subfolderId != null) {
        val subfolder = refreshed.folders[subfolderId]
        require(subfolder != null && subfolder.parentId == rootFavId && !refreshed.isFolderInTrash(subfolderId)) {
            "Target subfolder is not inside #Wearable Favorites."
        }
        subfolderId
    } else {
        rootFavId
    }

    val linkId = createInventoryLinkAsync(
        itemId = targetItem.id,
        targetFolderId = destinationFolderId,
        name = targetItem.name,
    )
    publishDerivedFavoriteWearables()
    return linkId
}

private fun ViewerSession.resolveSafeFavoriteWearableMoveDestination(
    state: InventoryState,
    assetType: Int,
    rootFavId: UUID?,
): UUID? {
    val trashId = state.trashFolderId()
    val candidates = listOfNotNull(
        defaultFolderForAssetType(assetType),
        state.rootId,
    ).distinct()
    return candidates.firstOrNull { destId ->
        destId != Messages.NULL_UUID &&
            destId != trashId &&
            !state.isFolderInTrash(destId) &&
            (rootFavId == null || !state.isInSubtree(destId, rootFavId)) &&
            state.destinationValidationReason(destId, allowTrash = false) == null
    }
}

internal suspend fun ViewerSession.removeFavoriteWearableAsyncImpl(itemIdOrLinkId: UUID): Boolean {
    requireConnected()
    val _ = ensureFavoriteWearablesLoadedAsyncImpl()
    val state = _inventory.value
    val snapshot = state.extractFavoriteWearablesSnapshot()
    val matchingEntries = snapshot.entries.filter { entry ->
        entry.linkItem.id == itemIdOrLinkId || entry.targetItemId == itemIdOrLinkId
    }
    if (matchingEntries.isEmpty()) return false

    val moveDestinations = HashMap<UUID, UUID>()
    for (entry in matchingEntries) {
        if (!entry.linkItem.isLink) {
            val destId = resolveSafeFavoriteWearableMoveDestination(
                state = state,
                assetType = entry.linkItem.assetType,
                rootFavId = snapshot.rootFolderId,
            ) ?: throw IllegalStateException(
                "No safe destination folder available to move '${entry.linkItem.name}' out of Favorite Wearables.",
            )
            moveDestinations[entry.linkItem.id] = destId
        }
    }

    for (entry in matchingEntries) {
        if (entry.linkItem.isLink) {
            removeInventoryItemAsync(entry.linkItem.id)
        } else {
            val destId = moveDestinations.getValue(entry.linkItem.id)
            moveInventoryItemAsync(entry.linkItem.id, destId)
        }
    }
    publishDerivedFavoriteWearables()
    return true
}

internal suspend fun ViewerSession.createFavoriteWearablesSubfolderAsyncImpl(name: String): UUID {
    requireConnected()
    val cleanName = name.trim().take(63)
    require(cleanName.isNotEmpty()) { "Subfolder name cannot be blank." }
    val rootFavId = resolveOrCreateFavoriteWearablesFolderAsyncImpl()
    val _ = ensureFavoriteWearablesLoadedAsyncImpl()
    val existing = _inventory.value.extractFavoriteWearablesSnapshot().subfolders.firstOrNull { folder ->
        folder.name.equals(cleanName, ignoreCase = true)
    }
    if (existing != null) return existing.id
    val newId = createInventoryFolderAsync(
        parentId = rootFavId,
        name = cleanName,
        folderType = -1,
    )
    publishDerivedFavoriteWearables()
    return newId
}
