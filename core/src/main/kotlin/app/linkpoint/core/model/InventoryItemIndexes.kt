package app.linkpoint.core.model

import java.util.UUID

/**
 * Immutable incremental index of landmark (`assetType == 3`) and link (`assetType == 24`) items
 * per folder, plus an ID lookup table of tracked items for `AT_LINK` resolution without building
 * [InventoryState.itemById] over all loaded inventory items.
 */
internal class InventoryLandmarkIndex private constructor(
    val candidatesByFolder: Map<UUID, List<InventoryItem>>,
    val targetById: Map<UUID, InventoryItem>,
) {
    /**
     * Resolve `AT_LINK` (`assetType == 24`) chains against [targetById] without triggering a full
     * [InventoryState.itemById] map build.
     */
    fun resolveItem(item: InventoryItem): InventoryItem {
        if (item.assetType != 24) return item
        val firstTargetId = item.assetId ?: return item
        if (firstTargetId == item.id) return item
        val firstTarget = targetById[firstTargetId] ?: return item
        if (firstTarget.assetType != 24) return firstTarget
        var cur = firstTarget
        val visited = HashSet<UUID>(4)
        visited += item.id
        while (cur.assetType == 24 && visited.add(cur.id)) {
            val targetId = cur.assetId ?: break
            cur = targetById[targetId] ?: break
        }
        return cur
    }

    /**
     * Incrementally update this index in `O(k)` where `k` is the item count in [updatedFolders].
     * Returns `this` without allocating when neither removed nor updated folders affect tracked
     * landmark or link items.
     */
    fun applyFolderDelta(
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryLandmarkIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var anyOldAffected = false
        for (fid in removedFolderIds) {
            if (fid in candidatesByFolder) {
                anyOldAffected = true
                break
            }
        }
        if (!anyOldAffected) {
            for (fid in updatedFolders.keys) {
                if (fid in candidatesByFolder) {
                    anyOldAffected = true
                    break
                }
            }
        }

        var newCandidatesByFolder: LinkedHashMap<UUID, List<InventoryItem>>? = null
        for ((fid, folderItems) in updatedFolders) {
            var filtered: ArrayList<InventoryItem>? = null
            for (item in folderItems) {
                if (isTracked(item)) {
                    if (filtered == null) filtered = ArrayList()
                    filtered += item
                }
            }
            if (filtered != null) {
                if (newCandidatesByFolder == null) newCandidatesByFolder = LinkedHashMap()
                newCandidatesByFolder[fid] = filtered
            }
        }

        if (!anyOldAffected && newCandidatesByFolder == null) {
            return this
        }

        val nextCandidates = LinkedHashMap<UUID, List<InventoryItem>>(candidatesByFolder)
        val nextTargets = HashMap<UUID, InventoryItem>(targetById)
        val removedIds = HashSet<UUID>()

        for (fid in removedFolderIds) {
            val oldList = nextCandidates.remove(fid) ?: continue
            for (oldItem in oldList) {
                val _ = nextTargets.remove(oldItem.id)
                removedIds += oldItem.id
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = nextCandidates.remove(fid) ?: continue
            for (oldItem in oldList) {
                val _ = nextTargets.remove(oldItem.id)
                removedIds += oldItem.id
            }
        }
        if (newCandidatesByFolder != null) {
            for ((fid, newList) in newCandidatesByFolder) {
                nextCandidates[fid] = newList
                for (item in newList) {
                    nextTargets[item.id] = item
                    removedIds -= item.id
                }
            }
        }
        if (removedIds.isNotEmpty() && nextCandidates.isNotEmpty()) {
            for (list in nextCandidates.values) {
                for (item in list) {
                    if (item.id in removedIds) {
                        val _ = nextTargets.putIfAbsent(item.id, item)
                        removedIds -= item.id
                        if (removedIds.isEmpty()) break
                    }
                }
                if (removedIds.isEmpty()) break
            }
        }

        if (nextCandidates.isEmpty()) return EMPTY
        return InventoryLandmarkIndex(
            candidatesByFolder = nextCandidates,
            targetById = nextTargets,
        )
    }

    fun applySingleFolderDelta(
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryLandmarkIndex = applyFolderDelta(updatedFolders = mapOf(folderId to folderItems))

    companion object {
        val EMPTY: InventoryLandmarkIndex = InventoryLandmarkIndex(
            candidatesByFolder = emptyMap(),
            targetById = emptyMap(),
        )

        fun isTracked(item: InventoryItem): Boolean = item.assetType == 3 || item.assetType == 24

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryLandmarkIndex {
            if (items.isEmpty()) return EMPTY
            var candidatesByFolder: LinkedHashMap<UUID, List<InventoryItem>>? = null
            var targetById: HashMap<UUID, InventoryItem>? = null
            for ((folderId, folderItems) in items) {
                var folderCandidates: ArrayList<InventoryItem>? = null
                for (item in folderItems) {
                    if (isTracked(item)) {
                        if (folderCandidates == null) folderCandidates = ArrayList()
                        folderCandidates += item
                        if (targetById == null) targetById = HashMap()
                        val _ = targetById.putIfAbsent(item.id, item)
                    }
                }
                if (folderCandidates != null) {
                    if (candidatesByFolder == null) candidatesByFolder = LinkedHashMap()
                    candidatesByFolder[folderId] = folderCandidates
                }
            }
            if (candidatesByFolder == null) return EMPTY
            return InventoryLandmarkIndex(
                candidatesByFolder = candidatesByFolder,
                targetById = targetById ?: emptyMap(),
            )
        }
    }
}

/**
 * Immutable item lookup index carried across [InventoryState] snapshots once initialized.
 *
 * Uses a [base] map plus a bounded [overlay] of added/updated/removed item IDs so crawl waves
 * updating a handful of folders avoid copying an O(I) map on every emission while preserving
 * snapshot immutability and O(1) [find] lookups.
 */
internal class InventoryItemIndex private constructor(
    private val base: Map<UUID, InventoryItem>,
    private val overlay: Map<UUID, InventoryItem?>,
) {
    fun find(itemId: UUID): InventoryItem? {
        if (overlay.isNotEmpty() && itemId in overlay) {
            return overlay[itemId]
        }
        return base[itemId]
    }

    fun applyFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryItemIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var deltaEstimate = 0
        var anyChange = false
        for (fid in removedFolderIds) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
        }
        for ((fid, newList) in updatedFolders) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
            if (newList.isNotEmpty()) {
                deltaEstimate += newList.size
                anyChange = true
            }
        }
        if (!anyChange) return this

        val nextOverlay = HashMap<UUID, InventoryItem?>(overlay.size + deltaEstimate + 4)
        nextOverlay.putAll(overlay)

        for (fid in removedFolderIds) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                if (oldItem.id in base) {
                    nextOverlay[oldItem.id] = null
                } else {
                    val _ = nextOverlay.remove(oldItem.id)
                }
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                if (oldItem.id in base) {
                    nextOverlay[oldItem.id] = null
                } else {
                    val _ = nextOverlay.remove(oldItem.id)
                }
            }
        }
        for (newList in updatedFolders.values) {
            for (item in newList) {
                nextOverlay[item.id] = item
            }
        }

        if (nextOverlay.size >= COMPACT_THRESHOLD) {
            val compacted = HashMap<UUID, InventoryItem>(base.size + nextOverlay.size)
            compacted.putAll(base)
            for ((id, item) in nextOverlay) {
                if (item == null) {
                    val _ = compacted.remove(id)
                } else {
                    compacted[id] = item
                }
            }
            return if (compacted.isEmpty()) EMPTY else InventoryItemIndex(base = compacted, overlay = emptyMap())
        }
        if (base.isEmpty() && nextOverlay.isEmpty()) return EMPTY
        return InventoryItemIndex(base = base, overlay = nextOverlay)
    }

    fun applySingleFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryItemIndex = applyFolderDelta(
        prevItems = prevItems,
        updatedFolders = mapOf(folderId to folderItems),
    )

    companion object {
        private const val COMPACT_THRESHOLD = 2_048

        val EMPTY: InventoryItemIndex = InventoryItemIndex(
            base = emptyMap(),
            overlay = emptyMap(),
        )

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryItemIndex {
            if (items.isEmpty()) return EMPTY
            var total = 0
            for (list in items.values) {
                total += list.size
            }
            if (total == 0) return EMPTY
            val index = HashMap<UUID, InventoryItem>((total * 4) / 3 + 1)
            for (list in items.values) {
                for (item in list) {
                    val _ = index.putIfAbsent(item.id, item)
                }
            }
            return InventoryItemIndex(base = index, overlay = emptyMap())
        }
    }
}

