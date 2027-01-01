package app.linkpoint.core.model

import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

/**
 * Immutable folder-tree index carried across [InventoryState] snapshots and updated incrementally
 * on crawl wave commits so UI folder projections, Library/Trash classification, system folder
 * lookups, and unloaded folder metadata avoid O(F) rescans.
 */
internal class InventoryFolderIndex private constructor(
    val childIdsByParent: Map<UUID, List<UUID>>,
    val librarySubtreeIds: Set<UUID>,
    val personalFolderIdsByTypeDefault: Map<Int, List<UUID>>,
    val trashFolderId: UUID?,
    val lostAndFoundFolderId: UUID?,
    val favoritesFolderId: UUID?,
    val trashSubtreeIds: Set<UUID>,
    val personalFolderCount: Int,
    val unloadedPersonalCount: Int,
    val unloadedLibraryCount: Int,
    val firstUnloadedPersonalFolderId: UUID?,
    val firstUnloadedLibraryFolderId: UUID?,
) {
    fun applyLoadedDelta(
        folders: Map<UUID, InventoryFolder>,
        prevLoaded: Set<UUID>,
        nextLoaded: Set<UUID>,
        addedLoadedIds: Collection<UUID>? = null,
        removedLoadedIds: Collection<UUID>? = null,
    ): InventoryFolderIndex {
        if (prevLoaded === nextLoaded) return this
        val added: Collection<UUID>
        val removed: Collection<UUID>
        if (addedLoadedIds != null && removedLoadedIds != null) {
            added = addedLoadedIds
            removed = removedLoadedIds
        } else {
            val computedAdded = ArrayList<UUID>()
            for (fid in nextLoaded) {
                if (fid !in prevLoaded) {
                    val _ = computedAdded.add(fid)
                }
            }
            val computedRemoved = ArrayList<UUID>()
            for (fid in prevLoaded) {
                if (fid !in nextLoaded) {
                    val _ = computedRemoved.add(fid)
                }
            }
            added = computedAdded
            removed = computedRemoved
        }
        if (added.isEmpty() && removed.isEmpty()) return this

        var nextUnloadedPersonal = unloadedPersonalCount
        var nextUnloadedLibrary = unloadedLibraryCount
        for (fid in added) {
            if (fid in folders && fid !in prevLoaded && fid in nextLoaded) {
                if (fid in librarySubtreeIds) {
                    nextUnloadedLibrary--
                } else {
                    nextUnloadedPersonal--
                }
            }
        }
        var anyPersonalUnloaded = false
        var anyLibraryUnloaded = false
        for (fid in removed) {
            if (fid in folders && fid in prevLoaded && fid !in nextLoaded) {
                if (fid in librarySubtreeIds) {
                    nextUnloadedLibrary++
                    anyLibraryUnloaded = true
                } else {
                    nextUnloadedPersonal++
                    anyPersonalUnloaded = true
                }
            }
        }
        if (nextUnloadedPersonal < 0) nextUnloadedPersonal = 0
        if (nextUnloadedLibrary < 0) nextUnloadedLibrary = 0

        val nextFirstPersonal = resolveFirstUnloadedPersonal(
            folders = folders,
            nextLoaded = nextLoaded,
            nextLibrarySubtreeIds = librarySubtreeIds,
            nextUnloadedPersonalCount = nextUnloadedPersonal,
            prevFirst = firstUnloadedPersonalFolderId,
            mayHaveEarlierUnloaded = anyPersonalUnloaded,
        )
        val nextFirstLibrary = resolveFirstUnloadedLibrary(
            folders = folders,
            nextLoaded = nextLoaded,
            nextLibrarySubtreeIds = librarySubtreeIds,
            nextUnloadedLibraryCount = nextUnloadedLibrary,
            prevFirst = firstUnloadedLibraryFolderId,
            mayHaveEarlierUnloaded = anyLibraryUnloaded,
        )

        if (
            nextUnloadedPersonal == unloadedPersonalCount &&
            nextUnloadedLibrary == unloadedLibraryCount &&
            nextFirstPersonal == firstUnloadedPersonalFolderId &&
            nextFirstLibrary == firstUnloadedLibraryFolderId
        ) {
            return this
        }

        return InventoryFolderIndex(
            childIdsByParent = childIdsByParent,
            librarySubtreeIds = librarySubtreeIds,
            personalFolderIdsByTypeDefault = personalFolderIdsByTypeDefault,
            trashFolderId = trashFolderId,
            lostAndFoundFolderId = lostAndFoundFolderId,
            favoritesFolderId = favoritesFolderId,
            trashSubtreeIds = trashSubtreeIds,
            personalFolderCount = personalFolderCount,
            unloadedPersonalCount = nextUnloadedPersonal,
            unloadedLibraryCount = nextUnloadedLibrary,
            firstUnloadedPersonalFolderId = nextFirstPersonal,
            firstUnloadedLibraryFolderId = nextFirstLibrary,
        )
    }

    fun applyFolderDelta(
        prevFolders: Map<UUID, InventoryFolder>,
        nextFolders: Map<UUID, InventoryFolder>,
        prevLoaded: Set<UUID>,
        nextLoaded: Set<UUID>,
        libraryRootId: UUID?,
        removedFolderIds: Set<UUID> = emptySet(),
        updatedFolderIds: Collection<UUID> = emptyList(),
        addedLoadedIds: Collection<UUID> = emptyList(),
    ): InventoryFolderIndex {
        if (nextFolders.isEmpty() && libraryRootId == null) return EMPTY

        // Fast path: folder map reference unchanged -> only loaded delta may apply.
        if (prevFolders === nextFolders) {
            return applyLoadedDelta(
                folders = nextFolders,
                prevLoaded = prevLoaded,
                nextLoaded = nextLoaded,
                addedLoadedIds = addedLoadedIds,
                removedLoadedIds = emptyList(),
            )
        }

        // Classify structural changes among removedFolderIds and updatedFolderIds.
        var affectedParents: HashSet<UUID>? = null
        var anyAdded = false
        var anyRemoved = false
        var anyReparented = false
        var anySystemAffected = false
        val addedFolders = ArrayList<InventoryFolder>()
        val actualRemoved = ArrayList<InventoryFolder>()

        for (fid in removedFolderIds) {
            val old = prevFolders[fid] ?: continue
            if (fid in nextFolders) continue
            anyRemoved = true
            val _ = actualRemoved.add(old)
            old.parentId?.let { parentId ->
                val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                val _ = parents.add(parentId)
            }
            if (old.typeDefault >= 0) anySystemAffected = true
        }

        for (fid in updatedFolderIds) {
            val old = prevFolders[fid]
            val new = nextFolders[fid] ?: continue
            if (old == null) {
                anyAdded = true
                val _ = addedFolders.add(new)
                new.parentId?.let { parentId ->
                    val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                    val _ = parents.add(parentId)
                }
                if (new.typeDefault >= 0) anySystemAffected = true
            } else {
                val parentChanged = old.parentId != new.parentId
                val nameChanged = old.name != new.name
                val typeChanged = old.typeDefault != new.typeDefault
                if (parentChanged) {
                    anyReparented = true
                    old.parentId?.let { oldParent ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(oldParent)
                    }
                    new.parentId?.let { newParent ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(newParent)
                    }
                } else if (nameChanged) {
                    new.parentId?.let { parentId ->
                        val parents = affectedParents ?: HashSet<UUID>().also { affectedParents = it }
                        val _ = parents.add(parentId)
                    }
                }
                if (typeChanged) {
                    anySystemAffected = true
                }
            }
        }

        // Pure metadata update (only version/descendents/thumbnailId changed): all structural
        // sub-indexes remain identical by reference; only loaded delta applies.
        val parentsToUpdate = affectedParents
        if (!anyAdded && !anyRemoved && !anyReparented && parentsToUpdate == null && !anySystemAffected) {
            return applyLoadedDelta(
                folders = nextFolders,
                prevLoaded = prevLoaded,
                nextLoaded = nextLoaded,
                addedLoadedIds = addedLoadedIds,
                removedLoadedIds = emptyList(),
            )
        }

        // 1. Update childIdsByParent only for affected parents (plus prune removed parent keys).
        val nextChildIdsByParent: Map<UUID, List<UUID>> = if (parentsToUpdate == null && actualRemoved.isEmpty()) {
            childIdsByParent
        } else {
            val nextMap = HashMap<UUID, List<UUID>>(childIdsByParent.size + (parentsToUpdate?.size ?: 0))
            nextMap.putAll(childIdsByParent)
            val removedSet = if (actualRemoved.isEmpty()) emptySet() else actualRemoved.mapTo(HashSet(actualRemoved.size)) { it.id }
            for (removedId in removedSet) {
                val _ = nextMap.remove(removedId)
            }
            if (parentsToUpdate != null) {
                val addedOrMovedByParent = HashMap<UUID, ArrayList<UUID>>()
                for (added in addedFolders) {
                    val p = added.parentId ?: continue
                    val _ = addedOrMovedByParent.getOrPut(p) { ArrayList() }.add(added.id)
                }
                for (fid in updatedFolderIds) {
                    val old = prevFolders[fid] ?: continue
                    val new = nextFolders[fid] ?: continue
                    if (old.parentId != new.parentId) {
                        new.parentId?.let { newP ->
                            val _ = addedOrMovedByParent.getOrPut(newP) { ArrayList() }.add(fid)
                        }
                    }
                }
                for (parentId in parentsToUpdate) {
                    if (parentId in removedSet) continue
                    val existing = childIdsByParent[parentId]
                    val rebuilt = ArrayList<UUID>((existing?.size ?: 0) + (addedOrMovedByParent[parentId]?.size ?: 0))
                    val seen = HashSet<UUID>()
                    if (existing != null) {
                        for (childId in existing) {
                            val child = nextFolders[childId]
                            if (child != null && child.parentId == parentId && seen.add(childId)) {
                                val _ = rebuilt.add(childId)
                            }
                        }
                    }
                    addedOrMovedByParent[parentId]?.forEach { childId ->
                        val child = nextFolders[childId]
                        if (child != null && child.parentId == parentId && seen.add(childId)) {
                            val _ = rebuilt.add(childId)
                        }
                    }
                    if (rebuilt.isEmpty()) {
                        val _ = nextMap.remove(parentId)
                    } else {
                        if (rebuilt.size > 1) {
                            val nameComparator = LocaleCollation.stringComparator()
                            rebuilt.sortWith { a, b ->
                                val fa = nextFolders[a]
                                val fb = nextFolders[b]
                                when {
                                    fa == null && fb == null -> a.compareTo(b)
                                    fa == null -> 1
                                    fb == null -> -1
                                    else -> nameComparator.compare(fa.name, fb.name)
                                }
                            }
                        }
                        nextMap[parentId] = rebuilt
                    }
                }
            }
            nextMap
        }

        // 2. Update librarySubtreeIds incrementally when possible; otherwise BFS from libraryRootId.
        var librarySubtreeChanged = false
        val nextLibrarySubtreeIds: Set<UUID> = if (libraryRootId == null) {
            if (librarySubtreeIds.isNotEmpty()) {
                librarySubtreeChanged = true
            }
            emptySet()
        } else {
            val anyRemovedInLibrary = actualRemoved.any { it.id in librarySubtreeIds }
            val anyAddedUnderLibrary = addedFolders.any { it.parentId in librarySubtreeIds || it.id == libraryRootId }
            if (!anyReparented && !anyRemovedInLibrary && !anyAddedUnderLibrary) {
                librarySubtreeIds
            } else if (!anyReparented && !anyRemovedInLibrary && addedFolders.all { it.id !in nextChildIdsByParent }) {
                val updatedLib = HashSet<UUID>(librarySubtreeIds.size + addedFolders.size)
                updatedLib.addAll(librarySubtreeIds)
                var addedAny = false
                for (added in addedFolders) {
                    if (added.parentId in updatedLib || added.id == libraryRootId) {
                        if (updatedLib.add(added.id)) addedAny = true
                    }
                }
                if (addedAny) {
                    librarySubtreeChanged = true
                    updatedLib
                } else {
                    librarySubtreeIds
                }
            } else {
                val recomputed = collectSubtreeIdsBfs(libraryRootId, nextChildIdsByParent)
                librarySubtreeChanged = recomputed != librarySubtreeIds
                if (librarySubtreeChanged) recomputed else librarySubtreeIds
            }
        }

        // 3. Update personalFolderIdsByTypeDefault and system folder IDs.
        val nextPersonalByType: Map<Int, List<UUID>> = if (!anySystemAffected && !librarySubtreeChanged) {
            personalFolderIdsByTypeDefault
        } else if (!librarySubtreeChanged && !anyReparented && updatedFolderIds.all { fid ->
                val old = prevFolders[fid]
                val new = nextFolders[fid]
                old == null || new == null || old.typeDefault == new.typeDefault
            }
        ) {
            val nextMap = HashMap<Int, List<UUID>>(personalFolderIdsByTypeDefault.size + 2)
            nextMap.putAll(personalFolderIdsByTypeDefault)
            for (removed in actualRemoved) {
                if (removed.typeDefault >= 0 && removed.id !in librarySubtreeIds) {
                    val bucket = nextMap[removed.typeDefault] ?: continue
                    val filtered = bucket.filter { it != removed.id }
                    if (filtered.isEmpty()) {
                        val _ = nextMap.remove(removed.typeDefault)
                    } else {
                        nextMap[removed.typeDefault] = filtered
                    }
                }
            }
            for (added in addedFolders) {
                if (added.typeDefault >= 0 && added.id !in nextLibrarySubtreeIds) {
                    val existing = nextMap[added.typeDefault]
                    nextMap[added.typeDefault] = if (existing == null) listOf(added.id) else existing + added.id
                }
            }
            nextMap
        } else {
            buildPersonalFoldersByTypeDefault(nextFolders, nextLibrarySubtreeIds)
        }

        val nextTrashId = nextPersonalByType[14]?.firstOrNull()
        val nextLostAndFoundId = nextPersonalByType[16]?.firstOrNull()
        val nextFavoritesId = nextPersonalByType[23]?.firstOrNull()

        // 4. Update trashSubtreeIds incrementally when possible; otherwise BFS from nextTrashId.
        val nextTrashSubtreeIds: Set<UUID> = if (nextTrashId == null) {
            emptySet()
        } else if (
            nextTrashId == trashFolderId &&
            !anyReparented &&
            actualRemoved.none { it.id in trashSubtreeIds } &&
            addedFolders.none { it.parentId in trashSubtreeIds || it.id == nextTrashId }
        ) {
            trashSubtreeIds
        } else {
            collectSubtreeIdsBfs(nextTrashId, nextChildIdsByParent)
        }

        // 5. Update personalFolderCount and unloaded folder metadata.
        val nextPersonalFolderCount: Int
        val nextUnloadedPersonal: Int
        val nextUnloadedLibrary: Int
        val nextFirstPersonal: UUID?
        val nextFirstLibrary: UUID?

        if (librarySubtreeChanged) {
            var personalCount = 0
            var unloadedPersonal = 0
            var unloadedLibrary = 0
            var firstPersonal: UUID? = null
            var firstLibrary: UUID? = null
            for (fid in nextFolders.keys) {
                val isLib = fid in nextLibrarySubtreeIds
                if (!isLib) personalCount++
                if (fid !in nextLoaded) {
                    if (isLib) {
                        unloadedLibrary++
                        if (firstLibrary == null) firstLibrary = fid
                    } else {
                        unloadedPersonal++
                        if (firstPersonal == null) firstPersonal = fid
                    }
                }
            }
            nextPersonalFolderCount = personalCount
            nextUnloadedPersonal = unloadedPersonal
            nextUnloadedLibrary = unloadedLibrary
            nextFirstPersonal = firstPersonal
            nextFirstLibrary = firstLibrary
        } else {
            var personalCount = personalFolderCount
            for (removed in actualRemoved) {
                if (removed.id !in librarySubtreeIds) personalCount--
            }
            for (added in addedFolders) {
                if (added.id !in nextLibrarySubtreeIds) personalCount++
            }
            nextPersonalFolderCount = personalCount.coerceAtLeast(0)

            var unloadedPersonal = unloadedPersonalCount
            var unloadedLibrary = unloadedLibraryCount
            val touched = HashSet<UUID>(actualRemoved.size + addedFolders.size + addedLoadedIds.size)
            for (removed in actualRemoved) {
                val _ = touched.add(removed.id)
            }
            for (added in addedFolders) {
                val _ = touched.add(added.id)
            }
            for (fid in addedLoadedIds) {
                val _ = touched.add(fid)
            }
            for (fid in touched) {
                val wasLib = fid in librarySubtreeIds
                val isLib = fid in nextLibrarySubtreeIds
                val wasUnloadedPersonal = fid in prevFolders && fid !in prevLoaded && !wasLib
                val isUnloadedPersonal = fid in nextFolders && fid !in nextLoaded && !isLib
                if (wasUnloadedPersonal != isUnloadedPersonal) {
                    unloadedPersonal += if (isUnloadedPersonal) 1 else -1
                }
                val wasUnloadedLibrary = fid in prevFolders && fid !in prevLoaded && wasLib
                val isUnloadedLibrary = fid in nextFolders && fid !in nextLoaded && isLib
                if (wasUnloadedLibrary != isUnloadedLibrary) {
                    unloadedLibrary += if (isUnloadedLibrary) 1 else -1
                }
            }
            nextUnloadedPersonal = unloadedPersonal.coerceAtLeast(0)
            nextUnloadedLibrary = unloadedLibrary.coerceAtLeast(0)
            nextFirstPersonal = resolveFirstUnloadedPersonal(
                folders = nextFolders,
                nextLoaded = nextLoaded,
                nextLibrarySubtreeIds = nextLibrarySubtreeIds,
                nextUnloadedPersonalCount = nextUnloadedPersonal,
                prevFirst = firstUnloadedPersonalFolderId,
                mayHaveEarlierUnloaded = false,
            )
            nextFirstLibrary = resolveFirstUnloadedLibrary(
                folders = nextFolders,
                nextLoaded = nextLoaded,
                nextLibrarySubtreeIds = nextLibrarySubtreeIds,
                nextUnloadedLibraryCount = nextUnloadedLibrary,
                prevFirst = firstUnloadedLibraryFolderId,
                mayHaveEarlierUnloaded = false,
            )
        }

        return InventoryFolderIndex(
            childIdsByParent = nextChildIdsByParent,
            librarySubtreeIds = nextLibrarySubtreeIds,
            personalFolderIdsByTypeDefault = nextPersonalByType,
            trashFolderId = nextTrashId,
            lostAndFoundFolderId = nextLostAndFoundId,
            favoritesFolderId = nextFavoritesId,
            trashSubtreeIds = nextTrashSubtreeIds,
            personalFolderCount = nextPersonalFolderCount,
            unloadedPersonalCount = nextUnloadedPersonal,
            unloadedLibraryCount = nextUnloadedLibrary,
            firstUnloadedPersonalFolderId = nextFirstPersonal,
            firstUnloadedLibraryFolderId = nextFirstLibrary,
        )
    }

    companion object {
        val EMPTY: InventoryFolderIndex = InventoryFolderIndex(
            childIdsByParent = emptyMap(),
            librarySubtreeIds = emptySet(),
            personalFolderIdsByTypeDefault = emptyMap(),
            trashFolderId = null,
            lostAndFoundFolderId = null,
            favoritesFolderId = null,
            trashSubtreeIds = emptySet(),
            personalFolderCount = 0,
            unloadedPersonalCount = 0,
            unloadedLibraryCount = 0,
            firstUnloadedPersonalFolderId = null,
            firstUnloadedLibraryFolderId = null,
        )

        fun fromState(
            folders: Map<UUID, InventoryFolder>,
            loaded: Set<UUID>,
            libraryRootId: UUID?,
        ): InventoryFolderIndex {
            if (folders.isEmpty()) {
                if (libraryRootId == null) return EMPTY
                return InventoryFolderIndex(
                    childIdsByParent = emptyMap(),
                    librarySubtreeIds = setOf(libraryRootId),
                    personalFolderIdsByTypeDefault = emptyMap(),
                    trashFolderId = null,
                    lostAndFoundFolderId = null,
                    favoritesFolderId = null,
                    trashSubtreeIds = emptySet(),
                    personalFolderCount = 0,
                    unloadedPersonalCount = 0,
                    unloadedLibraryCount = 0,
                    firstUnloadedPersonalFolderId = null,
                    firstUnloadedLibraryFolderId = null,
                )
            }

            val groupedChildren = HashMap<UUID, ArrayList<UUID>>()
            for (folder in folders.values) {
                val parentId = folder.parentId ?: continue
                val _ = groupedChildren.getOrPut(parentId) { ArrayList() }.add(folder.id)
            }
            for (list in groupedChildren.values) {
                if (list.size > 1) {
                    val nameComparator = LocaleCollation.stringComparator()
                    list.sortWith { a, b ->
                        val fa = folders[a]
                        val fb = folders[b]
                        when {
                            fa == null && fb == null -> a.compareTo(b)
                            fa == null -> 1
                            fb == null -> -1
                            else -> nameComparator.compare(fa.name, fb.name)
                        }
                    }
                }
            }

            val libraryIds = if (libraryRootId == null) {
                emptySet()
            } else {
                collectSubtreeIdsBfs(libraryRootId, groupedChildren)
            }

            val personalByType = HashMap<Int, ArrayList<UUID>>()
            var personalCount = 0
            var unloadedPersonal = 0
            var unloadedLibrary = 0
            var firstUnloadedPersonal: UUID? = null
            var firstUnloadedLibrary: UUID? = null

            for ((fid, folder) in folders) {
                val isLib = fid in libraryIds
                if (!isLib) {
                    personalCount++
                    if (folder.typeDefault >= 0) {
                        val _ = personalByType.getOrPut(folder.typeDefault) { ArrayList(1) }.add(fid)
                    }
                    if (fid !in loaded) {
                        unloadedPersonal++
                        if (firstUnloadedPersonal == null) firstUnloadedPersonal = fid
                    }
                } else if (fid !in loaded) {
                    unloadedLibrary++
                    if (firstUnloadedLibrary == null) firstUnloadedLibrary = fid
                }
            }

            val trashId = personalByType[14]?.firstOrNull()
            val lostAndFoundId = personalByType[16]?.firstOrNull()
            val favoritesId = personalByType[23]?.firstOrNull()
            val trashIds = if (trashId == null) emptySet() else collectSubtreeIdsBfs(trashId, groupedChildren)

            return InventoryFolderIndex(
                childIdsByParent = groupedChildren,
                librarySubtreeIds = libraryIds,
                personalFolderIdsByTypeDefault = personalByType,
                trashFolderId = trashId,
                lostAndFoundFolderId = lostAndFoundId,
                favoritesFolderId = favoritesId,
                trashSubtreeIds = trashIds,
                personalFolderCount = personalCount,
                unloadedPersonalCount = unloadedPersonal,
                unloadedLibraryCount = unloadedLibrary,
                firstUnloadedPersonalFolderId = firstUnloadedPersonal,
                firstUnloadedLibraryFolderId = firstUnloadedLibrary,
            )
        }

        private fun collectSubtreeIdsBfs(
            rootId: UUID,
            childIdsByParent: Map<UUID, List<UUID>>,
        ): Set<UUID> {
            val result = HashSet<UUID>()
            val queue = ArrayDeque<UUID>()
            val _ = result.add(rootId)
            queue.addLast(rootId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                val children = childIdsByParent[current] ?: continue
                for (childId in children) {
                    if (result.add(childId)) {
                        queue.addLast(childId)
                    }
                }
            }
            return result
        }

        private fun buildPersonalFoldersByTypeDefault(
            folders: Map<UUID, InventoryFolder>,
            librarySubtreeIds: Set<UUID>,
        ): Map<Int, List<UUID>> {
            if (folders.isEmpty()) return emptyMap()
            val grouped = HashMap<Int, ArrayList<UUID>>()
            for (folder in folders.values) {
                if (folder.typeDefault < 0) continue
                if (folder.id in librarySubtreeIds) continue
                val _ = grouped.getOrPut(folder.typeDefault) { ArrayList(1) }.add(folder.id)
            }
            return grouped
        }

        private fun resolveFirstUnloadedPersonal(
            folders: Map<UUID, InventoryFolder>,
            nextLoaded: Set<UUID>,
            nextLibrarySubtreeIds: Set<UUID>,
            nextUnloadedPersonalCount: Int,
            prevFirst: UUID?,
            mayHaveEarlierUnloaded: Boolean,
        ): UUID? {
            if (nextUnloadedPersonalCount <= 0) return null
            if (
                !mayHaveEarlierUnloaded &&
                prevFirst != null &&
                prevFirst in folders &&
                prevFirst !in nextLoaded &&
                prevFirst !in nextLibrarySubtreeIds
            ) {
                return prevFirst
            }
            for (fid in folders.keys) {
                if (fid !in nextLoaded && fid !in nextLibrarySubtreeIds) {
                    return fid
                }
            }
            return null
        }

        private fun resolveFirstUnloadedLibrary(
            folders: Map<UUID, InventoryFolder>,
            nextLoaded: Set<UUID>,
            nextLibrarySubtreeIds: Set<UUID>,
            nextUnloadedLibraryCount: Int,
            prevFirst: UUID?,
            mayHaveEarlierUnloaded: Boolean,
        ): UUID? {
            if (nextUnloadedLibraryCount <= 0) return null
            if (
                !mayHaveEarlierUnloaded &&
                prevFirst != null &&
                prevFirst in folders &&
                prevFirst !in nextLoaded &&
                prevFirst in nextLibrarySubtreeIds
            ) {
                return prevFirst
            }
            for (fid in folders.keys) {
                if (fid !in nextLoaded && fid in nextLibrarySubtreeIds) {
                    return fid
                }
            }
            return null
        }
    }
}
