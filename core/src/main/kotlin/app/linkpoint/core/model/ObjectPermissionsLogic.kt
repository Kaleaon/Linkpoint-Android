package app.linkpoint.core.model

import app.linkpoint.core.net.GridPlatform
import java.util.UUID

/**
 * Pure JVM Second Life object permission constants and mask sanitization rules,
 * matching `llpermissionsflags.h` and `llpanelpermissions.cpp`.
 */
object ObjectPermissionsLogic {
    private val ZERO_UUID = UUID(0L, 0L)

    // Permission bitmasks (U32)
    const val PERM_EXPORT: Long = 0x00000800L
    const val PERM_TRANSFER: Long = 0x00002000L
    const val PERM_MODIFY: Long = 0x00004000L
    const val PERM_COPY: Long = 0x00008000L
    const val PERM_MOVE: Long = 0x00080000L
    const val PERM_ALL: Long = 0x7FFFFFFFL
    const val PERM_FULL_MOD_COPY_TRANS: Long = PERM_MODIFY or PERM_COPY or PERM_TRANSFER

    // Owner lock bitmask (revoked on lock, restored on unlock subject to baseMask)
    const val LOCK_MASK: Long = PERM_MOVE or PERM_MODIFY

    // ObjectPermissions message Field values (U8)
    const val FIELD_BASE: Int = 0x01
    const val FIELD_OWNER: Int = 0x02
    const val FIELD_GROUP: Int = 0x04
    const val FIELD_EVERYONE: Int = 0x08
    const val FIELD_NEXT_OWNER: Int = 0x10

    // Standard Group Share mask in Second Life (Move + Modify + Copy)
    const val GROUP_SHARE_MASK: Long = PERM_MOVE or PERM_MODIFY or PERM_COPY

    // Second Life LLAssetType::AT_SETTINGS (EEP environment settings)
    const val ASSET_TYPE_SETTINGS: Int = 56

    /** Eligibility outcome for deeding an in-world object to its assigned group. */
    enum class DeedEligibility {
        ELIGIBLE,
        NO_GROUP_ASSIGNED,
        ALREADY_GROUP_OWNED,
        MISSING_GROUP_DEED_POWER,
        NOT_SHARED_WITH_GROUP,
        NO_TRANSFER_PERMISSION,
    }

    /**
     * Derive whether an object is locked from its [ownerMask].
     * When [ownerMask] is 0 (properties not yet loaded), returns `false`.
     */
    fun isObjectLocked(ownerMask: Long): Boolean = ownerMask != 0L && (ownerMask and PERM_MOVE) == 0L

    /**
     * Compute the target [FIELD_OWNER] permission mask when locking or unlocking an object.
     * Locking clears [PERM_MOVE] and [PERM_MODIFY]; unlocking restores [PERM_MOVE] and
     * restores [PERM_MODIFY] when permitted by [baseMask] (or when [baseMask] is unknown/0).
     */
    fun computeLockOwnerMask(
        ownerMask: Long,
        baseMask: Long,
        locked: Boolean,
    ): Long {
        val current = if (ownerMask == 0L) PERM_ALL else ownerMask
        if (locked) {
            return current and LOCK_MASK.inv()
        }
        val restoreBits = if (baseMask != 0L) {
            PERM_MOVE or (baseMask and PERM_MODIFY)
        } else {
            LOCK_MASK
        }
        return current or restoreBits
    }

    /** True when the object has any standard group-share bit set in [groupMask]. */
    fun isSharedWithGroup(groupMask: Long): Boolean = (groupMask and GROUP_SHARE_MASK) != 0L

    /**
     * True when an object or task inventory item is group-owned: [groupId] is non-null and
     * non-zero while [ownerId] is null, [ZERO_UUID], or equal to [groupId].
     */
    internal fun isGroupOwned(ownerId: UUID?, groupId: UUID?): Boolean {
        val effectiveGroupId = groupId?.takeIf { it != ZERO_UUID } ?: return false
        val effectiveOwnerId = ownerId?.takeIf { it != ZERO_UUID }
        return effectiveOwnerId == null || effectiveOwnerId == effectiveGroupId
    }

    private fun hasAnyPermissionMask(info: ObjectPropertiesInfo): Boolean = info.ownerMask != 0L ||
        info.baseMask != 0L ||
        info.groupMask != 0L ||
        info.everyoneMask != 0L