/**
 * Immutable asset-ID lookup index carried across [InventoryState] snapshots once initialized.
 *
 * Uses a [base] map plus a bounded [overlay] of added/updated/removed asset buckets so crawl waves
 * updating a handful of folders avoid copying an O(I) map on every emission while preserving
 * snapshot immutability, multi-item asset-ID collisions, and O(1) asset-ID lookups.
 */
internal class InventoryAssetIndex private constructor(
    private val base: Map<UUID, Any>,
    private val overlay: Map<UUID, Any?>,
) {
    private class ItemBucket(val items: List<InventoryItem>)

    fun findItem(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = false,
    ): InventoryItem? {
        val entry = if (overlay.isNotEmpty() && assetId in overlay) {
            overlay[assetId]
        } else {
            base[assetId]
        } ?: return null

        return when (entry) {
            is InventoryItem -> if (matches(entry, assetType, requireNonBlankName)) entry else null

            is ItemBucket -> {
                val items = entry.items
                for (i in items.indices) {
                    val item = items[i]
                    if (matches(item, assetType, requireNonBlankName)) return item
                }
                null
            }

            else -> null
        }
    }

    fun findItemName(
        assetId: UUID,
        assetType: Int? = null,
        requireNonBlankName: Boolean = true,
    ): String? = findItem(
        assetId = assetId,
        assetType = assetType,
        requireNonBlankName = requireNonBlankName,
    )?.name

    fun applyFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        removedFolderIds: Collection<UUID> = emptyList(),
        updatedFolders: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryAssetIndex {
        if (removedFolderIds.isEmpty() && updatedFolders.isEmpty()) return this

        var deltaEstimate = 0
        var anyChange = false
        for (fid in removedFolderIds) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
        }
        for ((fid, newList) in updatedFolders) {
            val oldList = prevItems[fid]
            if (!oldList.isNullOrEmpty()) {
                deltaEstimate += oldList.size
                anyChange = true
            }
            if (newList.isNotEmpty()) {
                deltaEstimate += newList.size
                anyChange = true
            }
        }
        if (!anyChange) return this

        val nextOverlay = HashMap<UUID, Any?>(overlay.size + deltaEstimate + 4)
        nextOverlay.putAll(overlay)

        fun currentEntry(assetId: UUID): Any? = if (assetId in nextOverlay) {
            nextOverlay[assetId]
        } else {
            base[assetId]
        }

        fun removeItem(oldItem: InventoryItem) {
            val assetId = oldItem.assetId ?: return
            val cur = currentEntry(assetId) ?: return
            val next: Any? = when (cur) {
                is InventoryItem -> if (cur.id == oldItem.id) null else cur

                is ItemBucket -> {
                    val list = cur.items
                    var idx = -1
                    for (i in list.indices) {
                        if (list[i].id == oldItem.id) {
                            idx = i
                            break
                        }
                    }
                    when {
                        idx < 0 -> cur

                        list.size == 2 -> list[1 - idx]

                        else -> {
                            val remaining = ArrayList<InventoryItem>(list.size - 1)
                            for (i in list.indices) {
                                if (i != idx) {
                                    val _ = remaining.add(list[i])
                                }
                            }
                            ItemBucket(remaining)
                        }
                    }
                }

                else -> null
            }
            if (next === cur) return
            if (next == null) {
                if (assetId in base) {
                    nextOverlay[assetId] = null
                } else {
                    val _ = nextOverlay.remove(assetId)
                }
            } else {
                nextOverlay[assetId] = next
            }
        }

        fun addItem(item: InventoryItem) {
            val assetId = item.assetId ?: return
            val cur = currentEntry(assetId)
            val next: Any = when (cur) {
                null -> item

                is InventoryItem -> {
                    if (cur.id == item.id) {
                        item
                    } else {
                        ItemBucket(listOf(cur, item))
                    }
                }

                is ItemBucket -> {
                    val list = cur.items
                    val updated = ArrayList<InventoryItem>(list.size + 1)
                    var replaced = false
                    for (i in list.indices) {
                        val existing = list[i]
                        if (existing.id == item.id) {
                            val _ = updated.add(item)
                            replaced = true
                        } else {
                            val _ = updated.add(existing)
                        }
                    }
                    if (!replaced) {
                        val _ = updated.add(item)
                    }
                    ItemBucket(updated)
                }

                else -> item
            }
            nextOverlay[assetId] = next
        }

        for (fid in removedFolderIds) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                removeItem(oldItem)
            }
        }
        for (fid in updatedFolders.keys) {
            val oldList = prevItems[fid] ?: continue
            for (oldItem in oldList) {
                removeItem(oldItem)
            }
        }
        for (newList in updatedFolders.values) {
            for (item in newList) {
                addItem(item)
            }
        }

        if (nextOverlay.size >= COMPACT_THRESHOLD) {
            val compacted = HashMap<UUID, Any>(base.size + nextOverlay.size)
            compacted.putAll(base)
            for ((assetId, entry) in nextOverlay) {
                if (entry == null) {
                    val _ = compacted.remove(assetId)
                } else {
                    compacted[assetId] = entry
                }
            }
            return if (compacted.isEmpty()) EMPTY else InventoryAssetIndex(base = compacted, overlay = emptyMap())
        }
        if (base.isEmpty() && nextOverlay.isEmpty()) return EMPTY
        return InventoryAssetIndex(base = base, overlay = nextOverlay)
    }

    fun applySingleFolderDelta(
        prevItems: Map<UUID, List<InventoryItem>>,
        folderId: UUID,
        folderItems: List<InventoryItem>,
    ): InventoryAssetIndex = applyFolderDelta(
        prevItems = prevItems,
        updatedFolders = mapOf(folderId to folderItems),
    )

    private fun matches(
        item: InventoryItem,
        assetType: Int?,
        requireNonBlankName: Boolean,
    ): Boolean {
        if (assetType != null && item.assetType != assetType) return false
        if (requireNonBlankName && item.name.isBlank()) return false
        return true
    }

    companion object {
        private const val COMPACT_THRESHOLD = 2_048

        val EMPTY: InventoryAssetIndex = InventoryAssetIndex(
            base = emptyMap(),
            overlay = emptyMap(),
        )

        fun fromItems(items: Map<UUID, List<InventoryItem>>): InventoryAssetIndex {
            if (items.isEmpty()) return EMPTY
            var total = 0
            for (list in items.values) {
                total += list.size
            }
            if (total == 0) return EMPTY
            val index = HashMap<UUID, Any>((total * 4) / 3 + 1)
            val mutableBuckets = HashMap<UUID, ArrayList<InventoryItem>>()
            for (list in items.values) {
                for (item in list) {
                    val assetId = item.assetId ?: continue
                    val existing = index[assetId]
                    when (existing) {
                        null -> index[assetId] = item

                        is InventoryItem -> {
                            if (existing.id != item.id) {
                                val bucket = ArrayList<InventoryItem>(2)
                                val _ = bucket.add(existing)
                                val _ = bucket.add(item)
                                mutableBuckets[assetId] = bucket
                                index[assetId] = ItemBucket(bucket)
                            }
                        }

                        is ItemBucket -> {
                            val bucket = mutableBuckets[assetId]
                            if (bucket != null && bucket.none { it.id == item.id }) {
                                val _ = bucket.add(item)
                            }
                        }
                    }
                }
            }
            return if (index.isEmpty()) EMPTY else InventoryAssetIndex(base = index, overlay = emptyMap())
        }
    }
}
