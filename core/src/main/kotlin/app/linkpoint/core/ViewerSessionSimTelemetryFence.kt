package app.linkpoint.core

import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received

/**
 * Sim-telemetry circuit fence for [ViewerSession], extracted verbatim
 * from the class body as extension functions so the class file stays
 * within its shrinking file-size ratchet budget. The lock itself stays
 * a member (`simTelemetryLock`); these functions synchronize on it
 * exactly as the former member functions did.
 */
internal fun ViewerSession.clearSimTelemetry() {
    synchronized(simTelemetryLock) {
        lastSimTelemetryEmitAtMs = 0L
        _simTelemetry.value = SimTelemetry()
    }
}

/** Change the root simulator and reset its stats atomically with respect to SimStats delivery. */
internal fun ViewerSession.replaceCircuitAndResetTelemetry(replacement: Circuit?) {
    synchronized(simTelemetryLock) {
        circuit = replacement
        clearSimTelemetry()
    }
}

internal fun ViewerSession.clearCircuitAndTelemetryIfCurrent(expected: Circuit) {
    synchronized(simTelemetryLock) {
        if (circuit === expected) replaceCircuitAndResetTelemetry(null)
    }
}

/** Only SimStats needs this fence; all other packets retain their existing dispatch behavior. */
internal fun ViewerSession.dispatchRootCircuitMessage(
    source: Circuit,
    rx: Received,
    allowMovementRetry: Boolean = true,
) {
    if (rx.id == Msg.SimStats) {
        synchronized(simTelemetryLock) {
            if (circuit === source) onMessage(rx, allowMovementRetry = allowMovementRetry, sourceCircuit = source)
        }
    } else {
        onMessage(rx, allowMovementRetry = allowMovementRetry, sourceCircuit = source)
    }
}
