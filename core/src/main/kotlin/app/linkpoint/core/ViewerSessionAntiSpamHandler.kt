package app.linkpoint.core

import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardSpamChannel
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Optional unified GriefGuard coordinator used for communication anti-spam gating. */
var ViewerSession.griefGuard: GriefGuardCoordinator?
    get() = worldState.griefGuard
    set(value) {
        worldState.griefGuard = value
    }

internal fun ViewerSession.isChatBlockedByAntiSpam(m: Incoming.ChatFromSimulator): Boolean {
    if (m.sourceType == 0) return false
    val coordinator = worldState.griefGuard ?: return false
    val isObject = m.sourceType == 2
    val isLinden = !isObject && MuteListCodec.isLinden(m.fromName)
    val isWornHud = isObject && isWornHudObject(m.sourceId)
    val ownerId = if (isObject) {
        m.ownerId.takeIf { it != MuteListCodec.NULL_UUID }
            ?: scene.findByFullId(m.sourceId)?.ownerId
    } else {
        null
    }
    val pos = Vec3(
        m.position.getOrElse(0) { 0f },
        m.position.getOrElse(1) { 0f },
        m.position.getOrElse(2) { 0f },
    )
    return coordinator.recordCommunicationEvent(
        channel = GriefGuardSpamChannel.CHAT,
        sourceId = m.sourceId,
        ownerId = ownerId,
        sourceName = m.fromName.takeIf { it.isNotBlank() },
        ownerName = ownerId?.let { names[it] },
        isObject = isObject,
        isWornHud = isWornHud,
        isSystemMessage = false,
        isLinden = isLinden,
        messageText = m.message,
        position = pos,
    ).blocked
}

internal fun ViewerSession.isInstantMessageBlockedByAntiSpam(
    m: Incoming.InstantMessage,
    channel: GriefGuardSpamChannel,
    includeNewlineCheck: Boolean,
): Boolean {
    val coordinator = worldState.griefGuard ?: return false
    val isObject = m.dialog == ImDialog.MESSAGE_FROM_OBJECT || m.dialog == ImDialog.TASK_INVENTORY_OFFERED
    val isLinden = !isObject && MuteListCodec.isLinden(m.fromName)
    val isWornHud = isObject && isWornHudObject(m.fromAgentId)
    val ownerId = if (isObject) {
        scene.findByFullId(m.fromAgentId)?.ownerId?.takeIf { it != Messages.NULL_UUID }
    } else {
        null
    }
    return coordinator.recordCommunicationEvent(
        channel = channel,
        sourceId = m.fromAgentId,
        ownerId = ownerId,
        sourceName = m.fromName.takeIf { it.isNotBlank() },
        ownerName = ownerId?.let { names[it] },
        isObject = isObject,
        isWornHud = isWornHud,
        isSystemMessage = false,
        isLinden = isLinden,
        messageText = if (includeNewlineCheck) m.message else null,
    ).blocked
}

internal fun ViewerSession.isScriptDialogBlockedByAntiSpam(
    objectId: UUID,
    ownerId: UUID?,
    objectName: String,
    ownerName: String,
): Boolean {
    val coordinator = worldState.griefGuard ?: return false
    val resolvedOwnerId = ownerId?.takeIf { it != Messages.NULL_UUID }
        ?: scene.findByFullId(objectId)?.ownerId?.takeIf { it != Messages.NULL_UUID }
    return coordinator.recordCommunicationEvent(
        channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
        sourceId = objectId,
        ownerId = resolvedOwnerId,
        sourceName = objectName.takeIf { it.isNotBlank() },
        ownerName = ownerName.takeIf { it.isNotBlank() } ?: resolvedOwnerId?.let { names[it] },
        isObject = true,
        isWornHud = isWornHudObject(objectId),
        isSystemMessage = false,
        isLinden = false,
        messageText = null,
    ).blocked
}
