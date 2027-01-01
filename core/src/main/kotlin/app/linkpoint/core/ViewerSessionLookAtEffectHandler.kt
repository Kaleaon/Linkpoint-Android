package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.LOOKAT_TARGET_EXPIRY_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_TRACKED_LOOKAT_TARGETS
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Update outgoing LookAt privacy policy and immediately sync to the simulator when connected. */
internal fun ViewerSession.setLookAtPrivacyPolicyImpl(policy: LookAtPrivacyPolicy) {
    if (_lookAtPrivacyPolicy.value == policy) return
    _lookAtPrivacyPolicy.value = policy
    if (_state.value == ConnectionState.CONNECTED) {
        sendAgentUpdate()
    }
}

/** Record incoming `ViewerEffect` `EffectLookAt` and `EffectPointAt` blocks with bounded storage and staleness eviction. */
internal fun ViewerSession.onViewerEffect(m: Incoming.ViewerEffect) {
    val now = clock()
    var lookAtChanged = false
    synchronized(lookAtTargetsLock) {
        if (pruneExpiredLookAtTargetsLocked(now)) {
            lookAtChanged = true
        }
        for (effect in m.effects) {
            if (effect.type != app.linkpoint.core.net.ViewerEffectType.LOOK_AT) continue
            val lookAt = effect.lookAt ?: continue
            if (lookAt.lookAtType == app.linkpoint.core.net.LookAtTargetType.CLEAR ||
                lookAt.lookAtType == app.linkpoint.core.net.LookAtTargetType.NONE
            ) {
                if (lookAtTargetsBySource.remove(lookAt.sourceId) != null) {
                    lookAtChanged = true
                }
            } else {
                lookAtTargetsBySource.remove(lookAt.sourceId)
                lookAtTargetsBySource[lookAt.sourceId] = LookAtTargetState(
                    sourceId = lookAt.sourceId,
                    targetId = lookAt.targetId,
                    targetOffsetX = lookAt.targetOffsetX,
                    targetOffsetY = lookAt.targetOffsetY,
                    targetOffsetZ = lookAt.targetOffsetZ,
                    lookAtType = lookAt.lookAtType,
                    colorArgb = effect.colorArgb,
                    updatedAtMs = now,
                )
                while (lookAtTargetsBySource.size > MAX_TRACKED_LOOKAT_TARGETS) {
                    val oldestKey = lookAtTargetsBySource.keys.firstOrNull() ?: break
                    lookAtTargetsBySource.remove(oldestKey)
                }
                lookAtChanged = true
            }
        }
        if (lookAtChanged) {
            _lookAtTargets.value = lookAtTargetsBySource.values.toList()
        }
    }
    onViewerEffectPointAt(m, now)
}

/** Remove expired incoming LookAt targets older than [LOOKAT_TARGET_EXPIRY_MS]. */
internal fun ViewerSession.pruneExpiredLookAtTargetsImpl(nowMs: Long = this@pruneExpiredLookAtTargetsImpl.clock()) {
    synchronized(lookAtTargetsLock) {
        if (pruneExpiredLookAtTargetsLocked(nowMs)) {
            _lookAtTargets.value = lookAtTargetsBySource.values.toList()
        }
    }
}

private fun ViewerSession.pruneExpiredLookAtTargetsLocked(nowMs: Long): Boolean {
    if (lookAtTargetsBySource.isEmpty()) return false
    val iter = lookAtTargetsBySource.entries.iterator()
    var removed = false
    while (iter.hasNext()) {
        val entry = iter.next()
        if (nowMs - entry.value.updatedAtMs > LOOKAT_TARGET_EXPIRY_MS) {
            iter.remove()
            removed = true
        }
    }
    return removed
}

internal fun ViewerSession.clearLookAtTargets() {
    synchronized(lookAtTargetsLock) {
        if (lookAtTargetsBySource.isNotEmpty()) {
            lookAtTargetsBySource.clear()
        }
        if (_lookAtTargets.value.isNotEmpty()) {
            _lookAtTargets.value = emptyList()
        }
    }
}

internal fun ViewerSession.buildOutgoingLookAtPacket(
    agentId: UUID,
    sessionId: UUID,
): Outgoing? {
    val fallbackPos = _agentPosition.value ?: Vec3(128f, 128f, 30f)
    val spec = agentUpdateCoordinator.resolveOutgoingLookAt(
        selfId = agentId,
        fallbackPosition = fallbackPos,
        bodyYaw = bodyYaw,
        regionHandle = currentRootRegionHandle(),
        lookAtPrivacy = _lookAtPrivacyPolicy.value,
        mouselook = (controlFlags and AgentControl.MOUSELOOK) != 0L,
    ) ?: return null
    return Messages.viewerEffectLookAt(
        agentId = agentId,
        sessionId = sessionId,
        effectId = lookAtEffectId,
        sourceId = spec.sourceId,
        targetId = spec.targetId,
        targetOffsetX = spec.targetOffsetX,
        targetOffsetY = spec.targetOffsetY,
        targetOffsetZ = spec.targetOffsetZ,
        lookAtType = spec.lookAtType,
    )
}
