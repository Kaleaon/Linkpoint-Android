package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

private fun ViewerSession.sendRezObjectPacket(
    resolved: InventoryItem,
    targetPosition: Vec3? = null,
    rayStart: Vec3? = null,
    rayTargetId: UUID? = null,
    rayEndIsIntersection: Boolean = false,
): Vec3 {
    val p = _agentPosition.value
    val ox = p?.x ?: 128f
    val oy = p?.y ?: 128f
    val oz = p?.z ?: 30f
    val defaultRayStart = Vec3(ox, oy, oz + 0.5f)
    val hasValidTarget = targetPosition != null &&
        targetPosition.x.isFinite() &&
        targetPosition.y.isFinite() &&
        targetPosition.z.isFinite()
    val resolvedRayStart = if (
        hasValidTarget &&
        rayStart != null &&
        rayStart.x.isFinite() &&
        rayStart.y.isFinite() &&
        rayStart.z.isFinite()
    ) {
        rayStart
    } else {
        defaultRayStart
    }
    val rayEnd = if (hasValidTarget) {
        targetPosition
    } else {
        val dx = kotlin.math.cos(bodyYaw) * 2.0f
        val dy = kotlin.math.sin(bodyYaw) * 2.0f
        Vec3(ox + dx, oy + dy, oz)
    }
    val resolvedRayTargetId = if (hasValidTarget) {
        rayTargetId ?: Messages.NULL_UUID
    } else {
        Messages.NULL_UUID
    }
    val resolvedRayEndIsIntersection = if (hasValidTarget) rayEndIsIntersection else false
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    circuit!!.send(
        Messages.rezObject(
            agentId = agentId,
            sessionId = sessionId,
            itemId = resolved.id,
            folderId = resolved.parentId,
            assetId = resolved.assetId ?: UUID(0, 0),
            invType = resolved.invType,
            assetType = resolved.assetType,
            rayStart = resolvedRayStart,
            rayEnd = rayEnd,
            name = resolved.name,
            description = resolved.description,
            agentGroupId = activeGroup,
            itemGroupId = resolved.groupId,
            creatorId = resolved.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            lastOwnerId = resolved.lastOwnerId,
            baseMask = resolved.baseMask,
            ownerMask = resolved.ownerMask,
            groupMask = resolved.groupMask,
            everyoneMask = resolved.everyoneMask,
            nextOwnerMask = resolved.nextOwnerMask,
            groupOwned = resolved.groupOwned,
            flags = resolved.flags,
            saleType = resolved.saleType,
            salePrice = resolved.salePrice,
            creationDate = resolved.creationDate,
            rayTargetId = resolvedRayTargetId,
            rayEndIsIntersection = resolvedRayEndIsIntersection,
        ),
    )
    if (!resolved.canOwnerCopy) {
        scheduleNoCopyRezReconcile(resolved)
    }
    system(SystemChatReason.RezzingItem(resolved.name))
    return rayEnd
}

private fun ViewerSession.resolveAndValidateRezItem(item: InventoryItem): RezItemValidation = run {
    val inv = _inventory.value
    validateRezInventoryItem(
        item = item,
        canRez = rlva.canRez(),
        inventory = inv,
        rlvaGuard = inventoryRlvaGuard,
        activeWornItemIds = activeWornItemIds(inv),
        isPendingNoCopyRez = { id -> pendingNoCopyRezzes.containsKey(id) },
    )
}

/**
 * Rez an inventory object/mesh at [targetPosition] (or 2 meters in front of our avatar when
 * [targetPosition] is null or non-finite), returning a typed [OutfitActionResult].
 */
