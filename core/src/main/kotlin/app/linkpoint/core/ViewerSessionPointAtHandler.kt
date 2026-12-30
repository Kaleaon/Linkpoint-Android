package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_TRACKED_POINTAT_TARGETS
import app.linkpoint.core.ViewerSession.Companion.POINTAT_MIN_SEND_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.POINTAT_TARGET_EXPIRY_MS
import app.linkpoint.core.net.DEFAULT_VIEWER_EFFECT_COLOR_ARGB
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.net.ViewerEffectType
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Update outgoing PointAt privacy policy and immediately send CLEAR when opting out while connected. */
internal fun ViewerSession.setPrivatePointAtTargetImpl(enabled: Boolean) {
    val wasPrivate = _privatePointAtTarget.value
    if (wasPrivate == enabled) return
    _privatePointAtTarget.value = enabled
    if (enabled) {
        val c = circuit
        val aid = agentIdBacking
        val sid = sessionIdBacking
        synchronized(outgoingPointAtLock) {
            hasActiveOutgoingPointAt = false
            lastPointAtSentAtMs = clock()
        }
        if (c != null && aid != null && sid != null) {
            c.send(
                Messages.viewerEffectPointAt(
                    agentId = aid,
                    sessionId = sid,
                    effectId = pointAtEffectId,
                    sourceId = aid,
                    targetId = Messages.NULL_UUID,
                    targetOffsetX = 0.0,
                    targetOffsetY = 0.0,
                    targetOffsetZ = 0.0,
                    pointAtType = PointAtTargetType.CLEAR,
                ),
            )
        }
    }
}

/**
 * Update local selection-beam target preview and broadcast a 4 Hz throttled `EffectPointAt` packet
 * when connected and `PrivatePointAtTarget` is disabled. Returns true when a UDP packet was sent.
 */
internal fun ViewerSession.setPointAtTargetImpl(
    targetId: UUID,
    targetOffset: Vec3 = Vec3.ZERO,
    pointAtType: Int = PointAtTargetType.SELECT,
    force: Boolean = false,
): Boolean {
    if (pointAtType == PointAtTargetType.CLEAR || pointAtType == PointAtTargetType.NONE) {
        return clearPointAtTargetImpl(force = force)
    }
    val now = clock()
    val aid = agentIdBacking
    if (aid != null) {
        synchronized(pointAtTargetsLock) {
            val _ = pruneExpiredPointAtTargetsLocked(now)
            pointAtTargetsBySource.remove(aid)
            pointAtTargetsBySource[aid] = PointAtTargetState(
                sourceId = aid,
                targetId = targetId,
                targetOffsetX = targetOffset.x.toDouble(),
                targetOffsetY = targetOffset.y.toDouble(),
                targetOffsetZ = targetOffset.z.toDouble(),
                pointAtType = pointAtType,
                colorArgb = DEFAULT_VIEWER_EFFECT_COLOR_ARGB,
                updatedAtMs = now,
            )
            while (pointAtTargetsBySource.size > MAX_TRACKED_POINTAT_TARGETS) {
                val oldestKey = pointAtTargetsBySource.keys.firstOrNull() ?: break
                pointAtTargetsBySource.remove(oldestKey)
            }
            _pointAtTargets.value = pointAtTargetsBySource.values.toList()
        }
    }
    if (_privatePointAtTarget.value) {
        return false
    }
    val c = circuit ?: return false
    val selfAgentId = aid ?: return false
    val sid = sessionIdBacking ?: return false
    val shouldSend = synchronized(outgoingPointAtLock) {
        val elapsed = if (lastPointAtSentAtMs == Long.MIN_VALUE) Long.MAX_VALUE else now - lastPointAtSentAtMs
        if (!force && elapsed < POINTAT_MIN_SEND_INTERVAL_MS) {
            false
        } else {
            lastPointAtSentAtMs = now
            hasActiveOutgoingPointAt = true
            true
        }
    }
    if (!shouldSend) return false
    c.send(
        Messages.viewerEffectPointAt(
            agentId = selfAgentId,
            sessionId = sid,
            effectId = pointAtEffectId,
            sourceId = selfAgentId,
            targetId = targetId,
            targetOffsetX = targetOffset.x.toDouble(),
            targetOffsetY = targetOffset.y.toDouble(),
            targetOffsetZ = targetOffset.z.toDouble(),
            pointAtType = pointAtType,
        ),
    )
    return true
}

/**
 * Clear local selection-beam target preview and immediately send a `PointAtTargetType.CLEAR`
 * packet if an outgoing PointAt target was active (or [force] is true).
 */