    /**
     * True when [inspectInfo] represents a group-owned object (non-zero [ObjectInspectInfo.groupId]
     * with a null, zero, or group-matching [ObjectInspectInfo.ownerId]).
     */
    fun isGroupOwned(inspectInfo: ObjectInspectInfo?): Boolean = inspectInfo != null && isGroupOwned(inspectInfo.ownerId, inspectInfo.groupId)

    /**
     * Evaluate whether the resident can deed the object described by [inspectInfo] to its assigned
     * group using their active [groups] memberships and powers (`GP_OBJECT_DEED`).
     */
    fun evaluateDeedEligibility(
        inspectInfo: ObjectInspectInfo?,
        groups: List<GroupInfo>,
    ): DeedEligibility {
        val groupId = inspectInfo?.groupId?.takeIf { it != ZERO_UUID }
            ?: return DeedEligibility.NO_GROUP_ASSIGNED
        if (isGroupOwned(inspectInfo)) {
            return DeedEligibility.ALREADY_GROUP_OWNED
        }
        val assignedGroup = groups.firstOrNull { it.id == groupId }
        if (assignedGroup == null || !assignedGroup.canDeedObjectsToGroup) {
            return DeedEligibility.MISSING_GROUP_DEED_POWER
        }
        val effectiveOwner = if (inspectInfo.ownerMask == 0L) PERM_ALL else inspectInfo.ownerMask
        if ((effectiveOwner and PERM_TRANSFER) == 0L) {
            return DeedEligibility.NO_TRANSFER_PERMISSION
        }
        if (!isSharedWithGroup(inspectInfo.groupMask)) {
            return DeedEligibility.NOT_SHARED_WITH_GROUP
        }
        return DeedEligibility.ELIGIBLE
    }

    /** Convenience check returning `true` only when [evaluateDeedEligibility] is [DeedEligibility.ELIGIBLE]. */
    fun canDeedObjectToGroup(
        inspectInfo: ObjectInspectInfo?,
        groups: List<GroupInfo>,
    ): Boolean = evaluateDeedEligibility(inspectInfo, groups) == DeedEligibility.ELIGIBLE

    /**
     * Enforce Second Life Next Owner permission rules:
     * 1. Next Owner cannot grant any permission bit missing from [ownerMask].
     * 2. For `AT_SETTINGS` items ([assetType] == [ASSET_TYPE_SETTINGS]), [PERM_COPY] is always
     *    enforced whenever the owner holds [PERM_COPY], matching Firestorm `llfloaterbulkpermission.cpp`.
     * 3. Next Owner must keep either Copy ([PERM_COPY]) or Transfer ([PERM_TRANSFER]) enabled.
     *    If the resident turns off one while the other is off, the complementary bit is enabled
     *    (when allowed by [ownerMask]), matching `LLPanelPermissions::onCommitPerm`.
     */
    fun sanitizeNextOwnerMask(
        ownerMask: Long,
        desiredNextOwnerMask: Long,
        toggledBit: Long? = null,
        assetType: Int? = null,
    ): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        var sanitized = desiredNextOwnerMask and allowedOwner

        if (assetType == ASSET_TYPE_SETTINGS && (allowedOwner and PERM_COPY) != 0L) {
            sanitized = sanitized or PERM_COPY
        }

        val hasCopy = (sanitized and PERM_COPY) != 0L
        val hasTransfer = (sanitized and PERM_TRANSFER) != 0L
        if (!hasCopy && !hasTransfer) {
            val ownerCanCopy = (allowedOwner and PERM_COPY) != 0L
            val ownerCanTransfer = (allowedOwner and PERM_TRANSFER) != 0L
            when (toggledBit) {
                PERM_COPY -> {
                    if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    } else if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    }
                }

