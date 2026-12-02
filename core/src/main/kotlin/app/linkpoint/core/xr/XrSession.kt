package app.linkpoint.core.xr

/**
 * Runtime probe + session state machine for the Phase 6 OpenXR spike
 * (design §9, session 274) — pure Kotlin, no Android imports, no native
 * code. The controller owns no native handle: the native session (bridge
 * step 2, device-gated) attaches behind it on a device. Probe failures are
 * latched as state, never thrown — the oracle's rule (XR-NOTES.md:
 * `loadLibraries` latches every failure and reports it as state).
 */
sealed interface XrProbeResult {
    /** A runtime answered; [runtimeName] is the cached system name. */
    data class Present(val runtimeName: String) : XrProbeResult

    /**
     * No runtime answered. [xrResult] is the native probe's `XrResult`
     * code when one ran, null when no native probe ran — null means "no
     * code reported", never an invented one.
     */
    data class Absent(val reason: String, val xrResult: Int?) : XrProbeResult

    /** The loader itself could not be loaded. */
    data class LoaderMissing(val reason: String) : XrProbeResult
}

/** The probe surface the native bridge implements (`nativeProbeRuntime`). */
fun interface XrRuntimeProbe {
    fun probe(): XrProbeResult
}

/**
 * The honest degrade: no loader, no runtime — the Kotlin form of the
 * oracle's probe behaviour (XR-NOTES.md: on non-XR devices the probe
 * returns a non-zero `XrResult` and the activity shows "No XR runtime
 * found" with a Back button, never a crash).
 */
object NoRuntimeXrProbe : XrRuntimeProbe {
    override fun probe(): XrProbeResult =
        XrProbeResult.Absent("No XR runtime found on this device", null)
}

/** Session lifecycle states. Only the edges in [XrSessionController] exist. */
enum class XrSessionState {
    IDLE,
    PROBING,
    NO_RUNTIME,
    READY,
    SESSION_RUNNING,
    SESSION_STOPPED,
    ERROR,
}

/**
 * The session state machine. Legal edges:
 * `IDLE --probeRuntime()--> PROBING --> READY | NO_RUNTIME | ERROR`,
 * `READY --beginSession()--> SESSION_RUNNING`,
 * `SESSION_RUNNING --endSession()--> SESSION_STOPPED`,
 * `NO_RUNTIME | SESSION_STOPPED | ERROR --reset()--> IDLE`.
 * Anything else throws `IllegalStateException`. A probe that throws is
 * latched as `ERROR` (with [lastError]) instead of propagating.
 */
class XrSessionController(private val probe: XrRuntimeProbe) {

    var state: XrSessionState = XrSessionState.IDLE
        private set

    /** Runtime name from the last successful probe, null before / after a reset. */
    var runtimeName: String? = null
        private set

    /** The probe exception that put the controller in `ERROR`, if any. */
    var lastError: Throwable? = null
        private set

    fun probeRuntime() {
        check(state == XrSessionState.IDLE) { "probeRuntime() requires IDLE, was $state" }
        state = XrSessionState.PROBING
        try {
            when (val result = probe.probe()) {
                is XrProbeResult.Present -> {
                    runtimeName = result.runtimeName
                    state = XrSessionState.READY
                }
                is XrProbeResult.Absent, is XrProbeResult.LoaderMissing -> {
                    runtimeName = null
                    state = XrSessionState.NO_RUNTIME
                }
            }
        } catch (t: Throwable) {
            lastError = t
            state = XrSessionState.ERROR
        }
    }

    fun beginSession() {
        check(state == XrSessionState.READY) { "beginSession() requires READY, was $state" }
        state = XrSessionState.SESSION_RUNNING
    }

    fun endSession() {
        check(state == XrSessionState.SESSION_RUNNING) {
            "endSession() requires SESSION_RUNNING, was $state"
        }
        state = XrSessionState.SESSION_STOPPED
    }

    fun reset() {
        check(
            state == XrSessionState.NO_RUNTIME ||
                state == XrSessionState.SESSION_STOPPED ||
                state == XrSessionState.ERROR,
        ) { "reset() requires NO_RUNTIME, SESSION_STOPPED or ERROR, was $state" }
        state = XrSessionState.IDLE
        runtimeName = null
        lastError = null
    }
}
