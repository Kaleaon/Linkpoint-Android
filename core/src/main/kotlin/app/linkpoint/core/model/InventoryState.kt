package app.linkpoint.core.model

import java.util.UUID

/** The resident's inventory as far as it has been fetched: the folder tree from login plus folder contents on demand. */
data class InventoryState(
    val rootId: UUID? = null,
    val folders: Map<UUID, InventoryFolder> = emptyMap(),
    val items: Map<UUID, List<InventoryItem>> = emptyMap(),
    /** Folders whose contents have been fetched. */
    val loaded: Set<UUID> = emptySet(),
    val libraryRootId: UUID? = null,
    val libraryOwnerId: UUID? = null,
    /** Client-local per-account custom folder UUIDs protected by the resident from rename, move, delete, or share. */
    val userProtectedFolderIds: Set<UUID> = emptySet(),
    /** Session-scoped folder UUIDs created or emptied during the current session so they stay visible. */
    val sessionPinnedFolderIds: Set<UUID> = emptySet(),
) {
    @Volatile
    private var precomputedItemIndex: InventoryItemIndex? = null

    private val itemIndexLazy: Lazy<InventoryItemIndex> = lazy(LazyThreadSafetyMode.PUBLICATION) {
        precomputedItemIndex ?: InventoryItemIndex.fromItems(items)
    }

    private val itemIndex: InventoryItemIndex
        get() = precomputedItemIndex ?: itemIndexLazy.value

    fun isItemByIdInitialized(): Boolean = precomputedItemIndex != null || itemIndexLazy.isInitialized()

    internal fun itemIndexIfInitialized(): InventoryItemIndex? = precomputedItemIndex
        ?: if (itemIndexLazy.isInitialized()) itemIndexLazy.value else null

    internal fun withItemIndex(index: InventoryItemIndex): InventoryState = apply {
        precomputedItemIndex = index
    }

    @Volatile
    private var precomputedAssetIndex: InventoryAssetIndex? = null

    private val assetIndexLazy: Lazy<InventoryAssetIndex> = lazy(LazyThreadSafetyMode.PUBLICATION) {
        precomputedAssetIndex ?: InventoryAssetIndex.fromItems(items)
    }

    private val assetIndex: InventoryAssetIndex
        get() = precomputedAssetIndex ?: assetIndexLazy.value

    fun isAssetIndexInitialized(): Boolean = precomputedAssetIndex != null || assetIndexLazy.isInitialized()

    internal fun assetIndexIfInitialized(): InventoryAssetIndex? = precomputedAssetIndex
        ?: if (assetIndexLazy.isInitialized()) assetIndexLazy.value else null

    internal fun withAssetIndex(index: InventoryAssetIndex): InventoryState = apply {
        precomputedAssetIndex = index
    }

    @Volatile
    private var precomputedFolderIndex: InventoryFolderIndex? = null

    private val folderIndexLazy: Lazy<InventoryFolderIndex> = lazy(LazyThreadSafetyMode.PUBLICATION) {
        precomputedFolderIndex ?: InventoryFolderIndex.fromState(
            folders = folders,
            loaded = loaded,
            libraryRootId = libraryRootId,
        )
    }

    internal val folderIndex: InventoryFolderIndex
        get() = precomputedFolderIndex ?: if (folders.isEmpty() && libraryRootId == null) {
            InventoryFolderIndex.EMPTY
        } else {
            folderIndexLazy.value
        }

    internal fun folderIndexIfInitialized(): InventoryFolderIndex? = precomputedFolderIndex
        ?: if (folders.isEmpty() && libraryRootId == null) {
            InventoryFolderIndex.EMPTY
        } else if (folderIndexLazy.isInitialized()) {
            folderIndexLazy.value
        } else {
            null
        }

    internal fun withFolderIndex(index: InventoryFolderIndex): InventoryState = apply {
        precomputedFolderIndex = index
    }

    @Volatile
    private var precomputedLandmarkIndex: InventoryLandmarkIndex? = null

    private val landmarkIndexLazy: Lazy<InventoryLandmarkIndex> = lazy(LazyThreadSafetyMode.PUBLICATION) {
        precomputedLandmarkIndex ?: InventoryLandmarkIndex.fromItems(items)
    }

    internal val landmarkIndex: InventoryLandmarkIndex
        get() = precomputedLandmarkIndex ?: if (items.isEmpty()) InventoryLandmarkIndex.EMPTY else landmarkIndexLazy.value

    internal fun landmarkIndexIfInitialized(): InventoryLandmarkIndex? = precomputedLandmarkIndex
        ?: if (items.isEmpty()) {
            InventoryLandmarkIndex.EMPTY
        } else if (landmarkIndexLazy.isInitialized()) {
            landmarkIndexLazy.value
        } else {
            null
        }

    internal fun withLandmarkIndex(index: InventoryLandmarkIndex): InventoryState = apply {
        precomputedLandmarkIndex = index
    }

    private val rlvSharedFolderIndexLazy: Lazy<RlvSharedFolderIndex> = lazy(LazyThreadSafetyMode.PUBLICATION) {
        RlvSharedFolderIndex.build(this)
    }

    /**
     * Lazily built, cycle-safe `#RLV` virtual folder index for this immutable inventory snapshot.
     * Automatically invalidated whenever a new [InventoryState] snapshot is produced, and never
     * initialized when RLVa is disabled.
     */
    internal val rlvSharedFolderIndex: RlvSharedFolderIndex
        get() = if (rootId == null || folders.isEmpty()) RlvSharedFolderIndex.EMPTY else rlvSharedFolderIndexLazy.value

    internal fun copyWithFolderItemsDelta(
        folders: Map<UUID, InventoryFolder> = this.folders,
        items: Map<UUID, List<InventoryItem>> = this.items,
        loaded: Set<UUID> = this.loaded,
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
        removedTreeFolderIds: Set<UUID>? = null,
        updatedTreeFolderIds: Collection<UUID>? = null,
        addedLoadedIds: Collection<UUID>? = null,
    ): InventoryState {
        val nextLandmarkIndex = landmarkIndex.applyFolderDelta(
            removedFolderIds = removedFolderIds,
            updatedFolders = updatedFolders,
        )
        val prevItemIndex = itemIndexIfInitialized()
        val nextItemIndex = when {
            prevItemIndex == null -> null

            items === this.items -> prevItemIndex

            else -> prevItemIndex.applyFolderDelta(
                prevItems = this.items,
                removedFolderIds = removedFolderIds,
                updatedFolders = updatedFolders,
            )
        }
        val prevAssetIndex = assetIndexIfInitialized()
        val nextAssetIndex = when {
            prevAssetIndex == null -> null

            items === this.items -> prevAssetIndex

            else -> prevAssetIndex.applyFolderDelta(
                prevItems = this.items,
                removedFolderIds = removedFolderIds,
                updatedFolders = updatedFolders,
            )
        }
        val prevFolderIndex = folderIndexIfInitialized()
        val nextFolderIndex = when {
            prevFolderIndex == null -> null

            folders === this.folders && loaded === this.loaded -> prevFolderIndex

            folders === this.folders -> prevFolderIndex.applyLoadedDelta(
                folders = folders,
                prevLoaded = this.loaded,
                nextLoaded = loaded,
                addedLoadedIds = addedLoadedIds,
                removedLoadedIds = if (addedLoadedIds != null) emptyList() else null,
            )

            removedTreeFolderIds != null || updatedTreeFolderIds != null -> prevFolderIndex.applyFolderDelta(
                prevFolders = this.folders,
                nextFolders = folders,
                prevLoaded = this.loaded,
                nextLoaded = loaded,
                libraryRootId = this.libraryRootId,
                removedFolderIds = removedTreeFolderIds.orEmpty(),
                updatedFolderIds = updatedTreeFolderIds.orEmpty(),
                addedLoadedIds = addedLoadedIds.orEmpty(),
            )

            else -> null
        }
        return copy(
            folders = folders,
            items = items,
            loaded = loaded,
        ).withLandmarkIndex(nextLandmarkIndex).apply {
            if (nextItemIndex != null) {
                val _ = withItemIndex(nextItemIndex)
            }
            if (nextAssetIndex != null) {
                val _ = withAssetIndex(nextAssetIndex)
            }
            if (nextFolderIndex != null) {
                val _ = withFolderIndex(nextFolderIndex)
            }
        }
    }

    internal fun copyWithSingleFolderItems(
        folderId: UUID,
        folderItems: List<InventoryItem>,
        folders: Map<UUID, InventoryFolder> = this.folders,
        items: Map<UUID, List<InventoryItem>> = this.items + (folderId to folderItems),
        loaded: Set<UUID> = this.loaded,
    ): InventoryState {
        val nextLandmarkIndex = landmarkIndex.applySingleFolderDelta(folderId, folderItems)
        val prevItemIndex = itemIndexIfInitialized()
        val nextItemIndex = prevItemIndex?.applySingleFolderDelta(
            prevItems = this.items,
            folderId = folderId,
            folderItems = folderItems,
        )
        val prevAssetIndex = assetIndexIfInitialized()
        val nextAssetIndex = prevAssetIndex?.applySingleFolderDelta(
            prevItems = this.items,
            folderId = folderId,
            folderItems = folderItems,
        )
        val prevFolderIndex = folderIndexIfInitialized()
        val nextFolderIndex = when {
            prevFolderIndex == null -> null

            folders === this.folders && loaded === this.loaded -> prevFolderIndex

            folders === this.folders -> prevFolderIndex.applyLoadedDelta(
                folders = folders,
                prevLoaded = this.loaded,
                nextLoaded = loaded,
            )

            else -> null
        }
        return copy(
            folders = folders,
            items = items,
            loaded = loaded,
        ).withLandmarkIndex(nextLandmarkIndex).apply {
            if (nextItemIndex != null) {
                val _ = withItemIndex(nextItemIndex)
            }
            if (nextAssetIndex != null) {
                val _ = withAssetIndex(nextAssetIndex)
            }
            if (nextFolderIndex != null) {
                val _ = withFolderIndex(nextFolderIndex)
            }
        }
    }

    internal val trashFolderIdCached: UUID?
        get() = folderIndex.trashFolderId

    private val lostAndFoundFolderIdCached: UUID?
        get() = folderIndex.lostAndFoundFolderId

    private val favoritesFolderIdCached: UUID?
        get() = folderIndex.favoritesFolderId

    internal val trashSubtreeIds: Set<UUID>
        get() = folderIndex.trashSubtreeIds

    private val trashDescendantCountCached: Int by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val trashId = trashFolderIdCached ?: return@lazy 0
        var total = 0
        for (folderId in trashSubtreeIds) {
            if (folderId != trashId && !isSystemProtectedFolder(folderId)) {
                total++
            }
            total += items[folderId]?.size ?: 0
        }
        total
    }

    private val currentOutfitSubtreeIds: Set<UUID> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (folders.isEmpty()) return@lazy emptySet()
        val cofRoots = LinkedHashSet<UUID>()
        currentOutfitFolderId()?.let { val _ = cofRoots.add(it) }
        for (folder in folders.values) {
            if (folder.typeDefault == 46) {
                val _ = cofRoots.add(folder.id)
            }
        }
        if (cofRoots.isEmpty()) return@lazy emptySet()
        val result = HashSet<UUID>()
        val queue = ArrayDeque<UUID>()
        for (root in cofRoots) {
            if (result.add(root)) {
                queue.addLast(root)
            }
        }
        val childIdsByParent = folderIndex.childIdsByParent
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (childId in childIdsByParent[current].orEmpty()) {
                if (result.add(childId)) {
                    queue.addLast(childId)
                }
            }
        }
        result
    }

    private val loadedItemCount: Int by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (items.isEmpty()) return@lazy 0
        var total = 0
        for ((folderId, folderItems) in items) {
            if (isLibraryFolder(folderId)) continue
            total += if (libraryOwnerId != null && folderId !in folders) {
                folderItems.count { !isLibraryItem(it) }
            } else {
                folderItems.size
            }
        }
        total
    }

    /** True when [folderId] is the grid Library root or lies inside its subtree. */
    fun isLibraryFolder(folderId: UUID): Boolean = libraryRootId != null && folderId in folderIndex.librarySubtreeIds

    /** True when [item] belongs to the read-only grid Library. */
    fun isLibraryItem(item: InventoryItem): Boolean = isLibraryFolder(item.parentId) ||
        (item.parentId !in folders && libraryOwnerId != null && item.ownerId == libraryOwnerId)

    /**
     * True when [item] is eligible to be targeted by an `AT_LINK` inventory link:
     * not a read-only Library item, not inside Current Outfit Folder, not in Trash,
     * and not already an inventory link.
     */
    fun canCreateLinkTo(item: InventoryItem): Boolean = !isLibraryItem(item) &&
        !isItemInCurrentOutfit(item) &&
        !isItemInTrash(item) &&
        !item.isLink

    /** Count of personal (non-Library) folders in [folders]. */
    fun personalFolderCount(): Int = folderIndex.personalFolderCount

    /** Count of personal (non-Library) folders whose contents have been loaded. */
    fun loadedPersonalFolderCount(): Int = loaded.count { !isLibraryFolder(it) }

    /** Count of known Library folders whose contents have not yet been loaded. */
    val unloadedLibraryFolderCount: Int
        get() = folderIndex.unloadedLibraryCount

    /** Returns the first unloaded personal (non-Library) folder UUID in [folders] iteration order, or `null` if all are loaded. */
    fun firstUnloadedPersonalFolderId(): UUID? = folderIndex.firstUnloadedPersonalFolderId

    /** Returns the first unloaded Library folder UUID in [folders] iteration order, or `null` if all are loaded. */
    fun firstUnloadedLibraryFolderId(): UUID? = folderIndex.firstUnloadedLibraryFolderId

    fun children(folder: UUID): List<InventoryFolder> {
        val childIds = folderIndex.childIdsByParent[folder] ?: return emptyList()
        if (childIds.isEmpty()) return emptyList()
        val result = ArrayList<InventoryFolder>(childIds.size)
        for (childId in childIds) {
            folders[childId]?.let { result.add(it) }
        }
        return result
    }

    fun resolveStarterOutfitsRootId(): UUID? = resolveStarterOutfitsRootIdHelper()

    fun collectStarterOutfitEntries(
        requireLoadedLeaves: Boolean = false,
    ): Pair<UUID?, List<StarterOutfitEntry>> = collectStarterOutfitEntriesHelper(requireLoadedLeaves)

    fun resolveCharacterTestStarterFolder(gender: CharacterTestGender): InventoryFolder? = resolveCharacterTestStarterFolderHelper(gender)

    fun unloadedCharacterTestLibraryFolderIds(): List<UUID> = unloadedCharacterTestLibraryFolderIdsHelper()

    fun isWearableOutfitFolder(folder: InventoryFolder): Boolean = isWearableOutfitFolderHelper(folder)

    fun collectPersonalOutfitsTree(
        myOutfitsId: UUID? = personalSystemFolderId(48),
    ): PersonalOutfitsTree = collectPersonalOutfitsTreeHelper(myOutfitsId)

    /** Find an item anywhere in the currently loaded folders by its [itemId]. */
    fun findItem(itemId: UUID): InventoryItem? = if (items.isEmpty()) null else itemIndex.find(itemId)

    /**
     * Find a loaded item matching [assetId], optionally filtered by [assetType] and/or non-blank
     * item names, using the lazy incremental asset-ID index.
     */
    fun findItemByAssetId(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = false,
    ): InventoryItem? = if (items.isEmpty()) {
        null
    } else {
        assetIndex.findItem(
            assetId = assetId,
            assetType = assetType,
            requireNonBlankName = requireNonBlankName,
        )
    }

    /**
     * Resolve a loaded item's display name by [assetId], optionally filtered by [assetType] and
     * skipping blank names by default, using the lazy incremental asset-ID index.
     */
    fun findItemNameByAssetId(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = true,
    ): String? = if (items.isEmpty()) {
        null
    } else {
        assetIndex.findItemName(
            assetId = assetId,
            assetType = assetType,
            requireNonBlankName = requireNonBlankName,
        )
    }

    /**
     * Find a tracked landmark (`assetType == 3`) or link (`assetType == 24`) item by its [itemId]
     * using [landmarkIndex] without triggering [itemIndex] initialization.
     */
    fun findLandmarkItem(itemId: UUID): InventoryItem? = landmarkIndex.targetById[itemId]

    /**
     * Resolve `AT_LINK` (`assetType == 24`) chains for landmarks using [landmarkIndex] without
     * triggering [itemIndex] initialization when the target landmark is not yet loaded.
     */
    fun resolveLandmarkItem(item: InventoryItem): InventoryItem = landmarkIndex.resolveItem(item)

    /**
     * Follow `AT_LINK` (`assetType == 24`) targets when the linked target item is loaded in
     * [items]. Returns the original [item] if it is not a link or its target is not loaded yet.
     */
    fun resolveItem(item: InventoryItem): InventoryItem {
        if (item.assetType != 24) return item
        // Landmark/link targets are already in the incremental landmark
        // index: resolving a tracked chain (e.g. a Favorites AT_LINK to a
        // loaded landmark, which automatic favorite resolution does on
        // every crawl wave) must not build the full itemById map. Chains
        // ending at an untracked or missing target fall through to the
        // full lookup below, preserving the previous result exactly.
        val tracked = landmarkIndex.resolveItem(item)
        if (tracked.assetType != 24) return tracked
        var cur = item
        val visited = HashSet<UUID>()
        while (cur.assetType == 24 && visited.add(cur.id)) {
            val targetId = cur.assetId ?: break
            cur = findItem(targetId) ?: break
        }
        return cur
    }

    /** Return the target item UUID for an `AT_LINK` item, or `item.id` when direct/unresolved. */
    fun linkTargetId(item: InventoryItem): UUID {
        if (item.assetType != 24) return item.id
        val tracked = landmarkIndex.resolveItem(item)
        if (tracked.assetType != 24) return tracked.id
        var cur = item
        val visited = HashSet<UUID>()
        while (cur.assetType == 24 && visited.add(cur.id)) {
            val targetId = cur.assetId ?: break
            val next = findItem(targetId) ?: return targetId
            cur = next
        }
        return cur.id
    }

    /**
     * Return the validated target item UUID for [item], or `null` when an `AT_LINK` has a null or
     * zero (`00000000-0000-0000-0000-000000000000`) target UUID, forms a cycle, or when a direct
     * item has a zero UUID.
     */
    fun validatedLinkTargetId(item: InventoryItem): UUID? {
        val zeroUuid = UUID(0L, 0L)
        if (item.assetType != 24) return item.id.takeUnless { it == zeroUuid }
        var cur = item
        val visited = HashSet<UUID>()
        while (cur.assetType == 24) {
            if (!visited.add(cur.id)) return null
            val targetId = cur.assetId ?: return null
            if (targetId == zeroUuid || targetId in visited) return null
            val next = findItem(targetId) ?: return targetId
            cur = next
        }
        return cur.id.takeUnless { it == zeroUuid }
    }

    /** Return the target folder UUID for an `AT_LINK_FOLDER` (`assetType == 25`) item when present in [folders]. */
    fun resolveLinkedFolderId(item: InventoryItem): UUID? {
        if (item.assetType != 25) return null
        val targetId = item.assetId ?: return null
        return targetId.takeIf { it in folders }
    }

    /**
     * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
     * (`assetType == 25`) entries using [resolveLinkedFolderId], skipping any folder located
     * under Trash via [isFolderInTrash].
     */
    fun activeBaseOutfitFolderId(cofId: UUID? = currentOutfitFolderId()): UUID? {
        if (cofId == null) return null
        val cofItems = items[cofId].orEmpty()
        for (item in cofItems) {
            if (item.assetType != 25) continue
            val resolvedFolderId = resolveLinkedFolderId(item)
            if (resolvedFolderId != null && !isFolderInTrash(resolvedFolderId)) {
                return resolvedFolderId
            }
        }
        return null
    }

    /**
     * Determine the effective asset type of [item], resolving `AT_LINK` targets when loaded
     * and falling back to [InventoryItem.invType] when the target folder has not been fetched.
     */
    fun effectiveAssetType(item: InventoryItem): Int = effectiveAssetTypeForResolved(resolveItem(item))

    /**
     * True when [item] (or its resolved `AT_LINK` target / unloaded link `invType` fallback)
     * is an attachable object (`6`) or mesh (`49`).
     */
    fun isAttachableItem(item: InventoryItem): Boolean = isAttachableAssetType(effectiveAssetType(item))

    /**
     * True when [item] (or its resolved `AT_LINK` target / unloaded link `invType` fallback)
     * is eligible for Favorite Wearables (clothing `5`, body part `13`, object `6`, or mesh `49`).
     */
    fun isFavoriteWearableItem(item: InventoryItem): Boolean = isFavoriteWearableAssetType(effectiveAssetType(item))

    /**
     * Determine the effective asset type from an already-resolved [InventoryItem] (the result of
     * [resolveItem]), avoiding redundant link resolution in hot filtering loops.
     */
    fun effectiveAssetTypeForResolved(resolved: InventoryItem): Int {
        if (resolved.assetType != 24) return resolved.assetType
        return when (resolved.invType) {
            0, 15 -> {
                0
            }

            1 -> {
                1
            }

            2 -> {
                2
            }

            3 -> {
                3
            }

            6, 17 -> {
                6
            }

            7 -> {
                7
            }

            10 -> {
                10
            }

            18 -> {
                val code = resolved.flags and 0xFF
                if (code in 1..16 && WearableType.fromCode(code)?.isBodyPart == true) 13 else 5
            }

            19 -> {
                20
            }

            20 -> {
                21
            }

            22 -> {
                49
            }

            25 -> {
                56
            }

            26 -> {
                57
            }

            else -> {
                resolved.assetType
            }
        }
    }

    /**
     * True when [item] resolves to an unloaded wearable link (`assetType == 24`, `invType == 18`)
     * with `(flags and 0xFF) == 0`, whose underlying target could be either a mandatory `SHAPE`
     * body part or an AISv3 zero-flag clothing wearable.
     */
    fun isUnresolvedAmbiguousWearableLink(item: InventoryItem): Boolean {
        val resolved = resolveItem(item)
        return resolved.assetType == 24 && resolved.invType == 18 && (resolved.flags and 0xFF) == 0
    }

    /** Resolve the [WearableType] for [item], inspecting loaded link targets when available. */
    fun resolveWearableType(item: InventoryItem): WearableType? {
        val resolved = resolveItem(item)
        return when (resolved.assetType) {
            13 -> WearableType.fromCode(resolved.flags and 0xFF)?.takeIf { it.isBodyPart } ?: WearableType.SHAPE

            5 -> WearableType.fromCode(resolved.flags and 0xFF)?.takeIf { !it.isBodyPart } ?: WearableType.SHIRT

            24 -> if (resolved.invType == 18) {
                val code = resolved.flags and 0xFF
                if (code in 1..16) WearableType.fromCode(code) else null
            } else {
                null
            }

            else -> null
        }
    }

    /** Returns the first personal (non-Library) system folder matching [typeDefault], or `null` if absent. */
    fun personalSystemFolder(typeDefault: Int): InventoryFolder? = personalSystemFolderId(typeDefault)?.let { folders[it] }

    /** Returns the UUID of the first personal (non-Library) system folder matching [typeDefault], or `null` if absent. */
    fun personalSystemFolderId(typeDefault: Int): UUID? = if (typeDefault < 0) null else folderIndex.personalFolderIdsByTypeDefault[typeDefault]?.firstOrNull()

    fun personalSystemFolders(typeDefault: Int): List<InventoryFolder> = personalSystemFoldersHelper(typeDefault)

    fun trashFolderId(): UUID? = trashFolderIdCached

    fun trashDescendantCount(): Int = trashDescendantCountCached

    fun lostAndFoundFolderId(): UUID? = lostAndFoundFolderIdCached

    fun favoritesFolderId(): UUID? = favoritesFolderIdCached

    fun landmarksFolderId(): UUID? = personalSystemFolderId(3)

    fun extractFavoriteLandmarks(customOrder: List<UUID> = emptyList()): List<InventoryItem> = extractFavoriteLandmarksHelper(customOrder)

    fun extractLandmarkFolderTree(): LandmarkFolderTree = extractLandmarkFolderTreeHelper()

    fun extractAllLandmarks(): List<InventoryItem> = extractAllLandmarksHelper()

    fun receivedItemsFolderId(): UUID? = personalSystemFolderId(50)

    fun marketplaceListingsFolderId(): UUID? = personalSystemFolderId(53)

    fun currentOutfitFolderId(): UUID? = personalSystemFolderId(46)

    fun suitcaseFolderId(): UUID? = personalSystemFolderId(100)

    fun allLoadedItems(
        excludeTrash: Boolean = false,
        excludeLibrary: Boolean = true,
    ): List<InventoryItem> = allLoadedItemsHelper(excludeTrash = excludeTrash, excludeLibrary = excludeLibrary)

    fun allLoadedLibraryItems(): List<InventoryItem> = allLoadedLibraryItemsHelper()

    /** Total number of distinct loaded personal items across loaded non-Library folders. */
    fun totalLoadedItemCount(): Int = loadedItemCount

    fun isSystemProtectedFolder(folderId: UUID): Boolean = isSystemProtectedFolderHelper(folderId)

    fun isUserProtectedFolder(folderId: UUID): Boolean = folderId in userProtectedFolderIds && !isSystemProtectedFolder(folderId)

    fun isProtectedFolder(folderId: UUID): Boolean = isSystemProtectedFolder(folderId) || isUserProtectedFolder(folderId)

    fun firstProtectedDescendant(folderId: UUID): InventoryFolder? = firstProtectedDescendantHelper(folderId)

    fun hasProtectedDescendant(folderId: UUID): Boolean = firstProtectedDescendant(folderId) != null

    fun firstProtectedAncestor(folderId: UUID): InventoryFolder? = firstProtectedAncestorHelper(folderId)

    fun protectingUserFolder(folderId: UUID): InventoryFolder? = protectingUserFolderHelper(folderId)

    fun isInUserProtectedSubtree(folderId: UUID): Boolean = isInUserProtectedSubtreeHelper(folderId)

    fun isItemInUserProtectedSubtree(item: InventoryItem): Boolean = isInUserProtectedSubtree(item.parentId)

    fun canToggleUserProtection(folderId: UUID): Boolean = canToggleUserProtectionHelper(folderId)

    fun isInSubtree(
        folderOrAncestorId: UUID,
        ancestorId: UUID,
    ): Boolean = isInSubtreeHelper(folderOrAncestorId, ancestorId)

    fun isItemInTrash(item: InventoryItem): Boolean = isItemInTrashHelper(item)

    fun isItemOrTargetInTrash(
        item: InventoryItem,
        resolved: InventoryItem? = null,
    ): Boolean = isItemOrTargetInTrashHelper(item, resolved)

    fun isFolderInTrash(folderId: UUID): Boolean = isFolderInTrashHelper(folderId)

    fun isInCurrentOutfit(folderId: UUID): Boolean = folderId in currentOutfitSubtreeIds

    fun isCurrentOutfitFolder(folderId: UUID): Boolean = folderId in currentOutfitSubtreeIds

    fun isItemInCurrentOutfit(item: InventoryItem): Boolean = isCurrentOutfitFolder(item.parentId)

    fun isInSuitcase(folderId: UUID): Boolean = isInSuitcaseHelper(folderId)

    fun isItemInSuitcase(item: InventoryItem): Boolean = isItemInSuitcaseHelper(item)

    fun isInMarketplaceListings(folderId: UUID): Boolean = isInMarketplaceListingsHelper(folderId)

    fun isItemInMarketplaceListings(item: InventoryItem): Boolean = isItemInMarketplaceListingsHelper(item)

    fun activeWornItemIds(
        wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        wornAttachmentIds: Set<UUID> = emptySet(),
    ): Set<UUID> = activeWornItemIdsHelper(wornWearables = wornWearables, wornAttachmentIds = wornAttachmentIds)

    fun firstWornDescendantItem(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): InventoryItem? = firstWornDescendantItemHelper(folderId, activeWornItemIds)

    fun hasWornDescendant(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): Boolean = firstWornDescendantItem(folderId, activeWornItemIds) != null

    fun firstWornNoCopyDescendantItem(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): InventoryItem? = firstWornNoCopyDescendantItemHelper(folderId, activeWornItemIds)

    fun hasWornNoCopyDescendant(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): Boolean = firstWornNoCopyDescendantItem(folderId, activeWornItemIds) != null

    fun destinationValidationReason(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ): SessionNoticeReason? = destinationValidationReasonHelper(
        destinationFolderId = destinationFolderId,
        movingFolderId = movingFolderId,
        allowTrash = allowTrash,
    )

    fun destinationValidationError(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ): String? = destinationValidationErrorHelper(
        destinationFolderId = destinationFolderId,
        movingFolderId = movingFolderId,
        allowTrash = allowTrash,
    )

    fun isValidDestinationFolder(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ): Boolean = destinationValidationError(
        destinationFolderId = destinationFolderId,
        movingFolderId = movingFolderId,
        allowTrash = allowTrash,
    ) == null

    fun subtreeFolderIds(folderId: UUID): Set<UUID> = subtreeFolderIdsHelper(folderId)

    fun pruneSelectedDescendants(
        folderIds: Collection<UUID>,
        itemIds: Collection<UUID>,
    ): Pair<List<UUID>, List<UUID>> = pruneSelectedDescendantsHelper(folderIds, itemIds)

    fun folderBreadcrumbFolders(folderId: UUID): List<InventoryFolder> = folderBreadcrumbFoldersHelper(folderId)

    fun folderBreadcrumb(folderId: UUID): String = folderBreadcrumbHelper(folderId)

    fun navigationPathTo(folderId: UUID): List<UUID> = navigationPathToHelper(folderId)

    fun searchFolders(
        query: String,
        includeTrash: Boolean = false,
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): List<InventoryFolder> = searchFoldersHelper(query = query, includeTrash = includeTrash, scope = scope)

    fun searchLibraryFolders(
        query: String,
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): List<InventoryFolder> = searchLibraryFoldersHelper(query = query, scope = scope)

    /** Count of known folders in the skeleton whose contents have not yet been loaded. */
    val unloadedFolderCount: Int
        get() = folderIndex.unloadedPersonalCount

    fun filterAndSortItems(
        source: List<InventoryItem>,
        assetTypes: Set<Int> = emptySet(),
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    ): List<InventoryItem> = filterAndSortItemsHelper(source = source, assetTypes = assetTypes, sortOrder = sortOrder)

    fun matchesSearchQuery(
        item: InventoryItem,
        query: String,
        knownNames: Map<UUID, String> = emptyMap(),
        resolved: InventoryItem = resolveItem(item),
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): Boolean = matchesSearchQuery(item, PreparedInventoryQuery.from(query), knownNames, resolved, scope)

    fun matchesSearchQuery(
        item: InventoryItem,
        preparedQuery: PreparedInventoryQuery,
        knownNames: Map<UUID, String> = emptyMap(),
        resolved: InventoryItem = resolveItem(item),
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): Boolean = matchesSearchQueryHelper(
        item = item,
        preparedQuery = preparedQuery,
        knownNames = knownNames,
        resolved = resolved,
        scope = scope,
    )

    fun recentItems(
        minCreationDateSec: Int = 0,
        assetTypes: Set<Int> = emptySet(),
        query: String = "",
        sortOrder: InventorySortOrder = InventorySortOrder.NEWEST_FIRST,
        knownNames: Map<UUID, String> = emptyMap(),
        limit: Int = Int.MAX_VALUE,
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): List<InventoryItem> = recentItemsHelper(
        minCreationDateSec = minCreationDateSec,
        assetTypes = assetTypes,
        query = query,
        sortOrder = sortOrder,
        knownNames = knownNames,
        limit = limit,
        scope = scope,
    )

    fun searchItems(
        query: String,
        assetTypes: Set<Int>? = null,
        includeTrash: Boolean = false,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        knownNames: Map<UUID, String> = emptyMap(),
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): List<InventoryItem> = searchItems(
        preparedQuery = PreparedInventoryQuery.from(query),
        assetTypes = assetTypes,
        includeTrash = includeTrash,
        sortOrder = sortOrder,
        knownNames = knownNames,
        scope = scope,
    )

    fun searchItems(
        preparedQuery: PreparedInventoryQuery,
        assetTypes: Set<Int>? = null,
        includeTrash: Boolean = false,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        knownNames: Map<UUID, String> = emptyMap(),
        scope: InventorySearchScope = InventorySearchScope.ALL,
    ): List<InventoryItem> = searchItemsHelper(
        preparedQuery = preparedQuery,
        assetTypes = assetTypes,
        includeTrash = includeTrash,
        sortOrder = sortOrder,
        knownNames = knownNames,
        scope = scope,
    )

    fun eligibleMoveTargets(movingFolderId: UUID? = null): List<InventoryFolder> = eligibleMoveTargetsHelper(movingFolderId)

    companion object {
        /** True when [assetType] is an attachable object (`6`) or mesh (`49`). */
        fun isAttachableAssetType(assetType: Int): Boolean = assetType == 6 || assetType == 49

        /**
         * True when [assetType] is eligible for Favorite Wearables: clothing (`5`), body parts
         * (`13`), or any attachable asset type ([isAttachableAssetType]: object `6` or mesh `49`).
         */
        fun isFavoriteWearableAssetType(assetType: Int): Boolean = assetType == 5 || assetType == 13 || isAttachableAssetType(assetType)
    }
}

/** Target starter avatar gender for Second Life / Firestorm Character Test recovery. */
enum class CharacterTestGender {
    MALE,
    FEMALE,
}