internal fun ViewerSession.clearPointAtTargetImpl(force: Boolean = false): Boolean {
    val aid = agentIdBacking
    if (aid != null) {
        synchronized(pointAtTargetsLock) {
            if (pointAtTargetsBySource.remove(aid) != null) {
                _pointAtTargets.value = pointAtTargetsBySource.values.toList()
            }
        }
    }
    val shouldSendClear = synchronized(outgoingPointAtLock) {
        val hadActive = hasActiveOutgoingPointAt
        hasActiveOutgoingPointAt = false
        hadActive || force
    }
    if (!shouldSendClear || _privatePointAtTarget.value) return false
    val c = circuit ?: return false
    val selfAgentId = aid ?: return false
    val sid = sessionIdBacking ?: return false
    synchronized(outgoingPointAtLock) {
        lastPointAtSentAtMs = clock()
    }
    c.send(
        Messages.viewerEffectPointAt(
            agentId = selfAgentId,
            sessionId = sid,
            effectId = pointAtEffectId,
            sourceId = selfAgentId,
            targetId = Messages.NULL_UUID,
            targetOffsetX = 0.0,
            targetOffsetY = 0.0,
            targetOffsetZ = 0.0,
            pointAtType = PointAtTargetType.CLEAR,
        ),
    )
    return true
}

/** Record incoming `ViewerEffect` `EffectPointAt` blocks with bounded storage and staleness eviction. */
internal fun ViewerSession.onViewerEffectPointAt(
    m: Incoming.ViewerEffect,
    now: Long,
) {
    var pointAtChanged = false
    synchronized(pointAtTargetsLock) {
        if (pruneExpiredPointAtTargetsLocked(now)) {
            pointAtChanged = true
        }
        for (effect in m.effects) {
            if (effect.type != ViewerEffectType.POINT_AT) continue
            val pointAt = effect.pointAt ?: continue
            if (pointAt.pointAtType == PointAtTargetType.CLEAR ||
                pointAt.pointAtType == PointAtTargetType.NONE
            ) {
                if (pointAtTargetsBySource.remove(pointAt.sourceId) != null) {
                    pointAtChanged = true
                }
            } else {
                pointAtTargetsBySource.remove(pointAt.sourceId)
                pointAtTargetsBySource[pointAt.sourceId] = PointAtTargetState(
                    sourceId = pointAt.sourceId,
                    targetId = pointAt.targetId,
                    targetOffsetX = pointAt.targetOffsetX,
                    targetOffsetY = pointAt.targetOffsetY,
                    targetOffsetZ = pointAt.targetOffsetZ,
                    pointAtType = pointAt.pointAtType,
                    colorArgb = effect.colorArgb,
                    updatedAtMs = now,
                )
                while (pointAtTargetsBySource.size > MAX_TRACKED_POINTAT_TARGETS) {
                    val oldestKey = pointAtTargetsBySource.keys.firstOrNull() ?: break
                    pointAtTargetsBySource.remove(oldestKey)
                }
                pointAtChanged = true
            }
        }
        if (pointAtChanged) {
            _pointAtTargets.value = pointAtTargetsBySource.values.toList()
        }
    }
}

/** Remove expired incoming PointAt targets older than [POINTAT_TARGET_EXPIRY_MS]. */
internal fun ViewerSession.pruneExpiredPointAtTargetsImpl(nowMs: Long = this@pruneExpiredPointAtTargetsImpl.clock()) {
    synchronized(pointAtTargetsLock) {
        if (pruneExpiredPointAtTargetsLocked(nowMs)) {
            _pointAtTargets.value = pointAtTargetsBySource.values.toList()
        }
    }
}

private fun ViewerSession.pruneExpiredPointAtTargetsLocked(nowMs: Long): Boolean {
    if (pointAtTargetsBySource.isEmpty()) return false
    val iter = pointAtTargetsBySource.entries.iterator()
    var removed = false
    while (iter.hasNext()) {
        val entry = iter.next()
        if (nowMs - entry.value.updatedAtMs > POINTAT_TARGET_EXPIRY_MS) {
            iter.remove()
            removed = true
        }
    }
    return removed
}

internal fun ViewerSession.clearPointAtTargets() {
    synchronized(pointAtTargetsLock) {
        if (pointAtTargetsBySource.isNotEmpty()) {
            pointAtTargetsBySource.clear()
        }
        if (_pointAtTargets.value.isNotEmpty()) {
            _pointAtTargets.value = emptyList()
        }
    }
    synchronized(outgoingPointAtLock) {
        lastPointAtSentAtMs = Long.MIN_VALUE
        hasActiveOutgoingPointAt = false
    }
}