internal fun ViewerSession.rezInventoryItemResultImpl(
    item: InventoryItem,
    targetPosition: Vec3? = null,
    rayStart: Vec3? = null,
    rayTargetId: UUID? = null,
    rayEndIsIntersection: Boolean = false,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val resolved = when (val validation = resolveAndValidateRezItem(item)) {
        is RezItemValidation.Valid -> validation.resolved

        is RezItemValidation.Invalid -> {
            if (validation.emitNoticeInResult) {
                _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
            }
            return validation.result
        }
    }
    val hasValidTarget = targetPosition != null &&
        targetPosition.x.isFinite() &&
        targetPosition.y.isFinite() &&
        targetPosition.z.isFinite()
    val _ = sendRezObjectPacket(
        resolved = resolved,
        targetPosition = targetPosition,
        rayStart = rayStart,
        rayTargetId = rayTargetId,
        rayEndIsIntersection = rayEndIsIntersection,
    )
    val rezReason = SystemChatReason.RezzedItemInWorld(resolved.name, atTargetPosition = hasValidTarget)
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = rezReason.toDiagnosticEnglish(),
        systemReason = rezReason,
    )
}

/**
 * Batch-rez multiple inventory objects/meshes in front of the avatar using paced `RezObject`
 * UDP packets ([UDP_BULK_THROTTLE_MS] between sends).
 *
 * Reports progress via [onProgress] and returns a [BulkInventoryResult] summarizing rezzed
 * and skipped/failed items.
 */
internal suspend fun ViewerSession.rezInventoryItemsResultImpl(
    items: List<InventoryItem>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult = run {
    val uniqueItems = items.distinctBy { it.id }
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return BulkInventoryResult(
            succeeded = 0,
            failed = uniqueItems.size,
            failedIds = uniqueItems.mapTo(LinkedHashSet()) { it.id },
            errors = listOf("Not connected to Second Life"),
            outfitFailures = listOf(OutfitActionResult.NotConnected),
        )
    }
    val total = uniqueItems.size
    if (total == 0) {
        return BulkInventoryResult(succeeded = 0, failed = 0)
    }
    var succeeded = 0
    var failed = 0
    val errors = ArrayList<String>()
    val outfitFailures = ArrayList<OutfitActionResult>()
    val failedIds = LinkedHashSet<UUID>()
    var sentPackets = 0

    for (index in uniqueItems.indices) {
        val item = uniqueItems[index]
        if (sentPackets > 0) {
            delay(UDP_BULK_THROTTLE_MS)
        }
        when (val res = rezInventoryItemResult(item)) {
            is OutfitActionResult.Success -> {
                succeeded++
                sentPackets++
            }

            is OutfitActionResult.Failed -> {
                failed++
                val _ = failedIds.add(item.id)
                val _ = errors.add(res.reason)
                val _ = outfitFailures.add(res)
            }

            is OutfitActionResult.BlockedByRlva -> {
                failed++
                val _ = failedIds.add(item.id)
                res.reason?.let { val _ = errors.add(it) }
                val _ = outfitFailures.add(res)
            }

            is OutfitActionResult.UnsupportedItem -> {
                failed++
                val _ = failedIds.add(item.id)
                res.detail?.let { val _ = errors.add(it) }
                val _ = outfitFailures.add(res)
            }

            OutfitActionResult.NotConnected -> {
                val _ = errors.add("Not connected to Second Life")
                val _ = outfitFailures.add(res)
                for (remainingIndex in index until total) {
                    failed++
                    val _ = failedIds.add(uniqueItems[remainingIndex].id)
                }
                onProgress(total, total)
                break
            }

            is OutfitActionResult.MandatoryBodyPart,
            is OutfitActionResult.NotWorn,
            is OutfitActionResult.AttachmentLimitReached,
            -> {
                failed++
                val _ = failedIds.add(item.id)
                val _ = outfitFailures.add(res)
            }
        }
        onProgress(index + 1, total)
    }

    BulkInventoryResult(
        succeeded = succeeded,
        failed = failed,
        failedIds = failedIds,
        errors = errors,
        outfitFailures = outfitFailures,
    )
}

