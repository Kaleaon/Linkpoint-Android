package app.linkpoint.core.model

import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

/**
 * True when a `#RLV` folder segment name is hidden and must be excluded from `#RLV` visibility,
 * directory listings (`@getinv`, `@getinvworn`), folder searches (`@findfolder`, `@findfolders`),
 * and recursive traversal (`@attachall`, `@detachall`).
 *
 * Matches Firestorm RLVa: blank names, `.`-prefixed dot-folders, and `~`-prefixed private folders
 * are hidden.
 */
fun isHiddenRlvFolderName(name: String): Boolean {
    val trimmed = name.trim()
    return trimmed.isEmpty() || trimmed.startsWith(".") || trimmed.startsWith("~")
}

/** One visible direct or `AT_LINK_FOLDER`-linked child entry under a `#RLV` folder. */
data class RlvSharedChild(
    val name: String,
    val folder: InventoryFolder,
    val isLink: Boolean,
)

/** One reachable virtual folder node inside the `#RLV` tree. */
data class RlvVirtualFolderNode(
    val folder: InventoryFolder,
    val relativePath: String,
    val normalizedPath: String,
)

/**
 * Immutable, cycle-safe virtual `#RLV` folder index derived lazily from an [InventoryState] snapshot.
 *
 * Resolves both direct child [InventoryFolder] entries and `AT_LINK_FOLDER` (`assetType == 25`)
 * symlinks via [InventoryState.resolveLinkedFolderId], excludes `.`-prefixed and `~`-prefixed
 * folder segments, guards against cyclic symlinks with a per-path ancestor set, and maps every
 * `#RLV` folder, item ID, and `AT_LINK` (`assetType == 24`) target UUID to all visible virtual
 * `#RLV` folder paths for constant-time lookups.
 */
