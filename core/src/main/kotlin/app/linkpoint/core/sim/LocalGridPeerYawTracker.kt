package app.linkpoint.core.sim

import app.linkpoint.core.net.Messages
import kotlin.math.abs

/**
 * Result of latching an incoming `AgentUpdate` packet yaw against a peer's physics state.
 */
internal data class LatchPacketYawResult(
    val physics: LocalSimPhysics.AvatarPhysicsState,
    val packetYawChanged: Boolean,
)

/**
 * Tracks client-supplied `AgentUpdate` yaw for a [LocalGridServer] peer.
 *
 * While an avatar is seated, passive camera/body yaw changes are deferred in [pendingSeatedYaw]
 * without mutating [lastPacketYaw] or spinning the seated avatar. When the avatar stands up,
 * [reconcileSeatingTransition] applies any deferred heading so subsequent movement immediately
 * follows the current view direction.
 */
internal class LocalGridPeerYawTracker {
    var lastPacketYaw: Float = 0f
        private set
    var hasPacketYaw: Boolean = false
        private set
    var yawDirty: Boolean = false
        private set
    var pendingSeatedYaw: Float? = null
        private set

    fun resetForSpawn() {
        hasPacketYaw = false
        pendingSeatedYaw = null
    }

    fun resetForSit() {
        yawDirty = false
        pendingSeatedYaw = null
    }

    fun resetForTeleport(targetYaw: Float) {
        yawDirty = false
        lastPacketYaw = targetYaw
        hasPacketYaw = true
        pendingSeatedYaw = null
    }

    fun clearDirty() {
        yawDirty = false
    }

    fun consumeDirty(): Boolean {
        val dirty = yawDirty
        yawDirty = false
        return dirty
    }

    fun latchPacketYaw(
        packetYaw: Float,
        physics: LocalSimPhysics.AvatarPhysicsState,
    ): LatchPacketYawResult {
        val packetYawChanged = if (hasPacketYaw) {
            abs(Messages.wrapAngle(packetYaw - lastPacketYaw)) > YAW_EPSILON
        } else {
            abs(Messages.wrapAngle(packetYaw - physics.yaw)) > YAW_EPSILON
        }
        val updatedPhysics = if (physics.isSeated) {
            pendingSeatedYaw = if (packetYawChanged) packetYaw else null
            physics
        } else if (!hasPacketYaw || packetYawChanged) {
            if (abs(Messages.wrapAngle(packetYaw - physics.yaw)) > YAW_EPSILON) {
                yawDirty = true
            }
            lastPacketYaw = packetYaw
            hasPacketYaw = true
            physics.copy(yaw = packetYaw)
        } else {
            physics
        }
        return LatchPacketYawResult(
            physics = updatedPhysics,
            packetYawChanged = packetYawChanged,
        )
    }

    fun reconcileSeatingTransition(
        prev: LocalSimPhysics.AvatarPhysicsState,
        next: LocalSimPhysics.AvatarPhysicsState,
    ): LocalSimPhysics.AvatarPhysicsState {
        if (prev.isSeated && !next.isSeated) {
            val pendingYaw = pendingSeatedYaw
            pendingSeatedYaw = null
            if (pendingYaw != null) {
                lastPacketYaw = pendingYaw
                hasPacketYaw = true
                return next.copy(yaw = pendingYaw)
            }
        } else if (!prev.isSeated && next.isSeated) {
            pendingSeatedYaw = null
        }
        return next
    }

    private companion object {
        const val YAW_EPSILON = 1e-4f
    }
}
