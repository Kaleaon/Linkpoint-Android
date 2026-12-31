package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RlvSharedFolderIndex
import java.util.UUID

// #RLV shared-folder tree resolution, worn-state bitmask computation, and item collection
// helpers extracted from RlvaEngine.

/** Locate the `#RLV` root folder directly under `inv.rootId`, or null if absent. */
internal fun rlvaFindSharedRootFolder(inv: InventoryState): InventoryFolder? = RlvSharedFolderIndex.findSharedRootFolder(inv)

/**
 * Resolve `#RLV/<subPath>` inside [inv], following both direct child folders and
 * `AT_LINK_FOLDER` symlinks via [InventoryState.rlvSharedFolderIndex].
 * Strictly ignores any folder segment starting with `.` or `~`, matching Firestorm RLVa.
 */
internal fun rlvaResolveSharedFolder(inv: InventoryState, subPath: String): InventoryFolder? = inv.rlvSharedFolderIndex.resolveFolder(subPath)

/**
 * Resolve the relative path under `#RLV` for [folderId], or `null` if [folderId] is outside
 * `#RLV`, resides inside any `.`-prefixed or `~`-prefixed folder, or encounters a cycle.
 * Returns `""` when [folderId] is the `#RLV` root folder itself.
 */
internal fun rlvaResolveSharedFolderPathForFolder(inv: InventoryState, folderId: UUID): String? = inv.rlvSharedFolderIndex.pathsForFolderId(folderId).firstOrNull()

/**
 * Resolve the relative path under `#RLV` for inventory [itemId], or `null` if neither the item
 * nor its link target resides inside a visible (non-dot, non-tilde) `#RLV` folder.
 */
internal fun rlvaResolveSharedFolderPathForItem(inv: InventoryState, itemId: UUID): String? = inv.rlvSharedFolderIndex.pathsForItemId(inv, itemId).firstOrNull()

/**
 * Visible (non-dot, non-tilde) direct child folders and `AT_LINK_FOLDER` symlink targets of
 * [folderId], with symlinks exposing their link name, sorted alphabetically.
 */
internal fun rlvaVisibleSharedSubfolders(inv: InventoryState, folderId: UUID): List<InventoryFolder> = RlvSharedFolderIndex.visibleChildren(inv, folderId).map { entry ->
    if (entry.isLink && entry.folder.name != entry.name) {
        entry.folder.copy(name = entry.name)
    } else {
        entry.folder
    }
}

/**
 * Format `#RLV` reply for `@getinv` or `@getinvworn` against [inv] and [wornItemIds].
 * For `@getinvworn`, emits `|<self_digits>,<child>|<child_digits>,...` where each 2-digit mask is:
 * - first digit: direct wearable/attachable items (`0`=none, `1`=none worn, `2`=some worn, `3`=all worn)
 * - second digit: descendant visible subfolder items (`0`=none, `1`=none worn, `2`=some worn, `3`=all worn)
 */
internal fun rlvaQuerySharedFolderReply(
    inv: InventoryState,
    subPath: String,
    includeWornState: Boolean,
    wornItemIds: Set<UUID>,
): String {
    val target = rlvaResolveSharedFolder(inv, subPath) ?: return ""
    val children = rlvaVisibleSharedSubfolders(inv, target.id)
    if (!includeWornState) {
        return children.joinToString(",") { it.name }
    }
    val selfMask = rlvaComputeFolderWornMask(inv, target.id, wornItemIds)
    val childMasks = children.associate { it.name to rlvaComputeFolderWornMask(inv, it.id, wornItemIds) }
    return formatRlvaSharedFolderReply(
        subFolderNames = children.map { it.name },
        includeWornState = true,
        selfWornMask = selfMask,
        childWornMasks = childMasks,
    )
}

