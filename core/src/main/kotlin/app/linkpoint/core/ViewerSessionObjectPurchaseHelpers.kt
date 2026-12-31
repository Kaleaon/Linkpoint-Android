package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryMutationOp
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Helper for creating a destination folder for a contents-mode object purchase, falling back to
 * [baseFolder] if folder creation fails.
 */
internal suspend fun createObjectPurchaseFolderOrFallback(
    session: ViewerSession,
    baseFolder: UUID,
    resolvedName: String,
): UUID = with(session) {
    if (baseFolder == UUID(0, 0)) return@with baseFolder
    try {
        createInventoryFolderAsync(baseFolder, resolvedName)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        _notices.tryEmit(
            ViewerNotice.Error(
                "Could not create purchase folder for $resolvedName; delivering to Received Items.",
                typedReason = SessionNoticeReason.InventoryMutationFailed(
                    InventoryMutationOp.CREATE_FOLDER,
                    e.message,
                ),
            ),
        )
        baseFolder
    }
}

/**
 * Rename or update description on a modifiable object (`ObjectName` / `ObjectDescription`).
 */
internal fun renameSceneObjectMetadata(
    session: ViewerSession,
    localId: Long,
    name: String,
    description: String,
) {
    val _ = renameSceneObjectMetadataResult(session, localId, name, description)
}

internal fun renameSceneObjectMetadataResult(
    session: ViewerSession,
    localId: Long,
    name: String,
    description: String,
): SessionActionResult = with(session) {
    requireConnected()
    val decision = worldInteractionRlvaGate.requireRlvaEditAllowedDecision(localId = localId)
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return@with SessionActionResult.BlockedByRlva(
            reason = decision.reason,
            typedReason = decision.typedReason,
        )
    }
    val cleanName = name.trim().take(63)
    val cleanDesc = description.trim().take(127)
    if (cleanName.isNotEmpty()) {
        circuit!!.send(Messages.objectName(agentId, sessionId, localId, cleanName))
    }
    circuit!!.send(Messages.objectDescription(agentId, sessionId, localId, cleanDesc))
    scene.get(localId)?.fullId?.let { oid ->
        if (cleanName.isNotEmpty()) {
            names[oid] = cleanName
            knownNamesDirty.set(false)
            _knownNames.value = names.toMap()
        }
        val _ = objectPropertiesBacking.compute(oid) { _, cur ->
            if (cur == null) {
                ObjectPropertiesInfo(
                    objectId = oid,
                    name = cleanName,
                    description = cleanDesc,
                )
            } else {
                cur.copy(name = cleanName.ifEmpty { cur.name }, description = cleanDesc)
            }
        }
        objectPropertiesDirty.set(false)
        _objectProperties.value = objectPropertiesBacking.toMap()
    }
    system(SystemChatReason.UpdatedObjectMetadata)
    SessionActionResult.Executed
}

/** Request full `ObjectProperties` (Medium 9) metadata for [localId] via `ObjectSelect` (Low 110). */
internal fun ViewerSession.inspectObjectImpl(localId: Long) {
    requireConnected()
    circuit!!.send(Messages.objectSelect(agentId, sessionId, listOf(localId)))
}

internal fun ViewerSession.deselectObjectImpl(localId: Long) {
    if (_state.value != ConnectionState.CONNECTED) return
    circuit?.send(Messages.objectDeselect(agentId, sessionId, listOf(localId)))
}

/** Rename or update description on a modifiable object (`ObjectName` / `ObjectDescription`). */
internal fun ViewerSession.renameObjectImpl(localId: Long, name: String, description: String) = renameSceneObjectMetadata(this, localId, name, description)

/** Rename or update description on a modifiable object and return its typed [SessionActionResult]. */
internal fun ViewerSession.renameObjectResultImpl(
    localId: Long,
    name: String,
    description: String,
): SessionActionResult = renameSceneObjectMetadataResult(this, localId, name, description)
