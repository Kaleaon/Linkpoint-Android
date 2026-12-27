package app.linkpoint.core.model

/**
 * Scope for a bulk task inventory permission update in Build Studio.
 */
enum class BulkContentPermissionScope {
    SELECTED_PRIM,
    ENTIRE_LINKSET,
}

/**
 * The 11 Firestorm Adjust Content Permissions asset-type filters (`llfloaterbulkpermission.cpp`)
 * mapped to their Second Life `LLAssetType` wire codes.
 */
enum class BulkContentAssetType(
    val assetTypeCode: Int,
) {
    SCRIPT(10),
    NOTECARD(7),
    TEXTURE(0),
    OBJECT(6),
    ANIMATION(20),
    SOUND(1),
    LANDMARK(3),
    CLOTHING(5),
    BODY_PART(13),
    GESTURE(21),
    SETTINGS(ObjectPermissionsLogic.ASSET_TYPE_SETTINGS),
    ;

    companion object {
        val ALL_CODES: Set<Int> = entries.mapTo(LinkedHashSet()) { it.assetTypeCode }
    }
}

/**
 * Live progress snapshot emitted while [app.linkpoint.core.ViewerSession.bulkUpdateTaskInventoryPermissions]
 * traverses prims, fetches stale inventories, and dispatches reliable `UpdateTaskInventory` packets.
 */
data class BulkContentPermissionsProgress(
    val processedPrims: Int,
    val totalPrims: Int,
    val processedItems: Int,
    val totalMatchingItems: Int,
    val updatedItems: Int,
    val skippedItems: Int,
    val failedItems: Int,
    val fetchingInventories: Boolean = false,
)

/**
 * Final outcome of a bulk task inventory permissions batch run.
 */
data class BulkContentPermissionsResult(
    val traversedPrims: Int,
    val skippedPrims: Int,
    val updatedItems: Int,
    val skippedItems: Int,
    val failedItems: Int,
    val cancelled: Boolean = false,
)
