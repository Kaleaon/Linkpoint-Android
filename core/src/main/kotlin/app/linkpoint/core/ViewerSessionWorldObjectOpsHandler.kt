package app.linkpoint.core

import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal sealed interface WorldObjectTargetResolution {
    data class Resolved(val target: ResolvedWorldObjectTarget) : WorldObjectTargetResolution
    data class Rejected(val reason: String, val typedReason: SessionNoticeReason) : WorldObjectTargetResolution
}

/**
 * Resolve a world object target [localId] to its non-avatar linkset root before sending
 * `ObjectDelete`, `DeRezObject`, or `ObjectAttach`, returning a typed [WorldObjectTargetResolution].
 *
 * Rejects avatars and worn attachments (including child prims of worn attachments) with a
 * [ViewerNotice.Error] and returns [WorldObjectTargetResolution.Rejected]. When [localId] is
 * absent from [scene], falls back to the caller-supplied [localId] to preserve headless/test behavior.
 */
internal fun ViewerSession.resolveWorldObjectTargetOutcome(
    localId: Long,
    actionLabel: String,
): WorldObjectTargetResolution {
    val obj = scene.get(localId)
        ?: return WorldObjectTargetResolution.Resolved(ResolvedWorldObjectTarget(localId = localId, obj = null))
    val action = when (actionLabel) {
        "delete" -> WorldObjectAction.DELETE
        "take" -> WorldObjectAction.TAKE
        "take a copy of" -> WorldObjectAction.TAKE_COPY
        "return" -> WorldObjectAction.RETURN
        "trash" -> WorldObjectAction.TRASH
        else -> WorldObjectAction.ATTACH
    }
    if (obj.isAvatar) {
        val reason = "Cannot $actionLabel an avatar"
        val typedReason = SessionNoticeReason.CannotTargetAvatar(action)
        val _ = _notices.tryEmit(ViewerNotice.Error(text = reason, typedReason = typedReason))
        return WorldObjectTargetResolution.Rejected(reason = reason, typedReason = typedReason)
    }
    if (scene.attachmentRoot(obj) != null) {
        val reason = "Cannot $actionLabel a worn attachment; detach it first"
        val typedReason = SessionNoticeReason.CannotTargetWornAttachment(action)
        val _ = _notices.tryEmit(ViewerNotice.Error(text = reason, typedReason = typedReason))
        return WorldObjectTargetResolution.Rejected(reason = reason, typedReason = typedReason)
    }
    val root = scene.root(obj)
    if (root?.isAvatar == true) {
        val reason = "Cannot $actionLabel an avatar"
        val typedReason = SessionNoticeReason.CannotTargetAvatar(action)
        val _ = _notices.tryEmit(ViewerNotice.Error(text = reason, typedReason = typedReason))
        return WorldObjectTargetResolution.Rejected(reason = reason, typedReason = typedReason)
    }
    val targetObj = root ?: obj
    return WorldObjectTargetResolution.Resolved(ResolvedWorldObjectTarget(localId = targetObj.localId, obj = targetObj))
}

/**
 * Resolve a world object target [localId] to its non-avatar linkset root before sending
 * `ObjectDelete`, `DeRezObject`, or `ObjectAttach`.
 *
 * Rejects avatars and worn attachments (including child prims of worn attachments) with a
 * [ViewerNotice.Error] and returns `null`. When [localId] is absent from [scene], falls back
 * to the caller-supplied [localId] to preserve headless/test behavior.
 */
internal fun ViewerSession.resolveWorldObjectTarget(localId: Long, actionLabel: String): ResolvedWorldObjectTarget? = (resolveWorldObjectTargetOutcome(localId, actionLabel) as? WorldObjectTargetResolution.Resolved)?.target

/** Delete an in-world object (ObjectDelete Low 89). */
internal fun ViewerSession.deleteObjectImpl(localId: Long): Boolean = deleteObjectResultImpl(localId).isExecuted

