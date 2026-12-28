package app.linkpoint.core

import app.linkpoint.core.net.Messages
import java.util.UUID

/**
 * Tracks animation UUIDs started locally by Linkpoint (`ClientAoController`, `PoseStandController`,
 * local typing overrides, gestures, and manual inventory playback) so simulator `AvatarAnimation`
 * echoes with `NULL_UUID` or `selfId` sources are never misclassified as server-side
 * `llSetAnimationOverride` conflicts.
 */
internal class LocalAnimationTracker {
    private val lock = Any()
    private val activeLocal = LinkedHashSet<UUID>()
    private val confirmedInSimulator = HashSet<UUID>()
    private val pendingStop = HashSet<UUID>()

    fun recordUpdates(updates: List<Pair<UUID, Boolean>>) {
        if (updates.isEmpty()) return
        synchronized(lock) {
            for ((animId, start) in updates) {
                if (animId == Messages.NULL_UUID) continue
                if (start) {
                    val _ = activeLocal.add(animId)
                    val _ = pendingStop.remove(animId)
                } else {
                    val _ = activeLocal.remove(animId)
                    val _ = confirmedInSimulator.remove(animId)
                    val _ = pendingStop.add(animId)
                }
            }
        }
    }

    fun recordUpdate(animId: UUID, start: Boolean) {
        if (animId == Messages.NULL_UUID) return
        synchronized(lock) {
            if (start) {
                val _ = activeLocal.add(animId)
                val _ = pendingStop.remove(animId)
            } else {
                val _ = activeLocal.remove(animId)
                val _ = confirmedInSimulator.remove(animId)
                val _ = pendingStop.add(animId)
            }
        }
    }

    fun reconcileSimulatorAnimations(activeSimulatorAnims: Set<UUID>) {
        synchronized(lock) {
            if (pendingStop.isNotEmpty()) {
                val _ = pendingStop.retainAll(activeSimulatorAnims)
            }
            if (activeLocal.isNotEmpty()) {
                val iter = activeLocal.iterator()
                while (iter.hasNext()) {
                    val id = iter.next()
                    if (id in activeSimulatorAnims) {
                        val _ = confirmedInSimulator.add(id)
                    } else if (id in confirmedInSimulator) {
                        iter.remove()
                        val _ = confirmedInSimulator.remove(id)
                    }
                }
            }
        }
    }

    fun snapshot(): Set<UUID> = synchronized(lock) {
        if (activeLocal.isEmpty() && pendingStop.isEmpty()) {
            emptySet()
        } else {
            HashSet<UUID>(activeLocal.size + pendingStop.size).apply {
                addAll(activeLocal)
                addAll(pendingStop)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            activeLocal.clear()
            confirmedInSimulator.clear()
            pendingStop.clear()
        }
    }
}