/** Compute the 2-digit RLVa `@getinvworn` worn-state mask (`00`..`33`) for [folderId]. */
internal fun rlvaComputeFolderWornMask(
    inv: InventoryState,
    folderId: UUID,
    wornItemIds: Set<UUID>,
): String {
    val directItems = rlvaWearableOrAttachableItems(inv, folderId)
    val directDigit = rlvaWornStateDigit(inv, directItems, wornItemIds)
    val descendantItems = rlvaCollectDescendantWearableItems(inv, folderId)
    val descendantDigit = rlvaWornStateDigit(inv, descendantItems, wornItemIds)
    return "$directDigit$descendantDigit"
}

/**
 * Resolve `@findfolder:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
 * Excludes dot-folders and all folders beneath dot-folders. Returns relative path under `#RLV` or `""`.
 */
internal fun rlvaFindSharedFolderPath(inv: InventoryState, criteria: String): String = rlvaFindSharedFolderPaths(inv, criteria).firstOrNull().orEmpty()

/**
 * Resolve `@findfolders:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
 * Excludes `.`-prefixed and `~`-prefixed folders and follows `AT_LINK_FOLDER` symlinks safely.
 * Returns all matching relative paths under `#RLV`.
 */
internal fun rlvaFindSharedFolderPaths(inv: InventoryState, criteria: String): List<String> = inv.rlvSharedFolderIndex.findFolderPaths(criteria)

/**
 * Find all visible (non-dot, non-tilde) `#RLV` relative folder paths containing any item or
 * `AT_LINK` whose ID or link target matches [itemIds], including `AT_LINK_FOLDER` targets.
 */
internal fun rlvaFindSharedFolderPathsForItemIds(inv: InventoryState, itemIds: Collection<UUID>): List<String> = inv.rlvSharedFolderIndex.pathsForItemIds(inv, itemIds)

/**
 * Collect wearable/attachable items from `#RLV/<subPath>` (and visible non-dot descendants when [recursive] is true),
 * paired with their relative `#RLV` folder path so per-folder lock rules can be evaluated.
 * When [skipNostripDescendants] is true, `+`-prefixed descendant folders are preserved during recursive detach.
 */
internal fun rlvaCollectSharedFolderItems(
    inv: InventoryState,
    subPath: String,
    recursive: Boolean,
    skipNostripDescendants: Boolean = false,
): List<Pair<String, InventoryItem>> {
    val target = rlvaResolveSharedFolder(inv, subPath) ?: return emptyList()
    val basePath = subPath.trim().trim('/').lowercase()
    val out = ArrayList<Pair<String, InventoryItem>>()
    val visited = HashSet<UUID>()
    val queue = ArrayDeque<Pair<InventoryFolder, String>>()
    queue.addLast(target to basePath)
    while (queue.isNotEmpty()) {
        val (folder, relPath) = queue.removeFirst()
        if (!visited.add(folder.id)) continue
        for (item in rlvaWearableOrAttachableItems(inv, folder.id)) {
            out += relPath to item
        }
        if (recursive) {
            for (child in rlvaVisibleSharedSubfolders(inv, folder.id)) {
                if (skipNostripDescendants && child.name.trimStart().startsWith("+")) continue
                val nextPath = if (relPath.isEmpty()) child.name.lowercase() else "$relPath/${child.name.lowercase()}"
                queue.addLast(child to nextPath)
            }
        }
    }
    return out
}

private fun rlvaWearableOrAttachableItems(inv: InventoryState, folderId: UUID): List<InventoryItem> = inv.items[folderId].orEmpty().filter { item ->
    val eff = inv.effectiveAssetType(item)
    eff == 5 || eff == 13 || eff == 6 || eff == 49
}

private fun rlvaCollectDescendantWearableItems(inv: InventoryState, folderId: UUID): List<InventoryItem> {
    val out = ArrayList<InventoryItem>()
    val visited = HashSet<UUID>()
    val _ = visited.add(folderId)
    val queue = ArrayDeque<InventoryFolder>()
    for (child in rlvaVisibleSharedSubfolders(inv, folderId)) {
        queue.addLast(child)
    }
    while (queue.isNotEmpty()) {
        val folder = queue.removeFirst()
        if (!visited.add(folder.id)) continue
        out += rlvaWearableOrAttachableItems(inv, folder.id)
        for (child in rlvaVisibleSharedSubfolders(inv, folder.id)) {
            queue.addLast(child)
        }
    }
    return out
}

