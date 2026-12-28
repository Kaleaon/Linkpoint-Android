package app.linkpoint.core

import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received

internal val ViewerSession.simTelemetryLock: Any get() = socialState.simTelemetryLock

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
internal fun ViewerSession.dispatchRootCircuitMessage(source: Circuit, rx: Received) {
    if (rx.id == Msg.SimStats) {
        synchronized(simTelemetryLock) {
            if (circuit === source) onMessage(rx)
        }
    } else {
        onMessage(rx)
    }
}
