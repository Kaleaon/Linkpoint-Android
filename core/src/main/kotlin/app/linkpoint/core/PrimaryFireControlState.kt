package app.linkpoint.core

import app.linkpoint.core.net.AgentControl
import java.util.concurrent.atomic.AtomicReference

/**
 * Lock-free atomic state holder for primary fire button hold and release-pulse tracking.
 *
 * Isolates primary fire edge state (`LBUTTON_DOWN` / `ML_LBUTTON_DOWN` and one-shot
 * `LBUTTON_UP` / `ML_LBUTTON_UP` pulses) from locomotion `controlFlags` so Auto-Pilot
 * ticks never clobber held fire and `effectiveControlFlags()` can drain release pulses
 * atomically under `agentUpdateSendLock` without acquiring `autoPilotLock`.
 */
internal class PrimaryFireControlState {
    private data class Snapshot(
        val held: Boolean = false,
        val mouselook: Boolean = false,
        val pendingUpFlags: Long = 0L,
    )

    private val state = AtomicReference(Snapshot())

    /** True while the user is actively holding primary fire. */
    val isHeld: Boolean
        get() = state.get().held

    /**
     * Updates primary fire state from a manual input dispatch.
     *
     * When primary fire is already held and [mouselook] changes, atomically switches the active
     * down bit mode, queues the previous mode's release pulse, and clears the new mode's up bit.
     *
     * @return `true` if the held state or active mouselook mode transitioned, `false` otherwise.
     */
    fun update(pressed: Boolean, mouselook: Boolean): Boolean {
        while (true) {
            val cur = state.get()
            val next = if (pressed) {
                if (cur.held) {
                    if (cur.mouselook != mouselook) {
                        transitionHeldMode(cur, mouselook)
                    } else {
                        val activeUpFlag = if (mouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
                        val cleanedPendingUp = cur.pendingUpFlags and activeUpFlag.inv()
                        if (cleanedPendingUp == cur.pendingUpFlags) return false
                        cur.copy(pendingUpFlags = cleanedPendingUp)
                    }
                } else {
                    Snapshot(held = true, mouselook = mouselook, pendingUpFlags = 0L)
                }
            } else if (cur.held) {
                val upFlag = if (cur.mouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
                Snapshot(held = false, mouselook = false, pendingUpFlags = cur.pendingUpFlags or upFlag)
            } else {
                return false
            }
            if (state.compareAndSet(cur, next)) {
                return next.held != cur.held || next.mouselook != cur.mouselook
            }
        }
    }

    /**
     * Synchronizes mouselook mode for an already-held primary fire press.
     *
     * When primary fire is held and [mouselook] differs from the active mode, atomically switches
     * the down mode, queues the previous mode's release pulse, and clears the new mode's up bit.
     *
     * @return `true` if a held primary fire transitioned modes, `false` when idle or unchanged.
     */
    fun syncMouselook(mouselook: Boolean): Boolean {
        while (true) {
            val cur = state.get()
            if (!cur.held || cur.mouselook == mouselook) {
                return false
            }
            val next = transitionHeldMode(cur, mouselook)
            if (state.compareAndSet(cur, next)) {
                return true
            }
        }
    }

    private fun transitionHeldMode(cur: Snapshot, mouselook: Boolean): Snapshot {
        val oldUpFlag = if (cur.mouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
        val newUpFlag = if (mouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
        return Snapshot(
            held = true,
            mouselook = mouselook,
            pendingUpFlags = (cur.pendingUpFlags and newUpFlag.inv()) or oldUpFlag,
        )
    }

    /**
     * Releases any held primary fire state (e.g. from `haltMovement`).
     *
     * When [emitUpPulse] is `true`, queues the matching button-up pulse if fire was held;
     * when `false` (e.g. disconnected), clears both held state and any pending button-up pulse.
     */
    fun release(emitUpPulse: Boolean) {
        while (true) {
            val cur = state.get()
            val next = if (cur.held) {
                val upFlags = if (emitUpPulse) {
                    val upFlag = if (cur.mouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
                    cur.pendingUpFlags or upFlag
                } else {
                    0L
                }
                Snapshot(held = false, mouselook = false, pendingUpFlags = upFlags)
            } else if (!emitUpPulse && cur.pendingUpFlags != 0L) {
                Snapshot(held = false, mouselook = false, pendingUpFlags = 0L)
            } else {
                return
            }
            if (state.compareAndSet(cur, next)) return
        }
    }

    /** Clears held fire state and drops any pending button-up pulses (teleport, disconnect, script control reset). */
    fun clear() {
        state.set(Snapshot())
    }

    /**
     * Composes the active fire-down bit (`LBUTTON_DOWN` or `ML_LBUTTON_DOWN`) and atomically
     * consumes any queued one-shot fire-up bits (`LBUTTON_UP` or `ML_LBUTTON_UP`).
     */
    fun consumeEffectiveFlags(): Long {
        while (true) {
            val cur = state.get()
            val downFlag = when {
                !cur.held -> 0L
                cur.mouselook -> AgentControl.ML_LBUTTON_DOWN
                else -> AgentControl.LBUTTON_DOWN
            }
            if (cur.pendingUpFlags == 0L) {
                return downFlag
            }
            val next = cur.copy(pendingUpFlags = 0L)
            if (state.compareAndSet(cur, next)) {
                return downFlag or cur.pendingUpFlags
            }
        }
    }
}
