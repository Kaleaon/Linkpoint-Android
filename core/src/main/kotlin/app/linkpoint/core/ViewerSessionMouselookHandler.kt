package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AgentControl

/**
 * Updates `AgentControl.MOUSELOOK` in [controlFlags] and dispatches an `AgentUpdate` when
 * connected without cancelling active Auto-Pilot or disturbing directional/flight flags.
 */
internal fun ViewerSession.setMouselookImpl(active: Boolean) {
    val changed = synchronized(autoPilotLock) {
        val prevFlags = controlFlags
        val nextFlags = if (active) {
            prevFlags or AgentControl.MOUSELOOK
        } else {
            prevFlags and AgentControl.MOUSELOOK.inv()
        }
        controlFlags = nextFlags
        val mouselookChanged = nextFlags != prevFlags
        val fireChanged = primaryFireState.syncMouselook(active)
        mouselookChanged || fireChanged
    }
    if (changed && _state.value == ConnectionState.CONNECTED) {
        sendAgentUpdate()
    }
}

/**
 * Returns the preserved passive `AgentControl.FLY` and `AgentControl.MOUSELOOK` bitmask for
 * lifecycle resets that retain flight/mouselook state.
 */
internal fun ViewerSession.preservedFlightAndMouselookFlags(
    preserveFlight: Boolean,
    preserveMouselook: Boolean = true,
): Long {
    var flags = if (preserveFlight) AgentControl.FLY else 0L
    if (preserveMouselook && (controlFlags and AgentControl.MOUSELOOK) != 0L) {
        flags = flags or AgentControl.MOUSELOOK
    }
    return flags
}