internal fun ViewerSession.deleteObjectResultImpl(localId: Long): SessionActionResult {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "delete")
        ?: return SessionActionResult.Skipped("Cannot delete target object #$localId")
    val decision = worldInteractionRlvaGate.requireRlvaEditAllowedDecision(localId = localId, objectId = target.obj?.fullId)
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return SessionActionResult.BlockedByRlva(reason = decision.reason, typedReason = decision.typedReason)
    }
    val activeCircuit = circuit ?: return SessionActionResult.Skipped("Not connected to a region")
    activeCircuit.send(Messages.objectDelete(agentId, sessionId, listOf(target.localId)))
    return SessionActionResult.Executed
}

private fun ViewerSession.deRezObjectToFolderResult(
    localId: Long,
    action: String,
    folderType: Int,
    destination: Int,
): SessionActionResult {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, action)
        ?: return SessionActionResult.Skipped("Cannot $action target object #$localId")
    val decision = worldInteractionRlvaGate.requireRlvaEditAllowedDecision(localId = localId, objectId = target.obj?.fullId)
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return SessionActionResult.BlockedByRlva(reason = decision.reason, typedReason = decision.typedReason)
    }
    val activeCircuit = circuit ?: return SessionActionResult.Skipped("Not connected to a region")
    val destFolder = _inventory.value.personalSystemFolderId(folderType) ?: UUID(0, 0)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val txId = UUID.randomUUID()
    pendingDeRezFolders[txId] = PendingDeRez(
        destFolderId = destFolder.takeIf { it != Messages.NULL_UUID },
        destFolderType = folderType,
    )
    if (destFolder != Messages.NULL_UUID) {
        markInventoryFolderStale(destFolder)
    }
    activeCircuit.send(
        Messages.deRezObject(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(target.localId),
            destination = destination,
            destFolderId = destFolder,
            groupId = activeGroup,
            transactionId = txId,
        ),
    )
    return SessionActionResult.Executed
}

/** Take an in-world object into inventory (DeRezObject Low 291, destination 4). */
internal fun ViewerSession.takeObjectImpl(localId: Long): Boolean = takeObjectResultImpl(localId).isExecuted

internal fun ViewerSession.takeObjectResultImpl(localId: Long): SessionActionResult = deRezObjectToFolderResult(localId, "take", 6, Messages.DEST_TAKE_TO_INVENTORY)

/** Client-side identity fence for automated unpack cleanup; never sends a delete. */
internal fun ViewerSession.takeObjectIfCurrentImpl(
    localId: Long,
    expectedFullId: UUID,
    expectedAgentId: UUID,
    expectedSessionId: UUID,
    expectedRegionHandle: Long,
): Boolean {
    val expectedCircuit = circuit ?: return false

    fun matchesCurrentObject(): Boolean {
        if (_state.value != ConnectionState.CONNECTED || circuit !== expectedCircuit ||
            expectedCircuit.isClosed || agentIdBacking != expectedAgentId ||
            sessionIdBacking != expectedSessionId || _region.value?.handle != expectedRegionHandle ||
            expectedRegionHandle == 0L || expectedFullId == Messages.NULL_UUID
        ) {
            return false
        }
        val obj = scene.get(localId) ?: return false
        if (obj.fullId != expectedFullId || obj.parentId != 0L || obj.isAvatar || scene.attachmentRoot(obj) != null) return false
        val owner = obj.ownerId ?: objectProperties.value[expectedFullId]?.ownerId
        return owner == expectedAgentId
    }
    if (!matchesCurrentObject()) return false
    val objFolder = _inventory.value.personalSystemFolderId(6) ?: Messages.NULL_UUID
    // The server's Objects destination must be established for an automated return.
    if (objFolder == Messages.NULL_UUID) return false
    val txId = UUID.randomUUID()
    val message = Messages.deRezObject(
        agentId = expectedAgentId,
        sessionId = expectedSessionId,
        localIds = listOf(localId),
        destination = Messages.DEST_TAKE_TO_INVENTORY,
        destFolderId = objFolder,
        groupId = _activeGroupId.value ?: Messages.NULL_UUID,
        transactionId = txId,
    )
    // Revalidate immediately before dispatch and use the captured circuit, never a replacement.
    if (!matchesCurrentObject()) return false
    pendingDeRezFolders[txId] = PendingDeRez(destFolderId = objFolder, destFolderType = 6)
    markInventoryFolderStale(objFolder)
    if (!matchesCurrentObject()) {
        val _ = pendingDeRezFolders.remove(txId)
        return false
    }
    expectedCircuit.send(message)
    return true
}