/**
 * Rez an inventory object at [targetPosition] (or 2 meters in front of our avatar when
 * [targetPosition] is null or non-finite) with authentic metadata and CRC32, returning the target rez position.
 */
internal fun ViewerSession.rezInventoryItemImpl(
    item: InventoryItem,
    targetPosition: Vec3? = null,
    rayStart: Vec3? = null,
    rayTargetId: UUID? = null,
    rayEndIsIntersection: Boolean = false,
): Vec3 {
    requireConnected()
    val resolved = when (val validation = resolveAndValidateRezItem(item)) {
        is RezItemValidation.Valid -> validation.resolved

        is RezItemValidation.Invalid -> {
            _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
            throw IllegalArgumentException(validation.errorMessage)
        }
    }
    return sendRezObjectPacket(
        resolved = resolved,
        targetPosition = targetPosition,
        rayStart = rayStart,
        rayTargetId = rayTargetId,
        rayEndIsIntersection = rayEndIsIntersection,
    )
}

/**
 * Returns true when restoring [resolved] via `RezRestoreToWorld` must be blocked due to the
 * Second Life no-copy item-loss safety guard.
 */
internal fun ViewerSession.isNoCopyRestoreToWorldBlockedImpl(
    resolved: InventoryItem,
    allowNoCopyOverride: Boolean = this@isNoCopyRestoreToWorldBlockedImpl.allowNoCopyRezRestoreToWorld,
): Boolean = isNoCopyRestoreToWorldBlockedForPlatform(
    resolved = resolved,
    allowNoCopyOverride = allowNoCopyOverride,
    platform = this@isNoCopyRestoreToWorldBlockedImpl._gridCapabilityProfile.value.platform,
)

private fun ViewerSession.sendRezRestoreToWorldPacket(resolved: InventoryItem) {
    circuit!!.send(
        Messages.rezRestoreToWorld(
            agentId = agentId,
            sessionId = sessionId,
            itemId = resolved.id,
            folderId = resolved.parentId,
            assetId = resolved.assetId ?: UUID(0, 0),
            invType = resolved.invType,
            assetType = resolved.assetType,
            name = resolved.name,
            description = resolved.description,
            itemGroupId = resolved.groupId,
            creatorId = resolved.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            lastOwnerId = resolved.lastOwnerId,
            baseMask = resolved.baseMask,
            ownerMask = resolved.ownerMask,
            groupMask = resolved.groupMask,
            everyoneMask = resolved.everyoneMask,
            nextOwnerMask = resolved.nextOwnerMask,
            groupOwned = resolved.groupOwned,
            flags = resolved.flags,
            saleType = resolved.saleType,
            salePrice = resolved.salePrice,
            creationDate = resolved.creationDate,
        ),
    )
    if (!resolved.canOwnerCopy) {
        scheduleNoCopyRezReconcile(resolved)
    }
    system(SystemChatReason.RestoringItemToLastPosition(resolved.name))
}

/**
 * Restore a single inventory object/mesh to its last recorded in-world position and rotation
 * using `RezRestoreToWorld` (Low 425 Unencoded).
 *
 * Reuses [resolveAndValidateRezItem] for RLVa `@rez=n`, Trash, asset-type, link, and in-flight
 * no-copy checks, and enforces the Second Life no-copy safety guard unless [allowNoCopyOverride]
 * is explicitly enabled or the connected grid is OpenSim/local.
 */