internal fun rlvaFolderPathPrefixes(folderPath: String): List<String> {
    val segments = folderPath.trim().trim('/').lowercase().split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return emptyList()
    val out = ArrayList<String>(segments.size)
    var acc = ""
    for (seg in segments) {
        acc = if (acc.isEmpty()) seg else "$acc/$seg"
        out += acc
    }
    return out
}

internal fun rlvaCanAttachSharedFolder(
    store: RlvaRestrictionStore,
    folderPath: String,
    origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
): Boolean {
    val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
    if (
        (enforceManualSharedLocks && store.hasRestriction("sharedwear", "")) ||
        store.hasRestriction("attach", "") ||
        store.hasRestriction("attachover", "") ||
        store.hasRestriction("attachall", "") ||
        store.hasRestriction("attachallover", "")
    ) {
        return false
    }
    val prefixes = rlvaFolderPathPrefixes(folderPath)
    if (prefixes.isNotEmpty()) {
        val exact = prefixes.last()
        if (store.hasRestrictionExact("attach", exact) || store.hasRestrictionExact("attachover", exact)) {
            return false
        }
        for (prefix in prefixes) {
            if (
                store.hasRestrictionExact("attachall", prefix) ||
                store.hasRestrictionExact("attachallover", prefix) ||
                (enforceManualSharedLocks && store.hasRestrictionExact("sharedwear", prefix))
            ) {
                return false
            }
        }
    }
    return true
}

internal fun rlvaCanDetachSharedFolderExcluding(
    store: RlvaRestrictionStore,
    folderPath: String,
    excludedObjectIds: Set<UUID>,
    origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
): Boolean {
    val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
    if (
        (enforceManualSharedLocks && store.hasRestrictionKeyExcluding("sharedunwear", excludedObjectIds)) ||
        store.hasRestrictionKeyExcluding("detachall", excludedObjectIds)
    ) {
        return false
    }
    val prefixes = rlvaFolderPathPrefixes(folderPath)
    if (prefixes.isNotEmpty()) {
        val exact = prefixes.last()
        if (store.hasRestrictionKeyExcluding("detach:$exact", excludedObjectIds)) {
            return false
        }
        for (prefix in prefixes) {
            if (
                store.hasRestrictionKeyExcluding("detachall:$prefix", excludedObjectIds) ||
                (enforceManualSharedLocks && store.hasRestrictionKeyExcluding("sharedunwear:$prefix", excludedObjectIds))
            ) {
                return false
            }
        }
    }
    return true
}

internal fun rlvaHasAnySharedFolderLock(store: RlvaRestrictionStore): Boolean {
    if (store.isRestrictionsEmpty()) return false
    if (
        !rlvaCanAttachSharedFolder(store, "", RlvaMutationOrigin.USER) ||
        !rlvaCanDetachSharedFolderExcluding(store, "", emptySet(), RlvaMutationOrigin.USER)
    ) {
        return true
    }
    var found = false
    store.forEachRestrictionKey { key ->
        if (found) return@forEachRestrictionKey
        val sepIdx = key.indexOf(':')
        if (sepIdx <= 0) return@forEachRestrictionKey
        val beh = key.substring(0, sepIdx)
        val opt = key.substring(sepIdx + 1)
        if (opt.isEmpty()) return@forEachRestrictionKey
        when (beh) {
            "attachover", "attachall", "attachallover", "detachall", "sharedwear", "sharedunwear" -> {
                found = true
            }

            "attach", "detach" -> {
                if (!WornAttachmentTracker.isKnownPointName(opt)) {
                    found = true
                }
            }
        }
    }
    return found
}