/** Take a copy of an in-world object into inventory (DeRezObject Low 291, destination 1). */
internal fun ViewerSession.takeCopyObjectImpl(localId: Long): Boolean = deRezObjectToFolderResult(localId, "take a copy of", 6, Messages.DEST_TAKE_COPY).isExecuted

/** Return an in-world object to its owner (DeRezObject Low 291, destination 9). */
internal fun ViewerSession.returnObjectImpl(localId: Long): Boolean = returnObjectResultImpl(localId).isExecuted

internal fun ViewerSession.returnObjectResultImpl(localId: Long): SessionActionResult = returnObjectCheckedResultImpl(localId)

internal fun ViewerSession.returnObjectCheckedImpl(
    localId: Long,
    scope: app.linkpoint.core.model.ParcelBudgetScope? = null,
    expectedFullId: UUID? = null,
): Boolean = returnObjectCheckedResultImpl(localId, scope, expectedFullId).isExecuted

internal fun ViewerSession.returnObjectCheckedResultImpl(
    localId: Long,
    scope: app.linkpoint.core.model.ParcelBudgetScope? = null,
    expectedFullId: UUID? = null,
): SessionActionResult {
    requireConnected()
    val activeCircuit = circuit ?: return SessionActionResult.Skipped("Not connected to a region")
    val target = resolveWorldObjectTarget(localId, "return")
        ?: return SessionActionResult.Skipped("Cannot return target object #$localId")
    if (scope != null) {
        val obj = target.obj ?: return SessionActionResult.Skipped("Object #$localId is not loaded")
        if (expectedFullId == null || obj.fullId != expectedFullId || obj.localId != localId ||
            !scope.containsRoot(obj) || !canReturnParcelBudgetObjects(scope)
        ) {
            return SessionActionResult.Skipped("Object #$localId is not eligible for parcel return")
        }
    }
    val decision = worldInteractionRlvaGate.requireRlvaEditAllowedDecision(localId = localId, objectId = target.obj?.fullId)
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return SessionActionResult.BlockedByRlva(reason = decision.reason, typedReason = decision.typedReason)
    }
    val lostAndFoundFolder = _inventory.value.personalSystemFolderId(16)?.takeIf { it != Messages.NULL_UUID }
    val ownerId = target.obj?.ownerId?.takeIf { it != Messages.NULL_UUID }
        ?: target.obj?.fullId?.let { _objectOwners.value[it] }?.takeIf { it != Messages.NULL_UUID }
    val refreshLocalFolder = ownerId == null || ownerId == agentId
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val txId = UUID.randomUUID()
    pendingDeRezFolders[txId] = PendingDeRez(
        destFolderId = lostAndFoundFolder,
        destFolderType = 16,
        refreshLocalFolder = refreshLocalFolder,
    )
    if (refreshLocalFolder && lostAndFoundFolder != null) {
        markInventoryFolderStale(lostAndFoundFolder)
    }
    if (scope != null && (
            circuit !== activeCircuit || !canReturnParcelBudgetObjects(scope) ||
                scene.get(localId)?.let { it.fullId == expectedFullId && scope.containsRoot(it) } != true
            )
    ) {
        val _ = pendingDeRezFolders.remove(txId)
        return SessionActionResult.Skipped("Object #$localId changed before return could be sent")
    }
    activeCircuit.send(
        Messages.deRezObject(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(target.localId),
            destination = Messages.DEST_RETURN_TO_OWNER,
            destFolderId = UUID(0, 0),
            groupId = activeGroup,
            transactionId = txId,
        ),
    )
    return SessionActionResult.Executed
}

/** Move an in-world object to Trash (DeRezObject Low 291, destination 6). */
internal fun ViewerSession.trashObjectImpl(localId: Long): Boolean = deRezObjectToFolderResult(localId, "trash", 14, Messages.DEST_TRASH).isExecuted

/** Edit an object's world position, rotation, and/or scale (MultipleObjectUpdate Medium 2). */
internal fun ViewerSession.editObjectTransformImpl(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null) {
    val _ = editObjectTransformResultImpl(localId, position, rotationXyz, scale)
}

