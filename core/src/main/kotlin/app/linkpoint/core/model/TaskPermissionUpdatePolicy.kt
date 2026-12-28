package app.linkpoint.core.model

import java.util.UUID

/**
 * Permission metadata has stricter requirements than editing/running an existing script.
 * Never synthesize ownership, provenance or masks for an UpdateTaskInventory mutation.
 */
internal object TaskPermissionUpdatePolicy {
    private val zeroId = UUID(0L, 0L)
    private const val MCT = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS

    fun canEdit(
        inspectInfo: ObjectInspectInfo?,
        item: TaskInventoryItem,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean = agentId != null && agentId != zeroId &&
        inspectInfo != null && inspectInfo.ownerMask != 0L &&
        (inspectInfo.ownerId?.let { it != zeroId } == true || inspectInfo.groupId?.let { it != zeroId } == true) &&
        !item.groupOwned && item.ownerId == agentId &&
        item.creatorId?.let { it != zeroId } == true &&
        item.assetId?.let { it != zeroId } == true &&
        item.itemId != zeroId && item.parentId != zeroId &&
        item.ownerMask != 0L && item.baseMask != 0L &&
        ObjectPermissionsLogic.canModifyTaskItem(inspectInfo, item, agentId, activeGroupId)

    /** Reject inconsistent or impossible requests instead of modifying a partial preset. */
    fun exactNextOwnerMask(item: TaskInventoryItem, requestedMask: Long): Long? {
        val allowed = item.ownerMask and item.baseMask
        if (allowed == 0L) return null
        val preserved = item.nextOwnerMask and MCT.inv()
        val requestedMct = requestedMask and MCT
        if ((requestedMask and MCT.inv()) != preserved) return null
        if ((preserved and allowed) != preserved) return null
        val sanitized = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = allowed,
            desiredNextOwnerMask = preserved or requestedMct,
            assetType = item.assetType,
        )
        return sanitized.takeIf { it == (preserved or requestedMct) }
    }

    /** Require current local handle, exact loaded snapshot and one unambiguous matching item. */
    fun currentItem(
        actualObjectId: UUID?,
        expectedObjectId: UUID,
        inventoryState: TaskInventoryLoadState?,
        requestedItem: TaskInventoryItem,
    ): TaskInventoryItem? {
        if (actualObjectId != expectedObjectId || expectedObjectId == zeroId) return null
        val loaded = inventoryState as? TaskInventoryLoadState.Loaded ?: return null
        return loaded.items.singleOrNull { it.itemId == requestedItem.itemId }
            ?.takeIf { it == requestedItem }
    }
}
