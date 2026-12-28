package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import java.util.UUID

/** Copy an item from a rezzed task's contents into an agent inventory folder (`MoveTaskInventory`). */
internal fun ViewerSession.copyTaskInventoryToFolderImpl(localId: Long, folderId: UUID, itemId: UUID) {
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return
    if (rlva.enabled && !rlva.canOpenInventory()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Inventory access is currently restricted by an active RLVa session.",
                typedReason = SessionNoticeReason.RlvaInventoryRestricted,
            ),
        )
        return
    }
    requireValidInventoryDestination(destinationFolderId = folderId, allowTrash = false)
    val expectedCircuit = circuit!!
    val reqAgentId = agentId
    val reqSessionId = sessionId
    expectedCircuit.send(Messages.moveTaskInventory(reqAgentId, reqSessionId, folderId, localId, itemId))
    markInventoryFolderStale(folderId)
    // Refresh the contents list once the simulator has had a chance to process
    // MoveTaskInventory; an immediate request could race it and cache pre-move
    // contents, and debouncing coalesces rapid batch copies into one request.
    scheduleTaskInventoryRefresh(
        localId = localId,
        expectedCircuit = expectedCircuit,
        reqAgentId = reqAgentId,
        reqSessionId = reqSessionId,
    )
}

/** Capture a fence binding a confirmed bulk transfer to this circuit, resident, and object. */
internal fun ViewerSession.captureTaskInventoryTransferFenceImpl(
    localId: Long,
    objectId: UUID,
): ViewerSession.TaskInventoryTransferFence? {
    val expectedCircuit = circuit ?: return null
    val expectedAgent = agentIdBacking ?: return null
    val expectedSession = sessionIdBacking ?: return null
    if (expectedAgent == Messages.NULL_UUID || objectId == Messages.NULL_UUID) return null
    val fence = object : ViewerSession.TaskInventoryTransferFence {
        override fun isCurrent(): Boolean =
            _state.value == ConnectionState.CONNECTED &&
                circuit === expectedCircuit &&
                agentIdBacking == expectedAgent &&
                sessionIdBacking == expectedSession &&
                scene.findByFullId(objectId)?.localId == localId

        override fun copyToFolder(folderId: UUID, itemId: UUID): Boolean {
            if (!isCurrent()) return false
            if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return false
            if (rlva.enabled && !rlva.canOpenInventory()) {
                _notices.tryEmit(
                    ViewerNotice.Error(
                        "Inventory access is currently restricted by an active RLVa session.",
                        typedReason = SessionNoticeReason.RlvaInventoryRestricted,
                    ),
                )
                return false
            }
            requireValidInventoryDestination(destinationFolderId = folderId, allowTrash = false)
            if (!isCurrent()) return false
            // Send through the captured circuit with the captured IDs, never whichever
            // account or simulator happened to replace them during the suspension.
            expectedCircuit.send(Messages.moveTaskInventory(expectedAgent, expectedSession, folderId, localId, itemId))
            markInventoryFolderStale(folderId)
            scheduleTaskInventoryRefresh(
                localId = localId,
                expectedCircuit = expectedCircuit,
                reqAgentId = expectedAgent,
                reqSessionId = expectedSession,
            )
            return true
        }
    }
    return fence.takeIf { it.isCurrent() }
}
