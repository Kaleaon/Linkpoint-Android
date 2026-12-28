package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import java.util.UUID

data class InventoryClipboardItem(
    val itemId: UUID,
    val assetType: Int,
    val invType: Int,
    val name: String,
    val description: String,
    val canOwnerCopy: Boolean,
    val assetId: UUID? = null,
    val gridCacheKey: String? = null,
    val agentId: UUID? = null,
) {
    val isLink: Boolean
        get() = assetType == InventoryActionLogic.ASSET_LINK ||
            assetType == InventoryActionLogic.ASSET_LINK_FOLDER

    /**
     * Duplication via a copy request is allowed only when the owner has
     * copy permission and the copied entry is not an inventory link.
     */
    val canPasteCopy: Boolean
        get() = canOwnerCopy && !isLink

    companion object {
        fun from(
            item: InventoryItem,
            gridCacheKey: String? = null,
            agentId: UUID? = null,
        ): InventoryClipboardItem = InventoryClipboardItem(
            itemId = item.id,
            assetType = item.assetType,
            invType = item.invType,
            name = item.name,
            description = item.description,
            canOwnerCopy = item.canOwnerCopy,
            assetId = item.assetId,
            gridCacheKey = gridCacheKey,
            agentId = agentId,
        )
    }
}