class RlvSharedFolderIndex private constructor(
    val rootFolder: InventoryFolder?,
    private val nodesByNormalizedPath: Map<String, RlvVirtualFolderNode>,
    private val orderedSubfolderNodes: List<RlvVirtualFolderNode>,
    private val pathsByFolderId: Map<UUID, List<String>>,
    private val descendantPathsByFolderId: Map<UUID, List<String>>,
    private val pathsByItemId: Map<UUID, List<String>>,
) {
    /**
     * Resolve `#RLV/<subPath>` to its target [InventoryFolder], following direct children and
     * `AT_LINK_FOLDER` symlinks while rejecting any `.`-prefixed or `~`-prefixed segment.
     */
    fun resolveFolder(subPath: String): InventoryFolder? {
        val root = rootFolder ?: return null
        val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return root
        if (segments.any { isHiddenRlvFolderName(it) }) return null
        val normalized = segments.joinToString("/") { it.lowercase() }
        return nodesByNormalizedPath[normalized]?.folder
    }

    /** All visible virtual `#RLV` relative paths reaching [folderId] (`""` for `#RLV` root). */
    fun pathsForFolderId(folderId: UUID): List<String> = pathsByFolderId[folderId].orEmpty()

    /**
     * All visible virtual `#RLV` relative paths at or beneath [folderId] (including paths reached
     * via `AT_LINK_FOLDER` symlinks).
     */
    fun descendantPathsForFolder(folderId: UUID): List<String> = descendantPathsByFolderId[folderId].orEmpty()

    /**
     * All visible virtual `#RLV` relative paths containing [itemId] directly, via an `AT_LINK`
     * inside `#RLV`, or via an `AT_LINK` outside `#RLV` (such as COF) targeting an item inside `#RLV`.
     */
    fun pathsForItemId(inv: InventoryState, itemId: UUID): List<String> {
        val direct = pathsByItemId[itemId]
        val item = inv.findItem(itemId)
        val linkTargetId = if (item != null && item.assetType == ASSET_TYPE_LINK) {
            inv.linkTargetId(item).takeIf { it != itemId }
        } else {
            null
        }
        val rawAssetId = if (item != null && item.assetType == ASSET_TYPE_LINK) {
            item.assetId?.takeIf { it != NULL_UUID && it != itemId && it != linkTargetId }
        } else {
            null
        }
        if (linkTargetId == null && rawAssetId == null) {
            return direct.orEmpty()
        }
        val out = LinkedHashSet<String>()
        direct?.let { val _ = out.addAll(it) }
        linkTargetId?.let { target -> pathsByItemId[target]?.let { val _ = out.addAll(it) } }
        rawAssetId?.let { asset -> pathsByItemId[asset]?.let { val _ = out.addAll(it) } }
        return if (out.isEmpty()) emptyList() else out.toList()
    }

    /** All visible virtual `#RLV` relative paths matching any item or link UUID in [itemIds]. */
    fun pathsForItemIds(inv: InventoryState, itemIds: Collection<UUID>): List<String> {
        if (itemIds.isEmpty() || rootFolder == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (id in itemIds) {
            pathsByItemId[id]?.let { val _ = out.addAll(it) }
            val item = inv.findItem(id)
            if (item != null && item.assetType == ASSET_TYPE_LINK) {
                val targetId = inv.linkTargetId(item)
                if (targetId != id) {
                    pathsByItemId[targetId]?.let { val _ = out.addAll(it) }
                }
                val rawAsset = item.assetId
                if (rawAsset != null && rawAsset != NULL_UUID && rawAsset != id && rawAsset != targetId) {
                    pathsByItemId[rawAsset]?.let { val _ = out.addAll(it) }
                }
            }
        }
        return if (out.isEmpty()) emptyList() else out.toList()
    }

    /**
     * Find all visible virtual `#RLV` folder paths matching all `&&`-separated [criteria] keywords,
     * in BFS order, excluding `.`-prefixed and `~`-prefixed segments.
     */
    fun findFolderPaths(criteria: String): List<String> {
        if (rootFolder == null) return emptyList()
        val keywords = criteria.split("&&").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) return emptyList()
        val matches = ArrayList<String>()
        for (node in orderedSubfolderNodes) {
            if (keywords.all { node.normalizedPath.contains(it) }) {
                matches += node.relativePath
            }
        }
        return matches
    }

    companion object {
        private const val SHARED_ROOT_NAME = "#RLV"
        private const val ASSET_TYPE_LINK = 24
        private const val ASSET_TYPE_LINK_FOLDER = 25
        private const val MAX_TRAVERSAL_DEPTH = 64
        private const val MAX_VIRTUAL_NODES = 16_384
        private val NULL_UUID = UUID(0L, 0L)

        val EMPTY = RlvSharedFolderIndex(
            rootFolder = null,
            nodesByNormalizedPath = emptyMap(),
            orderedSubfolderNodes = emptyList(),
            pathsByFolderId = emptyMap(),
            descendantPathsByFolderId = emptyMap(),
            pathsByItemId = emptyMap(),
        )

        /** Locate the `#RLV` root folder directly under `inv.rootId`, or `null` if absent. */
        fun findSharedRootFolder(inv: InventoryState): InventoryFolder? {
            val rootId = inv.rootId ?: return null
            return inv.children(rootId).firstOrNull {
                it.name.equals(SHARED_ROOT_NAME, ignoreCase = true)
            }
        }

        /**
         * Visible direct child [InventoryFolder] entries and `AT_LINK_FOLDER` (`assetType == 25`)
         * symlinks of [folderId], excluding `.`-prefixed and `~`-prefixed folder names.
         *
         * Direct child folders take precedence over duplicate case-insensitive symlink names.
         */
        fun visibleChildren(inv: InventoryState, folderId: UUID): List<RlvSharedChild> {
            val entries = ArrayList<RlvSharedChild>()
            val seenNamesLower = HashSet<String>()

            for (child in inv.children(folderId)) {
                val trimmed = child.name.trim()
                if (isHiddenRlvFolderName(trimmed)) continue
                if (seenNamesLower.add(trimmed.lowercase())) {
                    entries += RlvSharedChild(name = trimmed, folder = child, isLink = false)
                }
            }

            for (item in inv.items[folderId].orEmpty()) {
                if (item.assetType != ASSET_TYPE_LINK_FOLDER) continue
                val targetFolderId = inv.resolveLinkedFolderId(item) ?: continue
                val targetFolder = inv.folders[targetFolderId] ?: continue
                val linkName = item.name.trim().ifEmpty { targetFolder.name.trim() }
                if (isHiddenRlvFolderName(linkName)) continue
                if (seenNamesLower.add(linkName.lowercase())) {
                    entries += RlvSharedChild(name = linkName, folder = targetFolder, isLink = true)
                }
            }

            if (entries.size > 1) {
                val nameComparator = LocaleCollation.stringComparator()
                entries.sortWith(compareBy<RlvSharedChild, String>(nameComparator) { it.name }.thenBy { it.name })
            }
            return entries
        }

        /** Build a cycle-safe [RlvSharedFolderIndex] over [inv]. */
        fun build(inv: InventoryState): RlvSharedFolderIndex {
            val rlvRoot = findSharedRootFolder(inv) ?: return EMPTY

            val nodesByNormalizedPath = LinkedHashMap<String, RlvVirtualFolderNode>()
            val orderedSubfolderNodes = ArrayList<RlvVirtualFolderNode>()
            val pathsByFolderId = HashMap<UUID, LinkedHashSet<String>>()
            val descendantPathsByFolderId = HashMap<UUID, LinkedHashSet<String>>()
            val pathsByItemId = HashMap<UUID, LinkedHashSet<String>>()

            data class QueueEntry(
                val folder: InventoryFolder,
                val relPath: String,
                val normPath: String,
                val ancestorFolderIds: Set<UUID>,
                val depth: Int,
            )

            val queue = ArrayDeque<QueueEntry>()
            val rootAncestors = setOf(rlvRoot.id)
            queue.addLast(
                QueueEntry(
                    folder = rlvRoot,
                    relPath = "",
                    normPath = "",
                    ancestorFolderIds = rootAncestors,
                    depth = 0,
                ),
            )

            var visitedNodeCount = 0
            while (queue.isNotEmpty() && visitedNodeCount < MAX_VIRTUAL_NODES) {
                val entry = queue.removeFirst()
                val node = RlvVirtualFolderNode(
                    folder = entry.folder,
                    relativePath = entry.relPath,
                    normalizedPath = entry.normPath,
                )
                if (nodesByNormalizedPath.putIfAbsent(entry.normPath, node) != null) {
                    continue
                }
                visitedNodeCount++

                if (entry.relPath.isNotEmpty()) {
                    orderedSubfolderNodes += node
                }

                val _ = pathsByFolderId.getOrPut(entry.folder.id) { LinkedHashSet() }.add(entry.relPath)
                for (ancestorId in entry.ancestorFolderIds) {
                    val _ = descendantPathsByFolderId.getOrPut(ancestorId) { LinkedHashSet() }.add(entry.relPath)
                }

                for (item in inv.items[entry.folder.id].orEmpty()) {
                    val _ = pathsByItemId.getOrPut(item.id) { LinkedHashSet() }.add(entry.relPath)
                    if (item.assetType == ASSET_TYPE_LINK) {
                        val rawAsset = item.assetId
                        if (rawAsset != null && rawAsset != NULL_UUID) {
                            val _ = pathsByItemId.getOrPut(rawAsset) { LinkedHashSet() }.add(entry.relPath)
                        }
                        val targetId = inv.linkTargetId(item)
                        if (targetId != NULL_UUID && targetId != item.id && targetId != rawAsset) {
                            val _ = pathsByItemId.getOrPut(targetId) { LinkedHashSet() }.add(entry.relPath)
                        }
                    }
                }

                if (entry.depth >= MAX_TRAVERSAL_DEPTH) continue

                for (child in visibleChildren(inv, entry.folder.id)) {
                    // Per-path ancestor cycle check prevents infinite recursion on circular AT_LINK_FOLDER
                    // symlinks while still allowing diamond symlinks to index every distinct virtual path.
                    if (child.folder.id in entry.ancestorFolderIds) continue
                    val nextRelPath = if (entry.relPath.isEmpty()) child.name else "${entry.relPath}/${child.name}"
                    val nextNormPath = if (entry.normPath.isEmpty()) child.name.lowercase() else "${entry.normPath}/${child.name.lowercase()}"
                    val nextAncestors = LinkedHashSet<UUID>(entry.ancestorFolderIds.size + 1).apply {
                        val _ = addAll(entry.ancestorFolderIds)
                        val _ = add(child.folder.id)
                    }
                    queue.addLast(
                        QueueEntry(
                            folder = child.folder,
                            relPath = nextRelPath,
                            normPath = nextNormPath,
                            ancestorFolderIds = nextAncestors,
                            depth = entry.depth + 1,
                        ),
                    )
                }
            }

            return RlvSharedFolderIndex(
                rootFolder = rlvRoot,
                nodesByNormalizedPath = nodesByNormalizedPath,
                orderedSubfolderNodes = orderedSubfolderNodes,
                pathsByFolderId = pathsByFolderId.mapValues { (_, set) -> set.toList() },
                descendantPathsByFolderId = descendantPathsByFolderId.mapValues { (_, set) -> set.toList() },
                pathsByItemId = pathsByItemId.mapValues { (_, set) -> set.toList() },
            )
        }
    }
}
