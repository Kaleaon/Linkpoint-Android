package app.linkpoint.core.inventory

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate

/**
 * Pre-flight mutation gate evaluated by [InventoryRepository] before dispatching any AISv3 or UDP
 * inventory write. Implementations throw [app.linkpoint.core.model.InventoryGuardException] when
 * an active restriction (such as an RLVa `#RLV` folder lock) blocks the target mutation.
 */
interface InventoryMutationGate {
    fun requirePurgeFolderAllowed(folderId: String) {}

    fun requireDeleteFolderAllowed(folderId: String) {}

    fun requireRenameFolderAllowed(folderId: String) {}

    fun requireUpdateCategoryThumbnailAllowed(folderId: String) {}

    fun requireMoveFolderAllowed(folderId: String, targetFolderId: String) {}

    fun requireCreateFolderAllowed(parentId: String) {}

    fun requireDestinationAllowed(targetFolderId: String) {}

    fun requireRenameItemAllowed(itemId: String, currentFolderId: String) {}

    fun requireUpdateItemThumbnailAllowed(itemId: String) {}

    fun requireUpdateItemPropertiesAllowed(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ) {}

    fun requireUpdateItemsPropertiesAllowed(
        updates: List<Pair<InventoryItem, InventoryItemPropertiesUpdate>>,
    ) {
        for ((updatedItem, update) in updates) {
            requireUpdateItemPropertiesAllowed(updatedItem, update)
        }
    }

    fun requireMoveItemAllowed(
        itemId: String,
        sourceParentFolderId: String?,
        targetFolderId: String,
    ) {}

    fun requireCopyItemAllowed(itemId: String, targetFolderId: String) {}

    fun requireDeleteItemAllowed(itemId: String, parentFolderId: String?) {}

    fun requireDeleteItemsAllowed(itemIds: List<String>, parentFolderId: String?) {
        for (itemId in itemIds) {
            requireDeleteItemAllowed(itemId, parentFolderId)
        }
    }

    fun requireCreateLinkAllowed(folderId: String, targetId: String) {}

    fun requireCreateLinksAllowed(folderId: String, links: List<AisLinkRequest>) {
        for (link in links) {
            requireCreateLinkAllowed(folderId, link.targetId)
        }
    }

    /** No-op gate used in unguarded/standalone contexts. */
    data object AllowAll : InventoryMutationGate
}
