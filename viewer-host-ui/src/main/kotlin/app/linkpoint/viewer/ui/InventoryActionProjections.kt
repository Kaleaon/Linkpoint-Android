package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Projects loaded inventory items matching [assetType] from [state], optionally excluding
 * Trash items/targets and Library items/targets, deduplicated by [InventoryItem.id] and
 * sorted by locale collation.
 */
fun InventoryActionLogic.projectItemsByAssetType(
    state: InventoryState,
    assetType: Int,
    excludeTrash: Boolean = false,
    excludeLibrary: Boolean = false,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> {
    if (state.items.isEmpty()) return emptyList()
    val trashId = if (excludeTrash) state.trashFolderId() else null
    val seen = HashSet<UUID>()
    val matches = ArrayList<InventoryItem>()
    for ((folderId, folderItems) in state.items) {
        if (excludeLibrary && state.isLibraryFolder(folderId)) continue
        if (excludeTrash && ((trashId != null && folderId == trashId) || state.isFolderInTrash(folderId))) continue
        for (item in folderItems) {
            if (item.assetType != assetType) continue
            val resolved = state.resolveItem(item)
            if (excludeTrash && state.isItemOrTargetInTrash(item, resolved)) continue
            if (excludeLibrary && (state.isLibraryItem(item) || state.isLibraryItem(resolved))) continue
            if (seen.add(item.id)) {
                val _ = matches.add(item)
            }
        }
    }
    if (matches.size > 1) {
        matches.sortWith(itemNameComparator(locale = locale))
    }
    return matches
}

/** Runs the [InventoryState]-aware [projectItemsByAssetType] off the main thread on [dispatcher]. */
suspend fun InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
    state: InventoryState,
    assetType: Int,
    excludeTrash: Boolean = false,
    excludeLibrary: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> = withContext(dispatcher) {
    projectItemsByAssetType(
        state = state,
        assetType = assetType,
        excludeTrash = excludeTrash,
        excludeLibrary = excludeLibrary,
        locale = locale,
    )
}
