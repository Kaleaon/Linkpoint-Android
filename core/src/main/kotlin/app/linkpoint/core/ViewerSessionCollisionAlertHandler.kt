package app.linkpoint.core

import app.linkpoint.core.model.MeanCollisionEntry
import app.linkpoint.core.model.MeanCollisionEvent
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.flow.update
import java.util.Locale

internal fun ViewerSession.pruneExpiredMeanCollisionCooldowns(nowMs: Long = clock()) {
    val _ = meanCollisionCooldowns.removeWhere { _, lastAlertAt ->
        nowMs - lastAlertAt >= meanCollisionCooldownMs
    }
}

internal fun ViewerSession.onMeanCollisionAlert(collisions: List<MeanCollisionEntry>) {
    if (collisions.isEmpty()) return
    val missingNames = collisions
        .map { it.perpetratorId }
        .filter { it != Messages.NULL_UUID && !names.containsKey(it) }
        .distinct()
    if (missingNames.isNotEmpty()) {
        requestNames(missingNames)
    }
    val now = clock()
    pruneExpiredMeanCollisionCooldowns(now)
    val recorded = ArrayList<MeanCollisionEvent>(collisions.size)
    for (entry in collisions) {
        val perpetratorId = entry.perpetratorId.takeIf { it != Messages.NULL_UUID }
        val resolvedName = perpetratorId
            ?.let { names[it] }
            ?.takeIf { it.isNotBlank() }
        recorded += MeanCollisionEvent(
            id = nextId(),
            perpetratorId = entry.perpetratorId,
            perpetratorName = resolvedName,
            timeSeconds = entry.timeSeconds,
            magnitude = entry.magnitude,
            type = entry.type,
            rawType = entry.rawType,
            receivedAtMs = now,
        )
        val perpetratorName = resolvedName.orEmpty()
        val isObjectPerpetrator = perpetratorId != null && scene.findByFullId(perpetratorId)?.isAvatar == false
        val exemptLinden = !isObjectPerpetrator && MuteListCodec.isLinden(perpetratorName)
        if (!exemptLinden && isMuted(perpetratorId, perpetratorName)) continue
        val key = entry.perpetratorId to entry.rawType
        val lastAlertAt = meanCollisionCooldowns[key]
        if (lastAlertAt == null || now - lastAlertAt >= meanCollisionCooldownMs) {
            meanCollisionCooldowns[key] = now
            val actor = resolvedName ?: "Someone"
            val formattedMag = String.format(Locale.US, "%.1f", entry.magnitude)
            onAlertMessage(
                message = "$actor ${entry.type.description} (magnitude $formattedMag).",
                modal = false,
                senderName = perpetratorName,
                senderId = perpetratorId,
                senderIsObject = isObjectPerpetrator,
            )
        }
    }
    _meanCollisions.update { existing ->
        (existing + recorded).takeLast(MAX_MEAN_COLLISIONS)
    }
    for (event in recorded) {
        recordCombatCollisionInternal(event)
    }
}
