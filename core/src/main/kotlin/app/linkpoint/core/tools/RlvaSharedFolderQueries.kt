package app.linkpoint.core.tools

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RlvSharedFolderIndex
import java.util.UUID

internal fun rlvaVisibleSharedSubfolders(inv: InventoryState, folderId: UUID): List<InventoryFolder> = RlvSharedFolderIndex.visibleChildren(inv, folderId).map { entry ->
    if (entry.isLink && entry.folder.name != entry.name) {
        entry.folder.copy(name = entry.name)
    } else {
        entry.folder
    }
}

internal fun rlvaQuerySharedFolderReply(
    inv: InventoryState,
    subPath: String,
    includeWornState: Boolean,
    wornItemIds: Set<UUID>,
): String {
    val target = inv.rlvSharedFolderIndex.resolveFolder(subPath) ?: return ""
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

internal fun rlvaCollectSharedFolderItems(
    inv: InventoryState,
    subPath: String,
    recursive: Boolean,
    skipNostripDescendants: Boolean = false,
): List<Pair<String, InventoryItem>> {
    val target = inv.rlvSharedFolderIndex.resolveFolder(subPath) ?: return emptyList()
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
