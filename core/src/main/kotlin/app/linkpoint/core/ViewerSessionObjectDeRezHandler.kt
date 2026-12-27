package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import java.util.UUID

/** Delete an in-world object (ObjectDelete Low 89). */
internal fun ViewerSession.deleteObjectImpl(localId: Long) {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "delete") ?: return
    circuit!!.send(Messages.objectDelete(agentId, sessionId, listOf(target.localId)))
}

/** Take an in-world object into inventory (DeRezObject Low 291, destination 4). */
internal fun ViewerSession.takeObjectImpl(localId: Long) {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "take") ?: return
    val activeCircuit = circuit ?: return
    val objFolder = _inventory.value.personalSystemFolderId(6) ?: UUID(0, 0)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val txId = UUID.randomUUID()
    pendingDeRezFolders[txId] = PendingDeRez(
        destFolderId = objFolder.takeIf { it != Messages.NULL_UUID },
        destFolderType = 6,
    )
    if (objFolder != Messages.NULL_UUID) {
        markInventoryFolderStale(objFolder)
    }
    activeCircuit.send(
        Messages.deRezObject(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(target.localId),
            destination = Messages.DEST_TAKE_TO_INVENTORY,
            destFolderId = objFolder,
            groupId = activeGroup,
            transactionId = txId,
        ),
    )
}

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
internal fun ViewerSession.takeCopyObjectImpl(localId: Long) {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "take a copy of") ?: return
    val activeCircuit = circuit ?: return
    val objFolder = _inventory.value.personalSystemFolderId(6) ?: UUID(0, 0)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val txId = UUID.randomUUID()
    pendingDeRezFolders[txId] = PendingDeRez(
        destFolderId = objFolder.takeIf { it != Messages.NULL_UUID },
        destFolderType = 6,
    )
    if (objFolder != Messages.NULL_UUID) {
        markInventoryFolderStale(objFolder)
    }
    activeCircuit.send(
        Messages.deRezObject(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(target.localId),
            destination = Messages.DEST_TAKE_COPY,
            destFolderId = objFolder,
            groupId = activeGroup,
            transactionId = txId,
        ),
    )
}

/** Return an in-world object to its owner (DeRezObject Low 291, destination 9). */
internal fun ViewerSession.returnObjectImpl(localId: Long) {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "return") ?: return
    val activeCircuit = circuit ?: return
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
}

/** Move an in-world object to Trash (DeRezObject Low 291, destination 6). */
internal fun ViewerSession.trashObjectImpl(localId: Long) {
    requireConnected()
    val target = resolveWorldObjectTarget(localId, "trash") ?: return
    val activeCircuit = circuit ?: return
    val trashFolder = _inventory.value.personalSystemFolderId(14) ?: UUID(0, 0)
    val activeGroup = _activeGroupId.value ?: UUID(0, 0)
    val txId = UUID.randomUUID()
    pendingDeRezFolders[txId] = PendingDeRez(
        destFolderId = trashFolder.takeIf { it != Messages.NULL_UUID },
        destFolderType = 14,
    )
    if (trashFolder != Messages.NULL_UUID) {
        markInventoryFolderStale(trashFolder)
    }
    activeCircuit.send(
        Messages.deRezObject(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(target.localId),
            destination = Messages.DEST_TRASH,
            destFolderId = trashFolder,
            groupId = activeGroup,
            transactionId = txId,
        ),
    )
}