                PERM_TRANSFER -> {
                    if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    } else if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    }
                }

                else -> {
                    if (ownerCanTransfer) {
                        sanitized = sanitized or PERM_TRANSFER
                    } else if (ownerCanCopy) {
                        sanitized = sanitized or PERM_COPY
                    }
                }
            }
        }
        return sanitized
    }

    /**
     * Compute a sanitized Group mask (cannot grant bits missing from [ownerMask] for Modify/Copy).
     */
    fun sanitizeGroupMask(ownerMask: Long, shareWithGroup: Boolean): Long {
        if (!shareWithGroup) return 0L
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        return GROUP_SHARE_MASK and (allowedOwner or PERM_MOVE)
    }

    /**
     * Compute a sanitized task-inventory Group mask, strictly clamping every bit to [ownerMask]
     * so no permission bit missing from the item's owner mask is ever granted.
     */
    fun sanitizeTaskItemGroupMask(ownerMask: Long, shareWithGroup: Boolean): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        return sanitizeGroupMask(ownerMask, shareWithGroup) and allowedOwner
    }

    /**
     * Sanitize an explicit desired Group mask for a task inventory item against [ownerMask].
     */
    fun sanitizeTaskItemGroupMask(ownerMask: Long, desiredGroupMask: Long): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        return (desiredGroupMask and GROUP_SHARE_MASK) and allowedOwner
    }

    /**
     * Compute a sanitized Everyone mask (Everyone Copy requires owner Copy).
     */
    fun sanitizeEveryoneMask(
        ownerMask: Long,
        allowCopy: Boolean,
        allowMove: Boolean,
    ): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        var mask = 0L
        if (allowCopy && (allowedOwner and PERM_COPY) != 0L) mask = mask or PERM_COPY
        if (allowMove) mask = mask or PERM_MOVE
        return mask
    }

    /**
     * Compute a sanitized task-inventory Everyone mask, strictly clamping every bit to [ownerMask].
     */
    fun sanitizeTaskItemEveryoneMask(
        ownerMask: Long,
        allowCopy: Boolean,
        allowMove: Boolean = false,
    ): Long {
        val allowedOwner = if (ownerMask == 0L) PERM_ALL else ownerMask
        return sanitizeEveryoneMask(ownerMask, allowCopy = allowCopy, allowMove = allowMove) and allowedOwner
    }

    /**
     * Sanitize an explicit desired Everyone mask for a task inventory item against [ownerMask].
     */
    fun sanitizeTaskItemEveryoneMask(ownerMask: Long, desiredEveryoneMask: Long): Long = sanitizeTaskItemEveryoneMask(
        ownerMask = ownerMask,
        allowCopy = (desiredEveryoneMask and PERM_COPY) != 0L,
        allowMove = (desiredEveryoneMask and PERM_MOVE) != 0L,
    )

    /**
     * Determines whether the current resident has modify permission for the selected object.
     * When [inspectInfo] is absent or carries no masks yet (`ObjectPropertiesFamily`), returns
     * `true` so edits remain available while the simulator stays authoritative.
     */
    fun canModifyObject(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean {
        if (inspectInfo == null) return true
        if (!hasAnyPermissionMask(inspectInfo)) return true
        val effectiveOwnerId = inspectInfo.ownerId?.takeIf { it != ZERO_UUID }
        val effectiveGroupId = inspectInfo.groupId?.takeIf { it != ZERO_UUID }
        if (isGroupOwned(effectiveOwnerId, effectiveGroupId)) {
            if ((inspectInfo.everyoneMask and PERM_MODIFY) != 0L) {
                return true
            }
            return effectiveGroupId == activeGroupId && (inspectInfo.ownerMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == null || agentId == null) {
            return (inspectInfo.ownerMask and PERM_MODIFY) != 0L ||
                (inspectInfo.everyoneMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == agentId) {
            return (inspectInfo.ownerMask and PERM_MODIFY) != 0L
        }
        if ((inspectInfo.everyoneMask and PERM_MODIFY) != 0L) {
            return true
        }
        if (effectiveGroupId != null &&
            effectiveGroupId == activeGroupId &&
            (inspectInfo.groupMask and PERM_MODIFY) != 0L
        ) {
            return true
        }
        return false
    }

    /**
     * Determines whether the current resident can control (run, stop, reset) scripts inside
     * the selected object. In Second Life, script execution control requires modify permission
     * on the containing prim, even for owned no-modify scripts.
     */
    fun canControlTaskScripts(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean = canModifyObject(inspectInfo, agentId, activeGroupId)

    /**
     * Determines whether the current resident can modify a task inventory item's contents
     * (such as editing and saving an LSL script). Requires both modify permission on the
     * containing prim ([canModifyObject]) and matching resident, active group, or everyone
     * [PERM_MODIFY] bits on [item].
     */
    fun canModifyTaskItem(
        inspectInfo: ObjectPropertiesInfo?,
        item: TaskInventoryItem,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean {
        if (!canModifyObject(inspectInfo, agentId, activeGroupId)) {
            return false
        }
        val effectiveOwnerId = item.ownerId?.takeIf { it != ZERO_UUID }
            ?: inspectInfo?.ownerId?.takeIf { it != ZERO_UUID }
        val effectiveGroupId = item.groupId?.takeIf { it != ZERO_UUID }
            ?: inspectInfo?.groupId?.takeIf { it != ZERO_UUID }
        if (isGroupOwned(effectiveOwnerId, effectiveGroupId)) {
            if ((item.everyoneMask and PERM_MODIFY) != 0L) {
                return true
            }
            return effectiveGroupId == activeGroupId && (item.ownerMask and PERM_MODIFY) != 0L
        }
        if (agentId == null) {
            return (item.ownerMask and PERM_MODIFY) != 0L ||
                (item.everyoneMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == agentId) {
            return (item.ownerMask and PERM_MODIFY) != 0L
        }
        if (effectiveOwnerId == null && effectiveGroupId == null) {
            return (item.ownerMask and PERM_MODIFY) != 0L
        }
        if ((item.everyoneMask and PERM_MODIFY) != 0L) {
            return true
        }
        if (effectiveGroupId != null &&
            effectiveGroupId == activeGroupId &&
            (item.groupMask and PERM_MODIFY) != 0L
        ) {
            return true
        }
        return false
    }

    /** Classification of an in-world drop target's ownership for task inventory drops. */
    enum class TaskDropTargetOwnership {
        SELF_OWNED,
        GROUP_OWNED,
        THIRD_PARTY,
        METADATA_PENDING,
    }

    /** Resolved ownership classification and optional resident recipient UUID for a drop target. */
    data class TaskDropTargetInfo(
        val ownership: TaskDropTargetOwnership,
        val recipientOwnerId: UUID? = null,
    ) {
        /** No self-owned exemption until ownership is known; require `PERM_TRANSFER` meanwhile. */
        val requiresTransferPermission: Boolean
            get() = ownership != TaskDropTargetOwnership.SELF_OWNED

        /** Unknown ownership may transfer inventory; require a global RLVa share allowance. */
        val requiresRlvaShareCheck: Boolean
            get() = requiresTransferPermission
    }

    /** Eligibility outcome for dropping an inventory item into an in-world object's task inventory. */
    enum class TaskDropEligibility {
        ELIGIBLE,
        RLVA_REZ_RESTRICTED,
        RLVA_SHARE_RESTRICTED,
        NO_TRANSFER_PERMISSION,
    }

    /**
     * Classifies an in-world drop target as self-owned, group-owned, third-party, or
     * metadata-pending. Pending ownership does not establish a self-owned exemption.
     */
    fun classifyTaskDropTarget(
        objectProperties: ObjectPropertiesInfo?,
        objectOwnerId: UUID?,
        agentId: UUID?,
    ): TaskDropTargetInfo {
        if (objectProperties != null && isGroupOwned(objectProperties)) {
            return TaskDropTargetInfo(
                ownership = TaskDropTargetOwnership.GROUP_OWNED,
                recipientOwnerId = null,
            )
        }
        val resolvedOwnerId =
            objectProperties?.ownerId?.takeIf { it != ZERO_UUID }
                ?: objectOwnerId?.takeIf { it != ZERO_UUID }
        if (agentId == null || agentId == ZERO_UUID || resolvedOwnerId == null) {
            return TaskDropTargetInfo(
                ownership = TaskDropTargetOwnership.METADATA_PENDING,
                recipientOwnerId = null,
            )
        }
        if (resolvedOwnerId == agentId) {
            return TaskDropTargetInfo(
                ownership = TaskDropTargetOwnership.SELF_OWNED,
                recipientOwnerId = null,
            )
        }
        return TaskDropTargetInfo(
            ownership = TaskDropTargetOwnership.THIRD_PARTY,
            recipientOwnerId = resolvedOwnerId,
        )
    }

    /**
     * Evaluates target-level RLVa eligibility for dropping inventory into [target].
     * `@rez=n` blocks all drops; `@share=n` (without a matching per-resident exception) blocks
     * drops into group-owned, third-party, or ownership-pending targets.
     */
    fun evaluateTaskDropRlvaEligibility(
        target: TaskDropTargetInfo,
        rlvaAllowsRez: Boolean,
        rlvaAllowsShare: Boolean,
    ): TaskDropEligibility {
        if (!rlvaAllowsRez) {
            return TaskDropEligibility.RLVA_REZ_RESTRICTED
        }
        if (target.requiresRlvaShareCheck && !rlvaAllowsShare) {
            return TaskDropEligibility.RLVA_SHARE_RESTRICTED
        }
        return TaskDropEligibility.ELIGIBLE
    }

    /**
     * Evaluates full drop eligibility for adding an inventory item into [target], enforcing RLVa
     * `@rez` and `@share` rules as well as `PERM_TRANSFER` for any target not verified as self-owned.
     */
    fun evaluateTaskInventoryDropEligibility(
        target: TaskDropTargetInfo,
        canOwnerTransfer: Boolean,
        rlvaAllowsRez: Boolean,
        rlvaAllowsShare: Boolean,
    ): TaskDropEligibility {
        val rlvaResult = evaluateTaskDropRlvaEligibility(
            target = target,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsShare = rlvaAllowsShare,
        )
        if (rlvaResult != TaskDropEligibility.ELIGIBLE) {
            return rlvaResult
        }
        if (target.requiresTransferPermission && !canOwnerTransfer) {
            return TaskDropEligibility.NO_TRANSFER_PERMISSION
        }
        return TaskDropEligibility.ELIGIBLE
    }

    /** Eligibility outcome for copying or moving a single item from an in-world object's task inventory. */
    enum class TaskItemCopyEligibility {
        ELIGIBLE,
        ELIGIBLE_MOVE,
        NOT_OWNER,
        NO_COPY_PERMISSION,
    }

    /**
     * Aggregated eligibility result for bulk-unpacking / copying an in-world object's task
     * inventory into personal inventory.
     */
    data class BulkUnpackEligibility(
        val eligibleItems: List<TaskInventoryItem>,
        val skippedNotOwnerCount: Int,
        val skippedNoCopyCount: Int,
        val movableCount: Int = 0,
    ) {
        val hasEligibleItems: Boolean get() = eligibleItems.isNotEmpty()
    }

    /**
     * Determines whether the current resident satisfies object-level ownership/group-modify
     * requirements to unpack or copy task inventory from an in-world object.
     *
     * Matches [canModifyObject]'s fallback pattern: when [agentId] is null or neither
     * [objectProperties] nor [objectOwnerId] provides a known owner yet (initial property fetch),
     * returns `true` so owned objects are never blocked before metadata arrives.
     */
    fun canUnpackObject(
        objectProperties: ObjectPropertiesInfo?,
        objectOwnerId: UUID?,
        agentId: UUID?,
        activeGroupId: UUID? = null,
    ): Boolean {
        if (agentId == null) return true
        if (objectProperties != null && isGroupOwned(objectProperties)) {
            val effectiveGroupId = objectProperties.groupId?.takeIf { it != ZERO_UUID }
            val sameActiveGroup = effectiveGroupId != null && effectiveGroupId == activeGroupId
            val groupCanModify =
                !hasAnyPermissionMask(objectProperties) || (objectProperties.ownerMask and PERM_MODIFY) != 0L
            return sameActiveGroup && groupCanModify
        }
        val resolvedObjectOwner =
            objectProperties?.ownerId?.takeIf { it != ZERO_UUID }
                ?: objectOwnerId?.takeIf { it != ZERO_UUID }
        return resolvedObjectOwner == null || resolvedObjectOwner == agentId
    }

    /**
     * Evaluates whether the current resident may copy or move [item] out of an in-world object into
     * their personal inventory via `MoveTaskInventory`.
     *
     * Matches [canModifyObject]'s fallback pattern: when [objectProperties] is absent or carries
     * neither owner nor permission masks yet, object-level checks degrade gracefully and rely on
     * item-level checks plus delivery verification as the final source of truth.
     */
    fun evaluateTaskItemCopyEligibility(
        objectProperties: ObjectPropertiesInfo?,
        objectOwnerId: UUID?,
        item: TaskInventoryItem,
        agentId: UUID?,
        activeGroupId: UUID? = null,
    ): TaskItemCopyEligibility {
        val isGroupOwnedPrim = isGroupOwned(objectProperties)
        val effectiveGroupId = item.groupId?.takeIf { it != ZERO_UUID }
            ?: objectProperties?.groupId?.takeIf { it != ZERO_UUID }
        val isGroupOwnedItem =
            if (isGroupOwnedPrim) {
                isGroupOwned(item.ownerId, effectiveGroupId)
            } else {
                objectProperties == null && isGroupOwned(item.ownerId, item.groupId)
            }
        if (agentId != null) {
            if (!canUnpackObject(
                    objectProperties = objectProperties,
                    objectOwnerId = objectOwnerId,
                    agentId = agentId,
                    activeGroupId = activeGroupId,
                )
            ) {
                return TaskItemCopyEligibility.NOT_OWNER
            }

            if (isGroupOwnedItem) {
                if (effectiveGroupId != activeGroupId) {
                    return TaskItemCopyEligibility.NOT_OWNER
                }
            } else {
                val resolvedItemOwner = item.ownerId?.takeIf { it != ZERO_UUID }
                if (resolvedItemOwner != null && resolvedItemOwner != agentId) {
                    return TaskItemCopyEligibility.NOT_OWNER
                }
            }
        }

        if ((item.ownerMask and PERM_COPY) == 0L) {
            if (isGroupOwnedPrim || isGroupOwnedItem) {
                return TaskItemCopyEligibility.NO_COPY_PERMISSION
            }
            // A no-copy transfer removes the original. The permissive metadata-pending
            // fallback for ordinary copies must not authorize that irreversible operation.
            val resolvedObjectOwner = objectProperties?.ownerId?.takeIf { it != ZERO_UUID }
                ?: objectOwnerId?.takeIf { it != ZERO_UUID }
            val resolvedItemOwner = item.ownerId?.takeIf { it != ZERO_UUID }
            if (agentId == null || agentId == ZERO_UUID ||
                (resolvedItemOwner != agentId && resolvedObjectOwner != agentId)
            ) {
                return TaskItemCopyEligibility.NOT_OWNER
            }
            return TaskItemCopyEligibility.ELIGIBLE_MOVE
        }

        return TaskItemCopyEligibility.ELIGIBLE
    }

    /**
     * Evaluates bulk unpack / Copy All eligibility for [items] inside an in-world object by
     * applying [evaluateTaskItemCopyEligibility] to every item.
     */
    fun evaluateBulkUnpackEligibility(
        objectProperties: ObjectPropertiesInfo?,
        objectOwnerId: UUID?,
        items: List<TaskInventoryItem>,
        agentId: UUID?,
        activeGroupId: UUID? = null,
    ): BulkUnpackEligibility {
        if (items.isEmpty()) {
            return BulkUnpackEligibility(
                eligibleItems = emptyList(),
                skippedNotOwnerCount = 0,
                skippedNoCopyCount = 0,
                movableCount = 0,
            )
        }
        val eligible = ArrayList<TaskInventoryItem>(items.size)
        var movableCount = 0
        var notOwnerCount = 0
        var noCopyCount = 0
        for (item in items) {
            when (
                evaluateTaskItemCopyEligibility(
                    objectProperties = objectProperties,
                    objectOwnerId = objectOwnerId,
                    item = item,
                    agentId = agentId,
                    activeGroupId = activeGroupId,
                )
            ) {
                TaskItemCopyEligibility.ELIGIBLE -> eligible += item

                TaskItemCopyEligibility.ELIGIBLE_MOVE -> {
                    eligible += item
                    movableCount++
                }

                TaskItemCopyEligibility.NOT_OWNER -> notOwnerCount++

                TaskItemCopyEligibility.NO_COPY_PERMISSION -> noCopyCount++
            }
        }
        return BulkUnpackEligibility(
            eligibleItems = eligible,
            skippedNotOwnerCount = notOwnerCount,
            skippedNoCopyCount = noCopyCount,
            movableCount = movableCount,
        )
    }

    /**
     * Explicit reason why an object, texture/material asset, or task inventory item cannot be
     * exported into a Firestorm `.oxp` v2 archive.
     */
    enum class ExportDenyReason {
        MISSING_METADATA,
        NOT_OWNER,
        NOT_CREATOR,
        MISSING_FULL_PERMISSIONS,
        MISSING_EXPORT_PERMISSION,
        UNSUPPORTED_ASSET_TYPE,
    }

    /** Result of evaluating Firestorm-compatible `.oxp` export permissions for one entity. */
    data class ExportEligibility(
        val allowed: Boolean,
        val denyReason: ExportDenyReason? = null,
        val grantedViaOpenSimExportFlag: Boolean = false,
    ) {
        companion object {
            fun permitted(viaOpenSimExportFlag: Boolean = false): ExportEligibility = ExportEligibility(
                allowed = true,
                denyReason = null,
                grantedViaOpenSimExportFlag = viaOpenSimExportFlag,
            )

            fun denied(reason: ExportDenyReason): ExportEligibility = ExportEligibility(
                allowed = false,
                denyReason = reason,
                grantedViaOpenSimExportFlag = false,
            )
        }
    }

    /** Asset types supported for `.oxp` v2 bundled export (excluding `.llmesh` binary extraction). */
    private val EXPORTABLE_INVENTORY_ASSET_TYPES: Set<Int> = setOf(
        0, // Texture (J2K)
        1, // Sound (Ogg Vorbis)
        7, // Notecard
        10, // LSL Script
        12, // Texture (TGA)
        15, // Snapshot
        17, // Sound (WAV)
        18, // Image (TGA)
        19, // Image (JPEG)
        20, // Animation
        57, // glTF PBR Material
    )

    /**
     * True when [mask] grants full Modify + Copy + Transfer permissions (`PERM_MODIFY | PERM_COPY | PERM_TRANSFER`).
     */
    fun hasFullModCopyTransfer(mask: Long): Boolean = (mask and PERM_FULL_MOD_COPY_TRANS) == PERM_FULL_MOD_COPY_TRANS

    /**
     * True when [mask] has the OpenSim / Firestorm `PERM_EXPORT` (`0x00000800`) flag set.
     */
    fun hasExportFlag(mask: Long): Boolean = (mask and PERM_EXPORT) != 0L

    /**
     * Firestorm-compatible export eligibility check for an in-world prim (`FSExportPermsCheck::canExportNode`).
     *
     * - On Second Life ([GridPlatform.SECOND_LIFE] and [GridPlatform.UNKNOWN]): the resident must be
     *   both the creator AND owner of the prim and hold full Modify/Copy/Transfer permissions.
     * - On OpenSim ([GridPlatform.OPENSIM] and [GridPlatform.LOCAL]): permitted if the resident is
     *   creator + owner with full permissions, OR if `PERM_EXPORT` (`0x00000800`) is set on
     *   `everyoneMask`, OR if the resident is owner and `PERM_EXPORT` is set on `ownerMask` or
     *   `baseMask` (or `ownerMask` grants full Modify/Copy/Transfer when `allowOpenSimFullPermExport` is enabled).
     */
    fun evaluateObjectExportEligibility(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        allowOpenSimFullPermExport: Boolean = false,
    ): ExportEligibility {
        if (inspectInfo == null || agentId == null || agentId == ZERO_UUID) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        }
        val creatorId = inspectInfo.creatorId?.takeIf { it != ZERO_UUID }
        val ownerId = inspectInfo.ownerId?.takeIf { it != ZERO_UUID }
        val isOpenSim = gridPlatform == GridPlatform.OPENSIM || gridPlatform == GridPlatform.LOCAL

        if (isOpenSim && hasExportFlag(inspectInfo.everyoneMask)) {
            return ExportEligibility.permitted(viaOpenSimExportFlag = true)
        }

        if (isGroupOwned(inspectInfo) || ownerId == null || ownerId != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_OWNER)
        }

        if (isOpenSim) {
            if (hasExportFlag(inspectInfo.ownerMask) || hasExportFlag(inspectInfo.baseMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            if (creatorId == agentId && hasFullModCopyTransfer(inspectInfo.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = false)
            }
            if (allowOpenSimFullPermExport && hasFullModCopyTransfer(inspectInfo.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            return if (creatorId != null && creatorId != agentId) {
                ExportEligibility.denied(ExportDenyReason.MISSING_EXPORT_PERMISSION)
            } else {
                ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
            }
        }

        // Strict Second Life IP rules: must be both creator and owner with full permissions.
        if (creatorId == null) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        }
        if (creatorId != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_CREATOR)
        }
        if (!hasFullModCopyTransfer(inspectInfo.ownerMask)) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
        }
        return ExportEligibility.permitted(viaOpenSimExportFlag = false)
    }

    /**
     * Firestorm-compatible export eligibility check for a single task inventory item inside a prim
     * (`FSExportPermsCheck::canExportAsset`).
     */
    fun evaluateTaskItemExportEligibility(
        item: TaskInventoryItem,
        parentObjectProperties: ObjectPropertiesInfo?,
        agentId: UUID?,
        gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        itemCreatorId: UUID? = null,
        allowOpenSimFullPermExport: Boolean = false,
    ): ExportEligibility {
        if (item.assetType !in EXPORTABLE_INVENTORY_ASSET_TYPES) {
            return ExportEligibility.denied(ExportDenyReason.UNSUPPORTED_ASSET_TYPE)
        }
        if (agentId == null || agentId == ZERO_UUID) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        }
        val isOpenSim = gridPlatform == GridPlatform.OPENSIM || gridPlatform == GridPlatform.LOCAL

        if (isOpenSim && hasExportFlag(item.everyoneMask)) {
            return ExportEligibility.permitted(viaOpenSimExportFlag = true)
        }

        val resolvedOwnerId = item.ownerId?.takeIf { it != ZERO_UUID }
            ?: parentObjectProperties?.ownerId?.takeIf { it != ZERO_UUID }
        if (resolvedOwnerId == null || resolvedOwnerId != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_OWNER)
        }

        if (isOpenSim) {
            val openSimCreatorId = itemCreatorId?.takeIf { it != ZERO_UUID }
                ?: parentObjectProperties?.creatorId?.takeIf { it != ZERO_UUID }
            if (hasExportFlag(item.ownerMask) || hasExportFlag(item.baseMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            if (openSimCreatorId == agentId && hasFullModCopyTransfer(item.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = false)
            }
            if (allowOpenSimFullPermExport && hasFullModCopyTransfer(item.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            return if (openSimCreatorId != null && openSimCreatorId != agentId) {
                ExportEligibility.denied(ExportDenyReason.MISSING_EXPORT_PERMISSION)
            } else {
                ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
            }
        }

        // Strict Second Life IP rules for task inventory items: fail closed when creator metadata is missing.
        val verifiedCreatorId = itemCreatorId?.takeIf { it != ZERO_UUID }
            ?: return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        if (verifiedCreatorId != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_CREATOR)
        }
        if (!hasFullModCopyTransfer(item.ownerMask)) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
        }
        return ExportEligibility.permitted(viaOpenSimExportFlag = false)
    }

    /**
     * Evaluate whether a referenced texture or material asset on a prim may be downloaded and
     * bundled into a `.oxp` archive.
     *
     * On Second Life, creator ownership must be verified via [matchingInventoryItem] with a
     * non-null creator matching [agentId] and full mod/copy/transfer permissions; missing metadata
     * fails closed with [ExportDenyReason.MISSING_METADATA]. On OpenSim/local grids, OpenSim
     * `PERM_EXPORT` rules and prim-level fallback are preserved when [matchingInventoryItem] is
     * absent.
     */
    fun evaluateReferencedAssetExportEligibility(
        primEligibility: ExportEligibility,
        matchingInventoryItem: InventoryItem?,
        agentId: UUID?,
        gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        allowOpenSimFullPermExport: Boolean = false,
    ): ExportEligibility {
        if (!primEligibility.allowed) {
            return primEligibility
        }
        val isOpenSim = gridPlatform == GridPlatform.OPENSIM || gridPlatform == GridPlatform.LOCAL
        if (matchingInventoryItem == null) {
            return if (isOpenSim) {
                primEligibility
            } else {
                ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
            }
        }
        if (agentId == null || agentId == ZERO_UUID) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        }
        if (isOpenSim && hasExportFlag(matchingInventoryItem.everyoneMask)) {
            return ExportEligibility.permitted(viaOpenSimExportFlag = true)
        }
        val itemOwner = matchingInventoryItem.ownerId.takeIf { it != ZERO_UUID }
        if (itemOwner != null && itemOwner != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_OWNER)
        }
        val itemCreator = matchingInventoryItem.creatorId.takeIf { it != ZERO_UUID }
        if (isOpenSim) {
            if (hasExportFlag(matchingInventoryItem.ownerMask) || hasExportFlag(matchingInventoryItem.baseMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            if (itemCreator == agentId && hasFullModCopyTransfer(matchingInventoryItem.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = false)
            }
            if (allowOpenSimFullPermExport && hasFullModCopyTransfer(matchingInventoryItem.ownerMask)) {
                return ExportEligibility.permitted(viaOpenSimExportFlag = true)
            }
            return if (itemCreator != null && itemCreator != agentId) {
                ExportEligibility.denied(ExportDenyReason.MISSING_EXPORT_PERMISSION)
            } else {
                ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
            }
        }
        if (itemCreator == null) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_METADATA)
        }
        if (itemCreator != agentId) {
            return ExportEligibility.denied(ExportDenyReason.NOT_CREATOR)
        }
        if (!hasFullModCopyTransfer(matchingInventoryItem.ownerMask)) {
            return ExportEligibility.denied(ExportDenyReason.MISSING_FULL_PERMISSIONS)
        }
        return ExportEligibility.permitted(viaOpenSimExportFlag = false)
    }
}
