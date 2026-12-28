package app.linkpoint.core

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
