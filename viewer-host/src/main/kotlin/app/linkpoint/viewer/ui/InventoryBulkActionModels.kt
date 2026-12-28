package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import java.util.UUID

/**
 * Partition of selected restore-to-world items into safe copyable items and Second Life
 * no-copy items requiring the safety guard dialog.
 */
data class RestoreToWorldPartition(
    val copyableItems: List<InventoryItem>,
    val guardedNoCopyItems: List<InventoryItem>,
) {
    val hasGuardedNoCopy: Boolean get() = guardedNoCopyItems.isNotEmpty()
    val hasCopyable: Boolean get() = copyableItems.isNotEmpty()
}

/**
 * Asset-type filter categories for bulk permissions editing, matching Firestorm's
 * `LLFloaterBulkPermission` (11 categories + "All" when none are selected).
 */
enum class BulkPermissionAssetCategory(
    @param:StringRes val labelResId: Int,
    val assetTypes: Set<Int>,
) {
    ANIMATIONS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_ANIMATIONS), setOf(InventoryActionLogic.ASSET_ANIMATION)),
    BODY_PARTS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_BODY_PARTS), setOf(InventoryActionLogic.ASSET_BODY_PART)),
    CLOTHING(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_CLOTHING), setOf(InventoryActionLogic.ASSET_CLOTHING)),
    GESTURES(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_GESTURES), setOf(InventoryActionLogic.ASSET_GESTURE)),
    NOTECARDS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_NOTECARDS), setOf(InventoryActionLogic.ASSET_NOTECARD)),
    OBJECTS(
        ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_OBJECTS),
        setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH),
    ),
    SCRIPTS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SCRIPTS), setOf(InventoryActionLogic.ASSET_SCRIPT)),
    SOUNDS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SOUNDS), setOf(InventoryActionLogic.ASSET_SOUND)),
    TEXTURES(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_TEXTURES), setOf(InventoryActionLogic.ASSET_TEXTURE)),
    SETTINGS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_SETTINGS), setOf(InventoryActionLogic.ASSET_SETTINGS)),
    MATERIALS(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_BULK_PERMISSIONS_ASSET_MATERIALS), setOf(InventoryActionLogic.ASSET_MATERIAL)),
}

/**
 * Resolved editable items and read-only skip counts for a bulk permissions selection,
 * recursively traversing eligible selected folders.
 */
data class BulkPermissionsResolution(
    val selectedFolderCount: Int = 0,
    val eligibleFolderIds: List<UUID> = emptyList(),
    val editableItems: List<InventoryItem> = emptyList(),
    val skippedReadOnlyCount: Int = 0,
    val hasUnloadedSubtree: Boolean = false,
)