/** Edit an object's transform and return its typed [SessionActionResult]. */
internal fun ViewerSession.editObjectTransformResultImpl(
    localId: Long,
    position: Vec3? = null,
    rotationXyz: Vec3? = null,
    scale: Vec3? = null,
): SessionActionResult {
    requireConnected()
    if (position == null && rotationXyz == null && scale == null) {
        return SessionActionResult.Skipped("No transform fields specified")
    }
    val decision = worldInteractionRlvaGate.requireRlvaEditAllowedDecision(localId = localId)
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return SessionActionResult.BlockedByRlva(
            reason = decision.reason,
            typedReason = decision.typedReason,
        )
    }
    circuit!!.send(Messages.multipleObjectUpdate(agentId, sessionId, localId, position, rotationXyz, scale))
    scene.updateObjectLocal(localId) { obj ->
        obj.copy(
            position = position ?: obj.position,
            rotation = rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
            scale = scale ?: obj.scale,
        )
    }
    return SessionActionResult.Executed
}

/**
 * Edit multiple objects' transforms in MTU-safe `MultipleObjectUpdate` (Medium 2) batches and
 * apply optimistic local updates in [scene].
 */
internal fun ViewerSession.editObjectTransformsBatchImpl(updates: List<Messages.ObjectTransformUpdate>) {
    requireConnected()
    if (updates.isEmpty()) return
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(updates.map { it.localId })) return
    val packets = Messages.multipleObjectUpdateBatch(agentId, sessionId, updates)
    if (packets.isEmpty()) return
    for (packet in packets) {
        circuit!!.send(packet)
    }
    for (update in updates) {
        if (update.position == null && update.rotationXyz == null && update.scale == null) continue
        scene.updateObjectLocal(update.localId) { obj ->
            obj.copy(
                position = update.position ?: obj.position,
                rotation = update.rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
                scale = update.scale ?: obj.scale,
            )
        }
    }
}

/** Resolve the preferred shopping delivery parent folder (Received Items `typeDefault == 50`, Objects `6`, or root). */
internal fun ViewerSession.receivedItemsOrObjectsFolderIdImpl(): UUID {
    val inv = _inventory.value
    return inv.receivedItemsFolderId()
        ?: inv.personalSystemFolderId(6)
        ?: inv.rootId
        ?: UUID(0, 0)
}

private fun ViewerSession.prepareObjectPurchase(
    localId: Long,
    saleType: Int,
    salePrice: Int,
    objectName: String,
    objectId: UUID?,
): PreparedObjectPurchase {
    if (saleType !in 1..3 || salePrice < 0) {
        return PreparedObjectPurchase.Rejected(
            BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE),
        )
    }
    val currentBalance = _balance.value
    if (salePrice > 0 && currentBalance != null && currentBalance < salePrice) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Insufficient L$ balance (need L$$salePrice, have L$$currentBalance).",
                typedReason = SessionNoticeReason.InsufficientLindenBalance(salePrice, currentBalance),
            ),
        )
        return PreparedObjectPurchase.Rejected(BuyObjectResult.InsufficientBalance(currentBalance, salePrice))
    }
    val rawObj = scene.get(localId)
    val rootObj = rawObj?.let { scene.linksetRoot(it) }
    // A local prim ID can be recycled; an explicit preview UUID must still match.
    if (objectId != null &&
        (
            (objectId != rawObj?.fullId && objectId != rootObj?.fullId) ||
                (rootObj != null && rootObj.fullId == null)
            )
    ) {
        return PreparedObjectPurchase.Rejected(
            BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE),
        )
    }
    val targetLocalId = rootObj?.localId ?: localId
    val resolvedObjectId = if (rootObj != null && rootObj.localId != localId) {
        rootObj.fullId ?: objectId
    } else {
        objectId ?: rawObj?.fullId
    }
    val resolvedName = objectName.ifBlank {
        resolvedObjectId?.let { objectPropertiesBacking[it]?.name?.takeIf { n -> n.isNotBlank() } ?: names[it] } ?: "Object"
    }
    return PreparedObjectPurchase.Ready(
        targetLocalId = targetLocalId,
        resolvedObjectId = resolvedObjectId,
        resolvedName = resolvedName,
        baseFolder = receivedItemsOrObjectsFolderId(),
    )
}

