package app.linkpoint.core.model

import java.util.Locale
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

    private val trashFolderIdCached: UUID?
        get() = folderIndex.trashFolderId

    private val lostAndFoundFolderIdCached: UUID?
        get() = folderIndex.lostAndFoundFolderId

    private val favoritesFolderIdCached: UUID?
        get() = folderIndex.favoritesFolderId

    private val trashSubtreeIds: Set<UUID>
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

    /**
     * Locates the read-only `Library/Clothing/Initial Outfits` root folder (with fallback to a
     * direct `Library/Initial Outfits` child for grids with flatter Library trees).
     */
    fun resolveStarterOutfitsRootId(): UUID? {
        val libRoot = libraryRootId ?: return null
        val libChildren = children(libRoot)
        for (child in libChildren) {
            if (!isLibraryFolder(child.id)) continue
            if (child.name.trim().equals("Clothing", ignoreCase = true) || child.typeDefault == 5) {
                val initialOutfits = children(child.id).firstOrNull { sub ->
                    isLibraryFolder(sub.id) && sub.name.trim().equals("Initial Outfits", ignoreCase = true)
                }
                if (initialOutfits != null) return initialOutfits.id
            }
        }
        return libChildren.firstOrNull { child ->
            isLibraryFolder(child.id) && child.name.trim().equals("Initial Outfits", ignoreCase = true)
        }?.id
    }

    /**
     * Collects read-only starter avatar outfit folders under `Library/Clothing/Initial Outfits`,
     * deriving each entry's [StarterAvatarCategory] from nested Library category subfolders.
     */
    fun collectStarterOutfitEntries(): Pair<UUID?, List<StarterOutfitEntry>> {
        val starterRootId = resolveStarterOutfitsRootId() ?: return null to emptyList()
        if (!isLibraryFolder(starterRootId)) return null to emptyList()
        val entries = ArrayList<StarterOutfitEntry>()
        val visited = HashSet<UUID>()
        val _ = visited.add(starterRootId)

        fun walk(parentId: UUID, inheritedCategoryName: String?, depth: Int) {
            if (depth > 4) return
            for (child in children(parentId)) {
                if (!visited.add(child.id) || !isLibraryFolder(child.id)) continue
                val subFolders = children(child.id).filter { isLibraryFolder(it.id) }
                if (subFolders.isNotEmpty() && child.typeDefault != 47) {
                    val nextCategoryName = inheritedCategoryName ?: child.name.trim().takeIf { it.isNotEmpty() }
                    walk(child.id, nextCategoryName, depth + 1)
                } else {
                    val category = classifyStarterAvatarCategory(inheritedCategoryName, child.name)
                    val label = when (category) {
                        StarterAvatarCategory.MESH -> "Mesh"
                        StarterAvatarCategory.CLASSIC -> "Classic"
                        StarterAvatarCategory.FANTASY -> "Fantasy"
                        StarterAvatarCategory.OTHER -> inheritedCategoryName?.takeIf { it.isNotBlank() } ?: "Other"
                    }
                    val _ = entries.add(
                        StarterOutfitEntry(
                            folder = child,
                            category = category,
                            categoryLabel = label,
                        ),
                    )
                }
            }
        }

        walk(starterRootId, inheritedCategoryName = null, depth = 0)
        entries.sortBy { it.folder.name.lowercase(java.util.Locale.US) }
        return starterRootId to entries
    }

    /**
     * Returns unloaded Library folder IDs along the path to `Library/Clothing/Initial Outfits`
     * (and its direct starter category subfolders once `Initial Outfits` is loaded) so fresh
     * sessions can fetch starter folders on demand before resolving a Character Test avatar.
     */
    fun unloadedCharacterTestLibraryFolderIds(includeStarterChildren: Boolean = false): List<UUID> {
        val libRoot = libraryRootId ?: return emptyList()
        if (libRoot !in loaded) {
            return listOf(libRoot)
        }
        val starterRootId = resolveStarterOutfitsRootId()
        if (starterRootId == null) {
            val libChildren = children(libRoot).filter { isLibraryFolder(it.id) }
            val clothingCandidates = libChildren.filter { child ->
                (child.name.trim().equals("Clothing", ignoreCase = true) || child.typeDefault == 5) &&
                    child.id !in loaded
            }
            return clothingCandidates.map { it.id }
        }
        if (starterRootId !in loaded) {
            return listOf(starterRootId)
        }
        if (!includeStarterChildren) {
            return emptyList()
        }
        return children(starterRootId)
            .asSequence()
            .filter { child ->
                isLibraryFolder(child.id) && child.id !in loaded && child.typeDefault != 47
            }
            .map { it.id }
            .take(MAX_CHARACTER_TEST_CATEGORY_FETCH)
            .toList()
    }

    /**
     * Deterministically resolves the Library starter outfit folder for a Second Life / Firestorm
     * Character Test (`Test Male` or `Test Female`) under `Library/Clothing/Initial Outfits`:
     * 1. Exact canonical Second Life folder name (`"Male Shape & Outfit"` or `"Female Shape & Outfit"`).
     * 2. First alphabetically sorted `StarterAvatarCategory.CLASSIC` starter folder matching target
     *    gender word-boundary tokens without opposite-gender tokens (OpenSim compatibility).
     * 3. First alphabetically sorted starter folder under `Initial Outfits` matching target gender
     *    word-boundary tokens without opposite-gender tokens.
     *
     * Returns `null` when no matching starter folder exists.
     */
    fun resolveCharacterTestStarterFolder(gender: CharacterTestGender): InventoryFolder? {
        val (_, entries) = collectStarterOutfitEntries()
        if (entries.isEmpty()) return null

        val canonicalName = when (gender) {
            CharacterTestGender.MALE -> CANONICAL_TEST_MALE_OUTFIT
            CharacterTestGender.FEMALE -> CANONICAL_TEST_FEMALE_OUTFIT
        }
        entries.firstOrNull { it.folder.name.trim().equals(canonicalName, ignoreCase = true) }
            ?.let { return it.folder }

        fun matchesGender(name: String): Boolean {
            val normalized = name.trim().lowercase(Locale.US)
            if (normalized.isEmpty()) return false
            return when (gender) {
                CharacterTestGender.MALE ->
                    CHARACTER_TEST_MALE_TOKEN_REGEX.containsMatchIn(normalized) &&
                        !CHARACTER_TEST_FEMALE_TOKEN_REGEX.containsMatchIn(normalized)

                CharacterTestGender.FEMALE ->
                    CHARACTER_TEST_FEMALE_TOKEN_REGEX.containsMatchIn(normalized) &&
                        !CHARACTER_TEST_MALE_TOKEN_REGEX.containsMatchIn(normalized)
            }
        }

        entries.firstOrNull { it.category == StarterAvatarCategory.CLASSIC && matchesGender(it.folder.name) }
            ?.let { return it.folder }

        return entries.firstOrNull { matchesGender(it.folder.name) }?.folder
    }

    /**
     * Classifies whether a personal folder under `My Outfits` is a wearable outfit following
     * Firestorm `LLOutfitListBase::isOutfitFolder` rules:
     * - `FT_OUTFIT` (`typeDefault == 47`) is always a wearable outfit.
     * - Legacy `FT_NONE` (`typeDefault == -1`) folders with zero child folders and more than
     *   three direct items are also treated as wearable outfits.
     * - Other child folders are organizing category folders.
     */
    fun isWearableOutfitFolder(folder: InventoryFolder): Boolean {
        if (isLibraryFolder(folder.id)) return false
        if (folder.typeDefault == 47) return true
        if (folder.typeDefault == -1) {
            val hasPersonalSubfolders = children(folder.id).any { !isLibraryFolder(it.id) }
            if (hasPersonalSubfolders) return false
            val directItemCount = items[folder.id].orEmpty().size
            return directItemCount > 3
        }
        return false
    }

    /**
     * Recursively collects wearable personal outfits and organizing category subfolders under
     * `My Outfits` (`typeDefault == 48`), mirroring the depth cap (up to 4 subfolder levels) and
     * visited-UUID cycle guard from [collectStarterOutfitEntries].
     */
    fun collectPersonalOutfitsTree(
        myOutfitsId: UUID? = personalSystemFolderId(48),
    ): PersonalOutfitsTree {
        if (myOutfitsId == null || isLibraryFolder(myOutfitsId)) {
            return PersonalOutfitsTree(myOutfitsId = myOutfitsId)
        }
        val wearableOutfits = ArrayList<InventoryFolder>()
        val categoryNodes = ArrayList<OutfitCategoryFolderNode>()
        val relativePaths = LinkedHashMap<UUID, String>()
        val allDescendants = LinkedHashSet<UUID>()
        val visited = HashSet<UUID>()
        val _ = visited.add(myOutfitsId)

        fun walk(parentId: UUID, parentRelativePath: String, depth: Int): Int {
            if (depth > 4) return 0
            var subtreeWearableCount = 0
            for (child in children(parentId)) {
                if (!visited.add(child.id) || isLibraryFolder(child.id)) continue
                val _ = allDescendants.add(child.id)
                if (isWearableOutfitFolder(child)) {
                    val _ = wearableOutfits.add(child)
                    if (parentRelativePath.isNotEmpty()) {
                        val _ = relativePaths.put(child.id, parentRelativePath)
                    }
                    subtreeWearableCount++
                } else {
                    val childName = child.name.trim()
                    val childRelativePath = when {
                        parentRelativePath.isEmpty() -> childName
                        childName.isEmpty() -> parentRelativePath
                        else -> "$parentRelativePath / $childName"
                    }
                    if (childRelativePath.isNotEmpty()) {
                        val _ = relativePaths.put(child.id, childRelativePath)
                    }
                    val nodeIndex = categoryNodes.size
                    val _ = categoryNodes.add(
                        OutfitCategoryFolderNode(
                            folder = child,
                            parentId = parentId,
                            relativePath = childRelativePath,
                        ),
                    )
                    val nestedCount = walk(child.id, childRelativePath, depth + 1)
                    val directChildCategoryIds = ArrayList<UUID>()
                    val directOutfitIds = ArrayList<UUID>()
                    for (grandChild in children(child.id)) {
                        if (grandChild.id !in allDescendants) continue
                        if (isWearableOutfitFolder(grandChild)) {
                            val _ = directOutfitIds.add(grandChild.id)
                        } else {
                            val _ = directChildCategoryIds.add(grandChild.id)
                        }
                    }
                    categoryNodes[nodeIndex] = categoryNodes[nodeIndex].copy(
                        directChildCategoryIds = directChildCategoryIds,
                        directOutfitIds = directOutfitIds,
                        totalNestedOutfitCount = nestedCount,
                    )
                    subtreeWearableCount += nestedCount
                }
            }
            return subtreeWearableCount
        }

        val _ = walk(myOutfitsId, parentRelativePath = "", depth = 0)
        return PersonalOutfitsTree(
            myOutfitsId = myOutfitsId,
            wearableOutfitFolders = wearableOutfits,
            categoryFolders = categoryNodes,
            relativePathsByFolderId = relativePaths,
            allDescendantFolderIds = allDescendants,
        )
    }

    private fun classifyStarterAvatarCategory(
        categoryFolderName: String?,
        outfitName: String,
    ): StarterAvatarCategory {
        fun matchHint(raw: String): StarterAvatarCategory? {
            val lower = raw.trim().lowercase(java.util.Locale.US)
            if (lower.isEmpty()) return null
            return when {
                "mesh" in lower -> StarterAvatarCategory.MESH

                "classic" in lower -> StarterAvatarCategory.CLASSIC

                "fantasy" in lower ||
                    "vampire" in lower ||
                    "sci-fi" in lower ||
                    "scifi" in lower ||
                    "anime" in lower ||
                    "animal" in lower ||
                    "furry" in lower ||
                    "monster" in lower ||
                    "myth" in lower ||
                    "robot" in lower ||
                    "steampunk" in lower -> StarterAvatarCategory.FANTASY

                else -> null
            }
        }
        if (!categoryFolderName.isNullOrBlank()) {
            return matchHint(categoryFolderName) ?: StarterAvatarCategory.OTHER
        }
        return matchHint(outfitName) ?: StarterAvatarCategory.OTHER
    }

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

    /** Returns all personal (non-Library) system folders matching [typeDefault] in folder iteration order. */
    fun personalSystemFolders(typeDefault: Int): List<InventoryFolder> {
        if (typeDefault < 0) return emptyList()
        val ids = folderIndex.personalFolderIdsByTypeDefault[typeDefault] ?: return emptyList()
        if (ids.isEmpty()) return emptyList()
        val result = ArrayList<InventoryFolder>(ids.size)
        for (id in ids) {
            folders[id]?.let { result.add(it) }
        }
        return result
    }

    /** Returns the Trash system folder (`FT_TRASH = 14`), if present in the folder skeleton. */
    fun trashFolderId(): UUID? = trashFolderIdCached

    /**
     * Total number of non-system subfolders and loaded items residing inside Trash
     * (directly in Trash or inside any subfolder under Trash), excluding the Trash root itself.
     */
    fun trashDescendantCount(): Int = trashDescendantCountCached

    /** Returns the Lost And Found system folder (`FT_LOST_AND_FOUND = 16`), if present in the folder skeleton. */
    fun lostAndFoundFolderId(): UUID? = lostAndFoundFolderIdCached

    /** Returns the Favorites system folder (`FT_FAVORITES = 23`), if present in the folder skeleton. */
    fun favoritesFolderId(): UUID? = favoritesFolderIdCached

    /** Returns the Landmarks system folder (`FT_LANDMARK = 3`), if present in the folder skeleton. */
    fun landmarksFolderId(): UUID? = personalSystemFolderId(3)

    /**
     * Extract landmark items from the `Favorites` system folder (`typeDefault == 23`),
     * resolving `AT_LINK` items through [landmarkIndex] without building [itemById].
     *
     * When [customOrder] is non-empty, items whose UUID appears in [customOrder] are placed first
     * in that exact sequence, and any newly added or unlisted Favorites are appended in
     * alphabetical order by lowercase name.
     */
    fun extractFavoriteLandmarks(customOrder: List<UUID> = emptyList()): List<InventoryItem> {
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
            if (customOrder.isEmpty()) {
                result.sortBy { it.name.lowercase() }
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
                        else -> a.name.lowercase().compareTo(b.name.lowercase())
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
    fun extractLandmarkFolderTree(): LandmarkFolderTree {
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
                list.sortBy { it.name.lowercase() }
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
                .sortedBy { it.name.lowercase() }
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
                .sortedBy { it.name.lowercase() }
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
            otherLandmarks.sortBy { it.name.lowercase() }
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
    fun extractAllLandmarks(): List<InventoryItem> {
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
            primary.sortBy { it.name.lowercase() }
        }
        return primary
    }

    /** Returns the Received Items / Marketplace inbox folder (`FT_INBOX = 50`), if present. */
    fun receivedItemsFolderId(): UUID? = personalSystemFolderId(50)

    /** Returns the Marketplace Listings merchant root folder (`FT_MARKETPLACE_LISTINGS = 53`), if present. */
    fun marketplaceListingsFolderId(): UUID? = personalSystemFolderId(53)

    /** Returns the Current Outfit folder (`FT_CURRENT_OUTFIT = 46`), if present. */
    fun currentOutfitFolderId(): UUID? = personalSystemFolderId(46)

    /** Returns OpenSim's Hypergrid `My Suitcase` folder (`FT_SUITCASE = 100`), if present. */
    fun suitcaseFolderId(): UUID? = personalSystemFolderId(100)

    /** Deduplicated list of all currently loaded items across loaded folders. Excludes Library items by default. */
    fun allLoadedItems(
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
    fun allLoadedLibraryItems(): List<InventoryItem> {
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

    /** Total number of distinct loaded personal items across loaded non-Library folders. */
    fun totalLoadedItemCount(): Int = loadedItemCount

    /** True when [folderId] is the root folder, a Library folder, or carries a protected system `typeDefault != -1` (excluding `FT_OUTFIT = 47`). */
    fun isSystemProtectedFolder(folderId: UUID): Boolean {
        if (folderId == rootId || isLibraryFolder(folderId)) return true
        val folder = folders[folderId] ?: return false
        return folder.isProtectedDefault
    }

    /** True when [folderId] is a personal custom folder explicitly protected by the resident. */
    fun isUserProtectedFolder(folderId: UUID): Boolean = folderId in userProtectedFolderIds && !isSystemProtectedFolder(folderId)

    /** True when [folderId] is protected either by system rules or by the resident's protected folders list. */
    fun isProtectedFolder(folderId: UUID): Boolean = isSystemProtectedFolder(folderId) || isUserProtectedFolder(folderId)

    /**
     * Returns the first user-protected descendant folder strictly inside [folderId]'s subtree,
     * or `null` when no descendant is user-protected.
     */
    fun firstProtectedDescendant(folderId: UUID): InventoryFolder? {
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

    /** True when any subfolder strictly inside [folderId]'s subtree is user-protected. */
    fun hasProtectedDescendant(folderId: UUID): Boolean = firstProtectedDescendant(folderId) != null

    /**
     * Returns the nearest user-protected ancestor folder strictly above [folderId],
     * or `null` when no ancestor is user-protected.
     */
    fun firstProtectedAncestor(folderId: UUID): InventoryFolder? {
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
    fun protectingUserFolder(folderId: UUID): InventoryFolder? {
        if (userProtectedFolderIds.isEmpty()) return null
        if (isUserProtectedFolder(folderId)) {
            folders[folderId]?.let { return it }
        }
        return firstProtectedAncestor(folderId)
    }

    /** True when [folderId] is user-protected or resides inside a user-protected ancestor folder. */
    fun isInUserProtectedSubtree(folderId: UUID): Boolean {
        if (userProtectedFolderIds.isEmpty()) return false
        return isUserProtectedFolder(folderId) || firstProtectedAncestor(folderId) != null
    }

    /** True when [item] resides directly in or inside a subfolder of a user-protected folder. */
    fun isItemInUserProtectedSubtree(item: InventoryItem): Boolean = isInUserProtectedSubtree(item.parentId)

    /**
     * True when [folderId] is an eligible personal custom folder that can be protected by the resident.
     * System folders, Library folders, Trash, Lost and Found, folders in Trash, and Current Outfit are excluded.
     */
    fun canToggleUserProtection(folderId: UUID): Boolean {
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
    fun isInSubtree(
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
    fun isItemInTrash(item: InventoryItem): Boolean {
        if (trashFolderIdCached == null) return false
        return item.parentId in trashSubtreeIds
    }

    /**
     * True when [item] or its resolved `AT_LINK` target resides in Trash or inside a subfolder
     * under Trash. Callers that have already resolved [item] may pass [resolved] to avoid a
     * duplicate link lookup.
     */
    fun isItemOrTargetInTrash(
        item: InventoryItem,
        resolved: InventoryItem? = null,
    ): Boolean {
        if (trashFolderIdCached == null) return false
        if (isItemInTrash(item)) return true
        val target = resolved ?: resolveItem(item)
        return target !== item && isItemInTrash(target)
    }

    /** True when [folderId] is inside Trash (strictly below the Trash root itself). */
    fun isFolderInTrash(folderId: UUID): Boolean {
        val trash = trashFolderIdCached ?: return false
        return folderId != trash && folderId in trashSubtreeIds
    }

    /** True when [folderId] is the Current Outfit folder (`typeDefault == 46`) or lies inside its subtree. */
    fun isInCurrentOutfit(folderId: UUID): Boolean = folderId in currentOutfitSubtreeIds

    /** True when [folderId] is the Current Outfit folder (`FT_CURRENT_OUTFIT = 46`) or lies inside its subtree. */
    fun isCurrentOutfitFolder(folderId: UUID): Boolean = folderId in currentOutfitSubtreeIds

    /** True when [item] resides directly in Current Outfit or inside a subfolder under Current Outfit. */
    fun isItemInCurrentOutfit(item: InventoryItem): Boolean = isCurrentOutfitFolder(item.parentId)

    /** True when [folderId] is OpenSim's `My Suitcase` folder (`FT_SUITCASE = 100`) or lies inside its subtree. */
    fun isInSuitcase(folderId: UUID): Boolean {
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
    fun isItemInSuitcase(item: InventoryItem): Boolean {
        if (isInSuitcase(item.parentId)) return true
        val resolved = resolveItem(item)
        return resolved !== item && isInSuitcase(resolved.parentId)
    }

    /**
     * Returns the set of actively worn inventory item IDs by unioning:
     * 1. [wornWearables] entry item IDs and their resolved `AT_LINK` targets when loaded,
     * 2. [wornAttachmentIds] and their resolved `AT_LINK` targets when loaded, and
     * 3. items and resolved `AT_LINK` targets inside the Current Outfit folder (`FT_CURRENT_OUTFIT = 46`),
     *    skipping folder links (`AT_LINK_FOLDER = 25`).
     */
    fun activeWornItemIds(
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
    fun firstWornDescendantItem(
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
     * True when any loaded item inside [folderId]'s subtree is in [activeWornItemIds].
     *
     * Unloaded subfolders cannot be inspected for worn descendants until synced; this check
     * evaluates loaded subtree state only.
     */
    fun hasWornDescendant(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): Boolean = firstWornDescendantItem(folderId, activeWornItemIds) != null

    /**
     * Returns the first loaded no-copy item (`!canOwnerCopy`) inside [folderId]'s subtree whose
     * ID is in [activeWornItemIds], or `null` when no loaded descendant is an actively worn
     * no-copy item.
     *
     * Unloaded subfolders cannot be inspected until synced; this check evaluates loaded subtree
     * state only.
     */
    fun firstWornNoCopyDescendantItem(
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
     * True when any loaded no-copy item (`!canOwnerCopy`) inside [folderId]'s subtree is in
     * [activeWornItemIds].
     *
     * Unloaded subfolders cannot be inspected until synced; this check evaluates loaded subtree
     * state only.
     */
    fun hasWornNoCopyDescendant(
        folderId: UUID,
        activeWornItemIds: Set<UUID>,
    ): Boolean = firstWornNoCopyDescendantItem(folderId, activeWornItemIds) != null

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
    fun destinationValidationReason(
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

    fun destinationValidationError(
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

    /** True when [destinationFolderId] satisfies [destinationValidationError]. */
    fun isValidDestinationFolder(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ): Boolean = destinationValidationError(
        destinationFolderId = destinationFolderId,
        movingFolderId = movingFolderId,
        allowTrash = allowTrash,
    ) == null

    /** Collects [folderId] and all loaded/known descendant folder UUIDs recursively. */
    fun subtreeFolderIds(folderId: UUID): Set<UUID> {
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
    fun pruneSelectedDescendants(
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

    /** Ordered ancestor folders from [rootId] (or [libraryRootId]) down to [folderId] for clickable breadcrumb navigation. */
    fun folderBreadcrumbFolders(folderId: UUID): List<InventoryFolder> {
        val chain = ArrayList<InventoryFolder>()
        var cur: UUID? = folderId
        val visited = HashSet<UUID>()
        while (cur != null && visited.add(cur)) {
            val f = folders[cur] ?: break
            chain.add(f)
            if (cur == rootId || cur == libraryRootId) break
            cur = f.parentId
        }
        return chain.asReversed()
    }

    /** Human-readable `/` path for [folderId] (e.g. `My Inventory / Notecards`). */
    fun folderBreadcrumb(folderId: UUID): String {
        val segments = folderBreadcrumbFolders(folderId)
        if (segments.isEmpty()) return "—"
        return segments.joinToString(" / ") { it.name.ifBlank { "Folder" } }
    }

    /** Navigation path from immediately below [rootId] (or [libraryRootId]) down to [folderId], suitable for UI `path` state. */
    fun navigationPathTo(folderId: UUID): List<UUID> {
        if (folderId == rootId || folderId == libraryRootId) return emptyList()
        val chain = ArrayList<UUID>()
        var cur: UUID? = folderId
        val visited = HashSet<UUID>()
        while (cur != null && cur != rootId && cur != libraryRootId && visited.add(cur)) {
            val f = folders[cur] ?: break
            chain.add(f.id)
            cur = f.parentId
        }
        return chain.asReversed()
    }

    /**
     * Searches across all known personal folders (excluding [rootId] and Library folders) matching
     * [query] case-insensitively. Excludes Trash and its descendants unless [includeTrash] is true.
     */
    fun searchFolders(
        query: String,
        includeTrash: Boolean = false,
    ): List<InventoryFolder> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val excludedTrash = if (includeTrash || trashFolderIdCached == null) emptySet() else trashSubtreeIds
        return folders.values
            .filter { folder ->
                folder.id != rootId &&
                    !isLibraryFolder(folder.id) &&
                    folder.id !in excludedTrash &&
                    folder.name.contains(q, ignoreCase = true)
            }.sortedWith(CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR)
    }

    /** Searches across known Library folders (excluding [libraryRootId] itself) matching [query] case-insensitively. */
    fun searchLibraryFolders(query: String): List<InventoryFolder> {
        val q = query.trim()
        val libRoot = libraryRootId ?: return emptyList()
        if (q.isEmpty()) return emptyList()
        return folders.values
            .filter { folder ->
                folder.id != libRoot &&
                    isLibraryFolder(folder.id) &&
                    folder.name.contains(q, ignoreCase = true)
            }.sortedWith(CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR)
    }

    /** Count of known folders in the skeleton whose contents have not yet been loaded. */
    val unloadedFolderCount: Int
        get() = folderIndex.unloadedPersonalCount

    /** Filters [source] by [assetTypes] (using effective asset types for links) and sorts by [sortOrder]. */
    fun filterAndSortItems(
        source: List<InventoryItem>,
        assetTypes: Set<Int> = emptySet(),
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    ): List<InventoryItem> {
        val filtered =
            if (assetTypes.isEmpty()) {
                source
            } else {
                source.filter { effectiveAssetType(it) in assetTypes }
            }
        return sortItems(filtered, sortOrder)
    }

    /**
     * Returns true when [item] (or its resolved `AT_LINK` target [resolved]) matches [query]
     * against item name, description, item UUID, non-zero asset UUID, non-zero creator UUID, or
     * cached creator name in [knownNames].
     */
    fun matchesSearchQuery(
        item: InventoryItem,
        query: String,
        knownNames: Map<UUID, String> = emptyMap(),
        resolved: InventoryItem = resolveItem(item),
    ): Boolean = matchesSearchQuery(item, PreparedInventoryQuery.from(query), knownNames, resolved)

    /**
     * Returns true when [item] (or its resolved `AT_LINK` target [resolved]) matches
     * [preparedQuery] against item name, description, item UUID, non-zero asset UUID, non-zero
     * creator UUID, or cached creator name in [knownNames].
     */
    fun matchesSearchQuery(
        item: InventoryItem,
        preparedQuery: PreparedInventoryQuery,
        knownNames: Map<UUID, String> = emptyMap(),
        resolved: InventoryItem = resolveItem(item),
    ): Boolean {
        if (preparedQuery.isEmpty) return true
        if (matchesSingleItemQuery(item, preparedQuery, knownNames)) return true
        return resolved !== item && matchesSingleItemQuery(resolved, preparedQuery, knownNames)
    }

    private fun matchesSingleItemQuery(
        candidate: InventoryItem,
        preparedQuery: PreparedInventoryQuery,
        knownNames: Map<UUID, String>,
    ): Boolean {
        val trimmedQuery = preparedQuery.trimmed
        if (candidate.name.contains(trimmedQuery, ignoreCase = true)) return true
        if (candidate.description.contains(trimmedQuery, ignoreCase = true)) return true
        if (preparedQuery.canMatchUuid) {
            if (candidate.id != ZERO_UUID && preparedQuery.matchesUuid(candidate.id)) return true
            val assetId = candidate.assetId
            if (assetId != null && assetId != ZERO_UUID && preparedQuery.matchesUuid(assetId)) return true
            if (candidate.creatorId != ZERO_UUID && preparedQuery.matchesUuid(candidate.creatorId)) return true
        }
        if (knownNames.isNotEmpty() && candidate.creatorId != ZERO_UUID) {
            if (knownNames[candidate.creatorId]?.contains(trimmedQuery, ignoreCase = true) == true) return true
        }
        return false
    }

    /**
     * Returns loaded non-trashed items created at or after [minCreationDateSec] (Unix epoch seconds),
     * optionally filtered by [assetTypes] and [query], and ordered by [sortOrder].
     * When [limit] is smaller than [Int.MAX_VALUE], uses bounded top-K selection to avoid sorting
     * all matching items and keeps memory bounded to `O(limit)`.
     */
    fun recentItems(
        minCreationDateSec: Int = 0,
        assetTypes: Set<Int> = emptySet(),
        query: String = "",
        sortOrder: InventorySortOrder = InventorySortOrder.NEWEST_FIRST,
        knownNames: Map<UUID, String> = emptyMap(),
        limit: Int = Int.MAX_VALUE,
    ): List<InventoryItem> {
        if (limit <= 0) return emptyList()
        val preparedQuery = PreparedInventoryQuery.from(query)
        val hasAssetTypes = assetTypes.isNotEmpty()
        val hasQuery = preparedQuery.isNotEmpty
        val needsResolve = hasAssetTypes || hasQuery
        if (limit < Int.MAX_VALUE) {
            val collector = BoundedTopKInventoryCollector(
                limit = limit,
                comparator = comparatorForSortOrder(sortOrder),
            )
            for ((folderId, folderItems) in items) {
                if (isLibraryFolder(folderId)) continue
                for (item in folderItems) {
                    if (isLibraryItem(item)) continue
                    if (isItemInTrash(item)) continue
                    if (minCreationDateSec > 0 && item.creationDate < minCreationDateSec) continue
                    val resolved = if (needsResolve) resolveItem(item) else item
                    if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
                    if (hasQuery && !matchesSearchQuery(item, preparedQuery, knownNames, resolved)) {
                        continue
                    }
                    collector.offer(item)
                }
            }
            return collector.toSortedList()
        }
        val seen = HashSet<UUID>()
        val matches = ArrayList<InventoryItem>()
        for ((folderId, folderItems) in items) {
            if (isLibraryFolder(folderId)) continue
            for (item in folderItems) {
                if (isLibraryItem(item)) continue
                if (isItemInTrash(item)) continue
                if (minCreationDateSec > 0 && item.creationDate < minCreationDateSec) continue
                val resolved = if (needsResolve) resolveItem(item) else item
                if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
                if (hasQuery && !matchesSearchQuery(item, preparedQuery, knownNames, resolved)) {
                    continue
                }
                if (!seen.add(item.id)) continue
                val _ = matches.add(item)
            }
        }
        return sortItems(matches, sortOrder)
    }

    /**
     * Searches across all loaded items in all loaded folders matching [query] by raw or resolved
     * `AT_LINK` target name, description, UUID fields, or cached creator name in [knownNames].
     * Excludes items inside Trash unless [includeTrash] is true, and optionally filters by
     * [assetTypes] using [effectiveAssetType] so `AT_LINK` items match their target type.
     */
    fun searchItems(
        query: String,
        assetTypes: Set<Int>? = null,
        includeTrash: Boolean = false,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        knownNames: Map<UUID, String> = emptyMap(),
    ): List<InventoryItem> = searchItems(
        preparedQuery = PreparedInventoryQuery.from(query),
        assetTypes = assetTypes,
        includeTrash = includeTrash,
        sortOrder = sortOrder,
        knownNames = knownNames,
    )

    /**
     * Searches across all loaded items using a pre-parsed [preparedQuery], resolving `AT_LINK`
     * chains at most once per candidate item.
     */
    fun searchItems(
        preparedQuery: PreparedInventoryQuery,
        assetTypes: Set<Int>? = null,
        includeTrash: Boolean = false,
        sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
        knownNames: Map<UUID, String> = emptyMap(),
    ): List<InventoryItem> {
        if (preparedQuery.isEmpty) return emptyList()
        val excludedTrash = if (includeTrash || trashFolderIdCached == null) emptySet() else trashSubtreeIds
        val hasAssetTypes = !assetTypes.isNullOrEmpty()
        val seen = HashSet<UUID>()
        val matches = ArrayList<InventoryItem>()
        for ((folderId, folderItems) in items) {
            if (isLibraryFolder(folderId)) continue
            for (item in folderItems) {
                if (isLibraryItem(item)) continue
                if (item.parentId in excludedTrash) continue
                val resolved = resolveItem(item)
                if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
                if (matchesSearchQuery(item, preparedQuery, knownNames, resolved) && seen.add(item.id)) {
                    matches.add(item)
                }
            }
        }
        return sortItems(matches, sortOrder)
    }

    private fun comparatorForSortOrder(sortOrder: InventorySortOrder): Comparator<InventoryItem> = when (sortOrder) {
        InventorySortOrder.NAME_ASC -> CASE_INSENSITIVE_ITEM_NAME_COMPARATOR
        InventorySortOrder.NEWEST_FIRST -> NEWEST_FIRST_ITEM_COMPARATOR
    }

    private fun sortItems(
        source: List<InventoryItem>,
        sortOrder: InventorySortOrder,
    ): List<InventoryItem> = source.sortedWith(comparatorForSortOrder(sortOrder))

    /**
     * Eligible destination folders when moving, copying, or linking an item or folder:
     * enforces [isValidDestinationFolder] so Trash, Current Outfit (`typeDefault == 46`), and
     * their descendants are excluded, and when moving [movingFolderId], excludes that folder and
     * its descendants to prevent cycles.
     */
    fun eligibleMoveTargets(movingFolderId: UUID? = null): List<InventoryFolder> = folders.values
        .filter { candidate ->
            isValidDestinationFolder(
                destinationFolderId = candidate.id,
                movingFolderId = movingFolderId,
                allowTrash = false,
            )
        }.sortedWith(
            compareBy<InventoryFolder> { if (it.id == rootId) 0 else 1 }
                .thenBy { folderBreadcrumb(it.id).lowercase() },
        )

    companion object {
        private val ZERO_UUID = UUID(0L, 0L)

        /** True when [assetType] is an attachable object (`6`) or mesh (`49`). */
        fun isAttachableAssetType(assetType: Int): Boolean = assetType == 6 || assetType == 49

        /**
         * True when [assetType] is eligible for Favorite Wearables: clothing (`5`), body parts
         * (`13`), or any attachable asset type ([isAttachableAssetType]: object `6` or mesh `49`).
         */
        fun isFavoriteWearableAssetType(assetType: Int): Boolean = assetType == 5 || assetType == 13 || isAttachableAssetType(assetType)

        private val CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR: Comparator<InventoryFolder> =
            Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }

        private val CASE_INSENSITIVE_ITEM_NAME_COMPARATOR: Comparator<InventoryItem> =
            Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }

        private val NEWEST_FIRST_ITEM_COMPARATOR: Comparator<InventoryItem> =
            Comparator { a, b ->
                val byDate = b.creationDate.compareTo(a.creationDate)
                if (byDate != 0) byDate else String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name)
            }

        private const val CANONICAL_TEST_MALE_OUTFIT = "Male Shape & Outfit"
        private const val CANONICAL_TEST_FEMALE_OUTFIT = "Female Shape & Outfit"
        private const val MAX_CHARACTER_TEST_CATEGORY_FETCH = 24
        private val CHARACTER_TEST_MALE_TOKEN_REGEX = Regex("""\b(male|man|boy|guy)\b""")
        private val CHARACTER_TEST_FEMALE_TOKEN_REGEX = Regex("""\b(female|woman|girl|lady|ruth)\b""")
    }
}
