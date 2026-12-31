package app.linkpoint.viewer.ui

import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.annotation.StringRes
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.host.ViewerHostBridge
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
    ANIMATIONS(ViewerHostR.string.inventory_bulk_permissions_asset_animations, setOf(InventoryActionLogic.ASSET_ANIMATION)),
    BODY_PARTS(ViewerHostR.string.inventory_bulk_permissions_asset_body_parts, setOf(InventoryActionLogic.ASSET_BODY_PART)),
    CLOTHING(ViewerHostR.string.inventory_bulk_permissions_asset_clothing, setOf(InventoryActionLogic.ASSET_CLOTHING)),
    GESTURES(ViewerHostR.string.inventory_bulk_permissions_asset_gestures, setOf(InventoryActionLogic.ASSET_GESTURE)),
    NOTECARDS(ViewerHostR.string.inventory_bulk_permissions_asset_notecards, setOf(InventoryActionLogic.ASSET_NOTECARD)),
    OBJECTS(
        ViewerHostR.string.inventory_bulk_permissions_asset_objects,
        setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_MESH),
    ),
    SCRIPTS(ViewerHostR.string.inventory_bulk_permissions_asset_scripts, setOf(InventoryActionLogic.ASSET_SCRIPT)),
    SOUNDS(ViewerHostR.string.inventory_bulk_permissions_asset_sounds, setOf(InventoryActionLogic.ASSET_SOUND)),
    TEXTURES(ViewerHostR.string.inventory_bulk_permissions_asset_textures, setOf(InventoryActionLogic.ASSET_TEXTURE)),
    SETTINGS(ViewerHostR.string.inventory_bulk_permissions_asset_settings, setOf(InventoryActionLogic.ASSET_SETTINGS)),
    MATERIALS(ViewerHostR.string.inventory_bulk_permissions_asset_materials, setOf(InventoryActionLogic.ASSET_MATERIAL)),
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