private fun ViewerSession.resolveDirectPurchaseFolder(saleType: Int, baseFolder: UUID): UUID = if (saleType == 2) baseFolder else (_inventory.value.personalSystemFolderId(6) ?: baseFolder)

private fun ViewerSession.dispatchObjectPurchase(
    prepared: PreparedObjectPurchase.Ready,
    saleType: Int,
    salePrice: Int,
    destFolderId: UUID,
): BuyObjectResult.Sent {
    val activeGroup = _activeGroupId.value ?: Messages.NULL_UUID
    val saleLabel = when (saleType) {
        1 -> "Original"
        2 -> "Copy"
        3 -> "Contents"
        else -> "Sale"
    }
    val notice = if (salePrice > 0) {
        PaymentNotice(
            id = nextId(),
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = prepared.resolvedObjectId,
            targetName = prepared.resolvedName,
            isResident = false,
            ownerName = prepared.resolvedObjectId?.let { knownObjectOwnerName(it) },
            amount = salePrice,
            description = "Object purchase ($saleLabel)",
            timestampMs = clock(),
        ).also { created -> _paymentNotices.update { (listOf(created) + it).take(MAX_PAYMENT_NOTICES) } }
    } else {
        null
    }
    val reconciliationFolders = when (saleType) {
        2 -> listOf(destFolderId)
        3 -> listOf(destFolderId, prepared.baseFolder)
        else -> emptyList()
    }
    sendAcceptAndAwaitInventoryDelivery(targetFolders = reconciliationFolders) {
        circuit!!.send(Messages.objectBuy(agentId, sessionId, prepared.targetLocalId, saleType, salePrice, destFolderId, activeGroup))
    }
    circuit!!.send(Messages.moneyBalanceRequest(agentId, sessionId))
    system("Purchase request sent for ${prepared.resolvedName} (L$$salePrice)")
    return BuyObjectResult.Sent(destinationFolderId = destFolderId, notice = notice)
}

/**
 * Buy an in-world object marked for sale (`ObjectBuy`, Low 102) with local balance validation,
 * `PaymentNotice` logging, `MoneyBalanceRequest` refresh, and named folder creation via
 * `InventoryRepository` for `Contents` (`saleType == 3`) purchases.
 */
internal suspend fun ViewerSession.buyObjectAsyncImpl(
    localId: Long,
    saleType: Int,
    salePrice: Int,
    objectName: String = "",
    objectId: UUID? = null,
): BuyObjectResult {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return BuyObjectResult.Disconnected
    }
    val rlvaDecision = worldInteractionRlvaGate.requireRlvaBuyAllowed()
    if (rlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return BuyObjectResult.BlockedByRlva(rlvaDecision.typedReason)
    }
    val prepared = when (val result = prepareObjectPurchase(localId, saleType, salePrice, objectName, objectId)) {
        is PreparedObjectPurchase.Rejected -> return result.result
        is PreparedObjectPurchase.Ready -> result
    }
    val purchaseCircuit = circuit
    val destFolderId = if (saleType == 3) {
        createObjectPurchaseFolderOrFallback(this, prepared.baseFolder, prepared.resolvedName)
    } else {
        resolveDirectPurchaseFolder(saleType, prepared.baseFolder)
    }
    // Folder creation may suspend while the simulator/account changes or the local ID is reused.
    // Never dispatch the purchase or log a payment against a replacement circuit/object.
    if (_state.value != ConnectionState.CONNECTED || circuit !== purchaseCircuit) {
        return BuyObjectResult.Disconnected
    }
    val postFolderRlvaDecision = worldInteractionRlvaGate.requireRlvaBuyAllowed()
    if (postFolderRlvaDecision is WorldInteractionRlvaGate.Decision.Blocked) {
        return BuyObjectResult.BlockedByRlva(postFolderRlvaDecision.typedReason)
    }
    if (prepared.resolvedObjectId != null &&
        scene.get(prepared.targetLocalId)?.fullId != prepared.resolvedObjectId
    ) {
        return BuyObjectResult.InvalidSale(InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE)
    }
    return dispatchObjectPurchase(prepared, saleType, salePrice, destFolderId)
}
