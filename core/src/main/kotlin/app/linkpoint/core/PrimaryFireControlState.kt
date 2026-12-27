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
     * @return `true` if the held state transitioned (press or release), `false` otherwise.
     */
    fun update(pressed: Boolean, mouselook: Boolean): Boolean {
        while (true) {
            val cur = state.get()
            val next = if (pressed) {
                if (cur.held) {
                    if (cur.pendingUpFlags == 0L) return false
                    cur.copy(pendingUpFlags = 0L)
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
                return next.held != cur.held
            }
        }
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
