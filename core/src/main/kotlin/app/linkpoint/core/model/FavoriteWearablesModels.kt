package app.linkpoint.core.model

import java.util.UUID

/**
 * A single bookmarked wearable or attachment link stored under `#Firestorm/#Wearable Favorites`
 * (or one of its direct subfolders).
 */
data class FavoriteWearableEntry(
    val linkItem: InventoryItem,
    val resolvedItem: InventoryItem?,
    val targetItemId: UUID,
    val folderId: UUID,
    val folderName: String,
    val isBroken: Boolean,
    val effectiveAssetType: Int,
    val displayName: String,
    val creationDate: Int,
) {
    /** True when [effectiveAssetType] is an attachable object (`6`) or mesh (`49`). */
    val isAttachment: Boolean
        get() = InventoryState.isAttachableAssetType(effectiveAssetType)
}

/**
 * Scoped inventory projection for the Favorite Wearables tab and Inventory action sheet,
 * backed by `#Firestorm/#Wearable Favorites` inventory links.
 */
data class FavoriteWearablesSnapshot(
    val firestormFolderId: UUID? = null,
    val rootFolderId: UUID? = null,
    val subfolders: List<InventoryFolder> = emptyList(),
    val entries: List<FavoriteWearableEntry> = emptyList(),
    val favoriteTargetIds: Set<UUID> = emptySet(),
    val loadedFolderIds: Set<UUID> = emptySet(),
)