internal fun ViewerSession.restoreInventoryItemToWorldResultImpl(
    item: InventoryItem,
    allowNoCopyOverride: Boolean = this@restoreInventoryItemToWorldResultImpl.allowNoCopyRezRestoreToWorld,
): OutfitActionResult = run {
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val resolved = when (val validation = resolveAndValidateRezItem(item)) {
        is RezItemValidation.Valid -> validation.resolved

        is RezItemValidation.Invalid -> {
            if (validation.emitNoticeInResult) {
                val _ = _notices.tryEmit(ViewerNotice.Error(validation.errorMessage, typedReason = validation.typedReason))
            }
            return validation.result
        }
    }
    if (isNoCopyRestoreToWorldBlocked(resolved, allowNoCopyOverride = allowNoCopyOverride)) {
        val msg = "Restoring no-copy item \"${resolved.name}\" to its last position is blocked on Second Life to prevent permanent item loss. Use Rez in World instead."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.RestoreToWorldNoCopyBlocked(resolved.name),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    sendRezRestoreToWorldPacket(resolved)
    val restoreReason = SystemChatReason.RestoredItemToLastPosition(resolved.name)
    OutfitActionResult.Success(
        itemCount = 1,
        detail = restoreReason.toDiagnosticEnglish(),
        systemReason = restoreReason,
    )
}

/**
 * Batch-restore multiple inventory objects/meshes to their last recorded in-world positions
 * using paced `RezRestoreToWorld` UDP packets ([UDP_BULK_THROTTLE_MS] between sends).
 *
 * Reports progress via [onProgress] and returns a [BulkInventoryResult] summarizing restored
 * and skipped/failed items.
 */
internal suspend fun ViewerSession.restoreInventoryItemsToWorldResultImpl(
    items: List<InventoryItem>,
    allowNoCopyOverride: Boolean = this@restoreInventoryItemsToWorldResultImpl.allowNoCopyRezRestoreToWorld,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult = run {
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return BulkInventoryResult(
            succeeded = 0,
            failed = items.size,
            failedIds = items.mapTo(LinkedHashSet()) { it.id },
            errors = listOf("Not connected to Second Life"),
            outfitFailures = listOf(OutfitActionResult.NotConnected),
        )
    }
    val uniqueItems = items.distinctBy { it.id }
    val total = uniqueItems.size
    if (total == 0) {
        return BulkInventoryResult(succeeded = 0, failed = 0)
    }
    var succeeded = 0
    var failed = 0
    val errors = ArrayList<String>()
    val outfitFailures = ArrayList<OutfitActionResult>()
    val failedIds = LinkedHashSet<UUID>()
    var sentPackets = 0

    uniqueItems.forEachIndexed { index, item ->
        if (sentPackets > 0) {
            delay(UDP_BULK_THROTTLE_MS)
        }
        when (val res = restoreInventoryItemToWorldResult(item, allowNoCopyOverride = allowNoCopyOverride)) {
            is OutfitActionResult.Success -> {
                succeeded++
                sentPackets++
            }

            is OutfitActionResult.Failed -> {
                failed++
                val _ = failedIds.add(item.id)
                val _ = errors.add(res.reason)
                val _ = outfitFailures.add(res)
            }

            is OutfitActionResult.BlockedByRlva -> {
                failed++
                val _ = failedIds.add(item.id)
                res.reason?.let { val _ = errors.add(it) }
                val _ = outfitFailures.add(res)
            }

            is OutfitActionResult.UnsupportedItem -> {
                failed++
                val _ = failedIds.add(item.id)
                res.detail?.let { val _ = errors.add(it) }
                val _ = outfitFailures.add(res)
            }

            OutfitActionResult.NotConnected -> {
                failed++
                val _ = failedIds.add(item.id)
                val _ = errors.add("Not connected to Second Life")
                val _ = outfitFailures.add(res)
            }

            is OutfitActionResult.MandatoryBodyPart,
            is OutfitActionResult.NotWorn,
            is OutfitActionResult.AttachmentLimitReached,
            -> {
                failed++
                val _ = failedIds.add(item.id)
                val _ = outfitFailures.add(res)
            }
        }
        onProgress(index + 1, total)
    }

    BulkInventoryResult(
        succeeded = succeeded,
        failed = failed,
        failedIds = failedIds,
        errors = errors,
        outfitFailures = outfitFailures,
    )
}
