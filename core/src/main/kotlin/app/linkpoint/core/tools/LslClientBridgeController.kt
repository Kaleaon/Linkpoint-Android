package app.linkpoint.core.tools

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Connection lifecycle for the Firestorm-compatible LSL Client Bridge. */
enum class LslBridgeConnectionState {
    /** No active session or bridge integration disabled. */
    DISCONNECTED,

    /** Handshake probe sent on the negative bridge channel; awaiting owner-verified `llOwnerSay` reply. */
    CONNECTING,

    /** Owner-verified LSL bridge attachment responded and is ready for assist commands. */
    CONNECTED,

    /** Bridge cannot operate (e.g. scripts disabled on the parcel or no bridge attachment responded). */
    UNAVAILABLE,
}

/** Reason why [LslBridgeConnectionState.UNAVAILABLE] or [LslBridgeConnectionState.DISCONNECTED] is reported. */
enum class LslBridgeUnavailableReason {
    NO_SCRIPT_PARCEL,
    NO_BRIDGE_DETECTED,
    HANDSHAKE_TIMEOUT,
    DISCONNECTED,
}

/** Persistent user configuration for the LSL Client Bridge and its movement assists. */
data class LslBridgeConfig(
    /** Auto-connect to worn Firestorm or Linkpoint LSL Bridge attachments on login. */
    val enabled: Boolean = true,
    /** Enable high-altitude Flight Assist boost above the ~200m simulator ceiling up to 4096m. */
    val flightAssistEnabled: Boolean = false,
    /** Boost speed multiplier passed to `lslFlightAssist` (clamped to 0.5..5.0). */
    val flightAssistBoostSpeed: Float = 1.0f,
    /** Anchor avatar position via `llMoveToTarget` to resist physical griefing pushes. */
    val moveLockEnabled: Boolean = false,
    /** Temporarily release MoveLock while intentional directional movement occurs, then re-lock on stop. */
    val moveLockAutoRelease: Boolean = true,
) {
    fun normalized(): LslBridgeConfig = copy(
        flightAssistBoostSpeed = flightAssistBoostSpeed.coerceIn(MIN_BOOST_SPEED, MAX_BOOST_SPEED),
    )

    companion object {
        const val MIN_BOOST_SPEED = 0.5f
        const val MAX_BOOST_SPEED = 5.0f
    }
}

/** Observable state snapshot for World HUD, Settings, and diagnostics. */
data class LslBridgeStatusSnapshot(
    val enabled: Boolean = true,
    val connectionState: LslBridgeConnectionState = LslBridgeConnectionState.DISCONNECTED,
    val unavailableReason: LslBridgeUnavailableReason? = null,
    val bridgeChannel: Int? = null,
    val bridgeObjectId: UUID? = null,
    val bridgeObjectName: String? = null,
    val bridgeVersion: String? = null,
    val parcelAllowsScripts: Boolean = true,
    val flightAssistEnabled: Boolean = false,
    val flightAssistBoostActive: Boolean = false,
    val moveLockEnabled: Boolean = false,
    val moveLockActive: Boolean = false,
    val moveLockTemporarilyReleased: Boolean = false,
    val lastError: String? = null,
) {
    val isConnected: Boolean
        get() = connectionState == LslBridgeConnectionState.CONNECTED

    val isNoScriptParcel: Boolean
        get() = !parcelAllowsScripts || unavailableReason == LslBridgeUnavailableReason.NO_SCRIPT_PARCEL
}

/** Parsed inbound `llOwnerSay` protocol frame from a Firestorm- or Linkpoint-compatible LSL Bridge. */
internal sealed class ParsedBridgeFrame {
    data class Handshake(
        val version: String?,
        val bridgeUrl: String? = null,
    ) : ParsedBridgeFrame()

    data class MoveLockAck(val locked: Boolean) : ParsedBridgeFrame()

    data class FlightAssistAck(val active: Boolean) : ParsedBridgeFrame()

    data class AuthError(val detail: String?) : ParsedBridgeFrame()

    data object Ack : ParsedBridgeFrame()

    data object Malformed : ParsedBridgeFrame()
}

/**
 * Firestorm-compatible LSL Client Bridge controller for Linkpoint.
 *
 * Implements the deterministic negative-channel viewer-to-bridge protocol and `llOwnerSay`
 * bridge-to-viewer response filtering:
 * - Derives the bridge channel deterministically from the active agent UUID (always `< 0`, never `0`).
 * - Verifies that every incoming `llOwnerSay` bridge frame is owned by the active agent UUID before
 *   mutating bridge state so third-party objects cannot spoof bridge responses.
 * - Filters owner-owned bridge protocol frames out of local chat and overhead chat bubbles.
 * - Drives Flight Assist above the ~200m simulator flight ceiling up to 4096m while respecting
 *   RLVa `canFly()` and seated state.
 * - Drives throttled anti-push MoveLock commands with optional auto-release on intentional movement.
 * - Degrades gracefully on no-script parcels without interfering with normal `AgentControl.FLY`.
 */
class LslClientBridgeController(
    private val scope: CoroutineScope? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val commandThrottleMs: Long = DEFAULT_COMMAND_THROTTLE_MS,
    private val handshakeTimeoutMs: Long = DEFAULT_HANDSHAKE_TIMEOUT_MS,
    initialConfig: LslBridgeConfig = LslBridgeConfig(),
    private val onSendCommand: (channel: Int, message: String) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private val transactionCounter = AtomicInteger(1)

    private var config: LslBridgeConfig = initialConfig
    private var activeAgentId: UUID? = null
    private var bridgeChannel: Int? = null
    private var connectionState: LslBridgeConnectionState = LslBridgeConnectionState.DISCONNECTED
    private var unavailableReason: LslBridgeUnavailableReason? = null
    private var bridgeObjectId: UUID? = null
    private var bridgeObjectName: String? = null
    private var bridgeVersion: String? = null
    private var parcelAllowsScripts: Boolean = true
    private var flightAssistBoostActive: Boolean = false
    private var moveLockActive: Boolean = false
    private var moveLockTemporarilyReleased: Boolean = false
    private var lastError: String? = null

    // Tracked locomotion context for re-syncing on connect / config changes.
    private var lastKnownFlying: Boolean = false
    private var lastKnownSeated: Boolean = false
    private var lastKnownRlvaCanFly: Boolean = true
    private var lastKnownAltitudeMeters: Float? = null
    private var lastKnownMovingIntentionally: Boolean = false

    // Per-category throttle timestamps (milliseconds from clock()).
    private val lastCommandSentAtMs = HashMap<String, Long>()
    private var pendingFlightAssistTarget: Boolean? = null
    private var pendingMoveLockTarget: Boolean? = null
    private var handshakeTimeoutJob: Job? = null
    private var throttleFlushJob: Job? = null

    private val _status = MutableStateFlow(snapshotLocked())
    val status: StateFlow<LslBridgeStatusSnapshot> = _status.asStateFlow()

    /** Current configuration snapshot. */
    fun currentConfig(): LslBridgeConfig = synchronized(lock) { config }

    /** Update bridge configuration and apply immediate state transitions when connected. */
    fun updateConfig(newConfig: LslBridgeConfig) {
        val normalized = newConfig.normalized()
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            val prev = config
            config = normalized

            if (!normalized.enabled) {
                cancelTimersLocked()
                val disableCmds = buildList {
                    if (flightAssistBoostActive) {
                        queueOrBuildCommandLocked(CMD_FLIGHT_ASSIST, "lslFlightAssist|0", bypassThrottle = true)?.let(::add)
                        flightAssistBoostActive = false
                    }
                    if (moveLockActive) {
                        queueOrBuildCommandLocked(CMD_MOVELOCK, "lslMoveLock|0", bypassThrottle = true)?.let(::add)
                        moveLockActive = false
                    }
                }
                commandsToSend = disableCmds
                moveLockTemporarilyReleased = false
                pendingFlightAssistTarget = null
                pendingMoveLockTarget = null
                connectionState = LslBridgeConnectionState.DISCONNECTED
                unavailableReason = LslBridgeUnavailableReason.DISCONNECTED
                bridgeObjectId = null
                bridgeObjectName = null
                bridgeVersion = null
                lastError = null
                publishLocked()
            } else {
                val cmds = mutableListOf<Pair<Int, String>>()
                if (!prev.enabled && activeAgentId != null) {
                    beginHandshakeLocked(cmds)
                } else if (connectionState == LslBridgeConnectionState.CONNECTED) {
                    syncFlightAssistLocked(cmds)
                    syncMoveLockLocked(cmds)
                } else {
                    if (!normalized.flightAssistEnabled) {
                        flightAssistBoostActive = false
                    }
                    if (!normalized.moveLockEnabled) {
                        moveLockActive = false
                        moveLockTemporarilyReleased = false
                    }
                }
                commandsToSend = cmds
                publishLocked()
            }
        }
        dispatchCommands(commandsToSend)
    }

    /** Called when a session connects (or completes a region handoff) for [agentId]. */
    fun onSessionConnected(
        agentId: UUID,
        parcelAllowsScripts: Boolean = this.parcelAllowsScripts,
    ) {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            val agentChanged = activeAgentId != agentId
            activeAgentId = agentId
            bridgeChannel = deriveBridgeChannel(agentId)
            this.parcelAllowsScripts = parcelAllowsScripts
            if (agentChanged) {
                bridgeObjectId = null
                bridgeObjectName = null
                bridgeVersion = null
                flightAssistBoostActive = false
                moveLockActive = false
                moveLockTemporarilyReleased = false
                lastCommandSentAtMs.clear()
                pendingFlightAssistTarget = null
                pendingMoveLockTarget = null
            }
            if (!config.enabled) {
                connectionState = LslBridgeConnectionState.DISCONNECTED
                unavailableReason = LslBridgeUnavailableReason.DISCONNECTED
                publishLocked()
                return
            }
            val cmds = mutableListOf<Pair<Int, String>>()
            beginHandshakeLocked(cmds)
            commandsToSend = cmds
            publishLocked()
        }
        dispatchCommands(commandsToSend)
    }

    /** Manually trigger a bridge handshake probe (e.g., from HUD or Settings Reconnect button). */
    fun probeBridge(): Boolean {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        var started = false
        synchronized(lock) {
            if (!config.enabled || activeAgentId == null) {
                return false
            }
            val cmds = mutableListOf<Pair<Int, String>>()
            started = beginHandshakeLocked(cmds, forceProbe = true)
            commandsToSend = cmds
            publishLocked()
        }
        dispatchCommands(commandsToSend)
        return started
    }

    /** Called when an attached object name matching a Firestorm/Linkpoint LSL Bridge is observed. */
    fun onBridgeAttachmentDetected(
        objectId: UUID,
        objectName: String,
    ) {
        if (!isKnownBridgeObjectName(objectName)) return
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            if (!config.enabled || activeAgentId == null) return
            bridgeObjectId = objectId
            bridgeObjectName = objectName.trim()
            if (connectionState == LslBridgeConnectionState.UNAVAILABLE && parcelAllowsScripts) {
                val cmds = mutableListOf<Pair<Int, String>>()
                beginHandshakeLocked(cmds)
                commandsToSend = cmds
            }
            publishLocked()
        }
        dispatchCommands(commandsToSend)
    }

    /** Called when parcel script permissions change (e.g., entering or leaving a no-script parcel). */
    fun onParcelScriptsChanged(allowsScripts: Boolean) {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            if (parcelAllowsScripts == allowsScripts) return
            parcelAllowsScripts = allowsScripts
            if (!config.enabled || activeAgentId == null) {
                publishLocked()
                return
            }
            if (!allowsScripts) {
                cancelTimersLocked()
                connectionState = LslBridgeConnectionState.UNAVAILABLE
                unavailableReason = LslBridgeUnavailableReason.NO_SCRIPT_PARCEL
                flightAssistBoostActive = false
                moveLockActive = false
                moveLockTemporarilyReleased = false
                pendingFlightAssistTarget = null
                pendingMoveLockTarget = null
                publishLocked()
                return
            }
            // Scripts re-enabled on parcel: re-probe bridge automatically.
            val cmds = mutableListOf<Pair<Int, String>>()
            beginHandshakeLocked(cmds, forceProbe = true)
            commandsToSend = cmds
            publishLocked()
        }
        dispatchCommands(commandsToSend)
    }

    /** Called when handshake timeout elapses without a valid owner-verified reply. */
    fun onHandshakeTimeout() {
        synchronized(lock) {
            if (connectionState != LslBridgeConnectionState.CONNECTING) return
            connectionState = LslBridgeConnectionState.UNAVAILABLE
            unavailableReason = if (!parcelAllowsScripts) {
                LslBridgeUnavailableReason.NO_SCRIPT_PARCEL
            } else if (bridgeObjectId != null) {
                LslBridgeUnavailableReason.HANDSHAKE_TIMEOUT
            } else {
                LslBridgeUnavailableReason.NO_BRIDGE_DETECTED
            }
            publishLocked()
        }
    }

    /** Reset live session state on disconnect / logout while preserving user [LslBridgeConfig]. */
    fun onSessionDisconnected() {
        synchronized(lock) {
            cancelTimersLocked()
            activeAgentId = null
            bridgeChannel = null
            connectionState = LslBridgeConnectionState.DISCONNECTED
            unavailableReason = null
            bridgeObjectId = null
            bridgeObjectName = null
            bridgeVersion = null
            parcelAllowsScripts = true
            flightAssistBoostActive = false
            moveLockActive = false
            moveLockTemporarilyReleased = false
            lastError = null
            lastKnownFlying = false
            lastKnownSeated = false
            lastKnownRlvaCanFly = true
            lastKnownAltitudeMeters = null
            lastKnownMovingIntentionally = false
            lastCommandSentAtMs.clear()
            pendingFlightAssistTarget = null
            pendingMoveLockTarget = null
            publishLocked()
        }
    }

    /**
     * Inspect an incoming object `llOwnerSay` (`sourceType == 2 && chatType == 8`).
     *
     * Security & chat filtering rules:
     * - Non-bridge chat messages immediately return `false` so they pass through to local chat.
     * - Bridge protocol frames whose [ownerId] does NOT match the active agent UUID (or is null/zero)
     *   are rejected without mutating bridge state and return `false`.
     * - Owner-verified bridge protocol frames update handshake/assist state (or are safely ignored if
     *   malformed) and return `true` so they are suppressed from local chat and overhead bubbles.
     */
    fun handleOwnerSay(
        sourceId: UUID,
        fromName: String,
        ownerId: UUID?,
        message: String,
    ): Boolean {
        if (!isBridgeProtocolFrame(message)) return false

        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            val selfId = activeAgentId ?: return false
            if (!isAuthorizedOwner(ownerId, selfId)) {
                // Spoofed or non-owner script message: never alter bridge state.
                return false
            }
            if (!config.enabled) {
                // Still filter owner's own Firestorm bridge handshake chatter if bridge is worn,
                // or ignore safely without mutating disconnected state.
                return true
            }

            when (val parsed = parseBridgeFrame(message)) {
                is ParsedBridgeFrame.Handshake -> {
                    cancelHandshakeTimeoutLocked()
                    connectionState = if (parcelAllowsScripts) {
                        LslBridgeConnectionState.CONNECTED
                    } else {
                        LslBridgeConnectionState.UNAVAILABLE
                    }
                    unavailableReason = if (parcelAllowsScripts) null else LslBridgeUnavailableReason.NO_SCRIPT_PARCEL
                    bridgeObjectId = sourceId
                    bridgeObjectName = fromName.trim().ifEmpty { bridgeObjectName ?: DEFAULT_BRIDGE_NAME }
                    if (!parsed.version.isNullOrBlank()) {
                        bridgeVersion = parsed.version
                    }
                    lastError = null
                    if (connectionState == LslBridgeConnectionState.CONNECTED) {
                        val cmds = mutableListOf<Pair<Int, String>>()
                        syncFlightAssistLocked(cmds)
                        syncMoveLockLocked(cmds)
                        commandsToSend = cmds
                    }
                    publishLocked()
                }

                is ParsedBridgeFrame.MoveLockAck -> {
                    if (connectionState == LslBridgeConnectionState.CONNECTING && parcelAllowsScripts) {
                        cancelHandshakeTimeoutLocked()
                        connectionState = LslBridgeConnectionState.CONNECTED
                        unavailableReason = null
                        bridgeObjectId = sourceId
                        bridgeObjectName = fromName.trim().ifEmpty { bridgeObjectName ?: DEFAULT_BRIDGE_NAME }
                    }
                    moveLockActive = parsed.locked
                    if (!parsed.locked && !config.moveLockEnabled) {
                        moveLockTemporarilyReleased = false
                    }
                    lastError = null
                    publishLocked()
                }

                is ParsedBridgeFrame.FlightAssistAck -> {
                    if (connectionState == LslBridgeConnectionState.CONNECTING && parcelAllowsScripts) {
                        cancelHandshakeTimeoutLocked()
                        connectionState = LslBridgeConnectionState.CONNECTED
                        unavailableReason = null
                        bridgeObjectId = sourceId
                        bridgeObjectName = fromName.trim().ifEmpty { bridgeObjectName ?: DEFAULT_BRIDGE_NAME }
                    }
                    flightAssistBoostActive = parsed.active
                    lastError = null
                    publishLocked()
                }

                is ParsedBridgeFrame.AuthError -> {
                    lastError = parsed.detail ?: "Bridge authorization error"
                    publishLocked()
                }

                ParsedBridgeFrame.Ack -> {
                    if (connectionState == LslBridgeConnectionState.CONNECTING && parcelAllowsScripts) {
                        cancelHandshakeTimeoutLocked()
                        connectionState = LslBridgeConnectionState.CONNECTED
                        unavailableReason = null
                        bridgeObjectId = sourceId
                        bridgeObjectName = fromName.trim().ifEmpty { bridgeObjectName ?: DEFAULT_BRIDGE_NAME }
                        val cmds = mutableListOf<Pair<Int, String>>()
                        syncFlightAssistLocked(cmds)
                        syncMoveLockLocked(cmds)
                        commandsToSend = cmds
                    }
                    publishLocked()
                }

                ParsedBridgeFrame.Malformed -> {
                    // Malformed owner bridge payload: filter from local chat without altering state.
                    return true
                }
            }
        }
        dispatchCommands(commandsToSend)
        return true
    }

    /**
     * Synchronize Flight Assist and MoveLock from an authoritative locomotion snapshot.
     *
     * Updates all tracked locomotion fields under [lock] and evaluates both
     * [syncFlightAssistLocked] and [syncMoveLockLocked] in a single pass so seated,
     * flight, altitude, RLVa, and intentional movement transitions never desync.
     */
    fun syncLocomotionState(
        isFlying: Boolean,
        isSeated: Boolean,
        isMovingIntentionally: Boolean,
        rlvaCanFly: Boolean,
        altitudeMeters: Float? = null,
    ) {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            commandsToSend = applyLocomotionStateLocked(
                isFlying = isFlying,
                isSeated = isSeated,
                isMovingIntentionally = isMovingIntentionally,
                rlvaCanFly = rlvaCanFly,
                altitudeMeters = altitudeMeters,
            )
        }
        dispatchCommands(commandsToSend)
    }

    /**
     * Synchronize Flight Assist and MoveLock with flight, RLVa, sit state, and current altitude.
     */
    fun onFlightStateChanged(
        isFlying: Boolean,
        isSeated: Boolean,
        rlvaCanFly: Boolean,
        altitudeMeters: Float? = lastKnownAltitudeMeters,
    ) {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            commandsToSend = applyLocomotionStateLocked(
                isFlying = isFlying,
                isSeated = isSeated,
                isMovingIntentionally = lastKnownMovingIntentionally,
                rlvaCanFly = rlvaCanFly,
                altitudeMeters = altitudeMeters,
            )
        }
        dispatchCommands(commandsToSend)
    }

    /** Update current avatar altitude (meters) and re-evaluate Flight Assist and MoveLock. */
    fun onAltitudeChanged(
        altitudeMeters: Float,
        isFlying: Boolean = lastKnownFlying,
        isSeated: Boolean = lastKnownSeated,
        rlvaCanFly: Boolean = lastKnownRlvaCanFly,
    ) {
        if (!altitudeMeters.isFinite()) return
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            commandsToSend = applyLocomotionStateLocked(
                isFlying = isFlying,
                isSeated = isSeated,
                isMovingIntentionally = lastKnownMovingIntentionally,
                rlvaCanFly = rlvaCanFly,
                altitudeMeters = altitudeMeters,
            )
        }
        dispatchCommands(commandsToSend)
    }

    /**
     * Notify MoveLock when intentional directional movement starts or stops so MoveLock can
     * temporarily release during manual movement and re-lock when the avatar stops.
     */
    fun onIntentionalMovementChanged(
        isMoving: Boolean,
        isSeated: Boolean = lastKnownSeated,
    ) {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            commandsToSend = applyLocomotionStateLocked(
                isFlying = lastKnownFlying,
                isSeated = isSeated,
                isMovingIntentionally = isMoving,
                rlvaCanFly = lastKnownRlvaCanFly,
                altitudeMeters = lastKnownAltitudeMeters,
            )
        }
        dispatchCommands(commandsToSend)
    }

    private fun applyLocomotionStateLocked(
        isFlying: Boolean,
        isSeated: Boolean,
        isMovingIntentionally: Boolean,
        rlvaCanFly: Boolean,
        altitudeMeters: Float?,
    ): List<Pair<Int, String>> {
        lastKnownFlying = isFlying
        lastKnownSeated = isSeated
        lastKnownMovingIntentionally = isMovingIntentionally
        lastKnownRlvaCanFly = rlvaCanFly
        if (altitudeMeters != null && altitudeMeters.isFinite()) {
            lastKnownAltitudeMeters = altitudeMeters
        }
        val cmds = mutableListOf<Pair<Int, String>>()
        syncFlightAssistLocked(cmds)
        syncMoveLockLocked(cmds)
        publishLocked()
        return cmds
    }

    /** Toggle Flight Assist preference directly. */
    fun setFlightAssistEnabled(enabled: Boolean) {
        updateConfig(synchronized(lock) { config.copy(flightAssistEnabled = enabled) })
    }

    /** Toggle MoveLock preference directly. */
    fun setMoveLockEnabled(enabled: Boolean) {
        updateConfig(synchronized(lock) { config.copy(moveLockEnabled = enabled) })
    }

    /** Toggle MoveLock auto-release on intentional movement. */
    fun setMoveLockAutoRelease(enabled: Boolean) {
        updateConfig(synchronized(lock) { config.copy(moveLockAutoRelease = enabled) })
    }

    /** Flush any throttled trailing commands once the throttle interval has elapsed. */
    fun flushPendingCommands() {
        var commandsToSend: List<Pair<Int, String>> = emptyList()
        synchronized(lock) {
            if (connectionState != LslBridgeConnectionState.CONNECTED || !config.enabled) {
                pendingFlightAssistTarget = null
                pendingMoveLockTarget = null
                return
            }
            val cmds = mutableListOf<Pair<Int, String>>()
            pendingFlightAssistTarget?.let { target ->
                val payload = if (target) {
                    "lslFlightAssist|${formatBoostSpeed(config.flightAssistBoostSpeed)}"
                } else {
                    "lslFlightAssist|0"
                }
                queueOrBuildCommandLocked(CMD_FLIGHT_ASSIST, payload)?.let { cmd ->
                    cmds += cmd
                    flightAssistBoostActive = target
                    pendingFlightAssistTarget = null
                }
            }
            pendingMoveLockTarget?.let { target ->
                val payload = if (target) "lslMoveLock|1" else "lslMoveLock|0"
                queueOrBuildCommandLocked(CMD_MOVELOCK, payload)?.let { cmd ->
                    cmds += cmd
                    moveLockActive = target
                    moveLockTemporarilyReleased = !target && config.moveLockEnabled && config.moveLockAutoRelease && lastKnownMovingIntentionally && !lastKnownSeated
                    pendingMoveLockTarget = null
                }
            }
            commandsToSend = cmds
            if (cmds.isNotEmpty()) {
                publishLocked()
            }
        }
        dispatchCommands(commandsToSend)
    }

    private fun beginHandshakeLocked(
        cmds: MutableList<Pair<Int, String>>,
        forceProbe: Boolean = false,
    ): Boolean {
        if (!parcelAllowsScripts) {
            cancelTimersLocked()
            connectionState = LslBridgeConnectionState.UNAVAILABLE
            unavailableReason = LslBridgeUnavailableReason.NO_SCRIPT_PARCEL
            flightAssistBoostActive = false
            moveLockActive = false
            moveLockTemporarilyReleased = false
            return false
        }
        val cmd = queueOrBuildCommandLocked(
            category = CMD_HANDSHAKE,
            body = "lslBridgeVersion",
            bypassThrottle = forceProbe,
        )
        if (cmd != null) {
            cmds += cmd
        }
        connectionState = LslBridgeConnectionState.CONNECTING
        unavailableReason = null
        lastError = null
        scheduleHandshakeTimeoutLocked()
        return true
    }

    private fun syncFlightAssistLocked(cmds: MutableList<Pair<Int, String>>) {
        val desired = shouldFlightAssistBoostBeActiveLocked()
        if (desired == flightAssistBoostActive && pendingFlightAssistTarget == null) {
            return
        }
        if (connectionState != LslBridgeConnectionState.CONNECTED || !parcelAllowsScripts || !config.enabled) {
            flightAssistBoostActive = false
            pendingFlightAssistTarget = null
            return
        }
        val payload = if (desired) {
            "lslFlightAssist|${formatBoostSpeed(config.flightAssistBoostSpeed)}"
        } else {
            "lslFlightAssist|0"
        }
        val cmd = queueOrBuildCommandLocked(CMD_FLIGHT_ASSIST, payload)
        if (cmd != null) {
            cmds += cmd
            flightAssistBoostActive = desired
            pendingFlightAssistTarget = null
        } else {
            pendingFlightAssistTarget = desired
            scheduleThrottleFlushLocked()
        }
    }

    private fun shouldFlightAssistBoostBeActiveLocked(): Boolean {
        if (!config.enabled || !config.flightAssistEnabled) return false
        if (connectionState != LslBridgeConnectionState.CONNECTED || !parcelAllowsScripts) return false
        if (!lastKnownFlying || lastKnownSeated || !lastKnownRlvaCanFly) return false
        val altitude = lastKnownAltitudeMeters ?: return false
        return altitude >= FLIGHT_ASSIST_ENGAGE_ALTITUDE_METERS && altitude <= MAX_FLIGHT_ASSIST_ALTITUDE_METERS
    }

    private fun syncMoveLockLocked(cmds: MutableList<Pair<Int, String>>) {
        if (!config.enabled || connectionState != LslBridgeConnectionState.CONNECTED || !parcelAllowsScripts) {
            if (!config.moveLockEnabled) {
                moveLockActive = false
                moveLockTemporarilyReleased = false
            }
            pendingMoveLockTarget = null
            return
        }
        val tempReleased = config.moveLockEnabled && config.moveLockAutoRelease && lastKnownMovingIntentionally && !lastKnownSeated
        val desiredLocked = config.moveLockEnabled && !tempReleased && !lastKnownSeated
        moveLockTemporarilyReleased = tempReleased

        if (desiredLocked == moveLockActive && pendingMoveLockTarget == null) {
            return
        }
        val payload = if (desiredLocked) "lslMoveLock|1" else "lslMoveLock|0"
        val cmd = queueOrBuildCommandLocked(CMD_MOVELOCK, payload)
        if (cmd != null) {
            cmds += cmd
            moveLockActive = desiredLocked
            pendingMoveLockTarget = null
        } else {
            pendingMoveLockTarget = desiredLocked
            scheduleThrottleFlushLocked()
        }
    }

    private fun queueOrBuildCommandLocked(
        category: String,
        body: String,
        bypassThrottle: Boolean = false,
    ): Pair<Int, String>? {
        val channel = bridgeChannel ?: return null
        // Hard invariant: never transmit bridge traffic on channel 0 or positive channels.
        if (channel >= 0) return null

        val now = clock()
        val lastSent = lastCommandSentAtMs[category]
        if (!bypassThrottle && commandThrottleMs > 0L && lastSent != null && (now - lastSent) < commandThrottleMs) {
            return null
        }
        lastCommandSentAtMs[category] = now
        val tid = transactionCounter.getAndIncrement()
        return channel to "$tid|$body"
    }

    private fun dispatchCommands(commands: List<Pair<Int, String>>) {
        for ((channel, message) in commands) {
            if (channel < 0) {
                onSendCommand(channel, message)
            }
        }
    }

    private fun scheduleHandshakeTimeoutLocked() {
        handshakeTimeoutJob?.cancel()
        val s = scope ?: return
        if (handshakeTimeoutMs <= 0L) return
        handshakeTimeoutJob = s.launch {
            delay(handshakeTimeoutMs)
            onHandshakeTimeout()
        }
    }

    private fun cancelHandshakeTimeoutLocked() {
        handshakeTimeoutJob?.cancel()
        handshakeTimeoutJob = null
    }

    private fun scheduleThrottleFlushLocked() {
        val s = scope ?: return
        if (commandThrottleMs <= 0L) return
        if (throttleFlushJob?.isActive == true) return
        throttleFlushJob = s.launch {
            delay(commandThrottleMs)
            flushPendingCommands()
        }
    }

    private fun cancelTimersLocked() {
        handshakeTimeoutJob?.cancel()
        handshakeTimeoutJob = null
        throttleFlushJob?.cancel()
        throttleFlushJob = null
    }

    private fun publishLocked() {
        _status.value = snapshotLocked()
    }

    private fun snapshotLocked(): LslBridgeStatusSnapshot = LslBridgeStatusSnapshot(
        enabled = config.enabled,
        connectionState = connectionState,
        unavailableReason = unavailableReason,
        bridgeChannel = bridgeChannel,
        bridgeObjectId = bridgeObjectId,
        bridgeObjectName = bridgeObjectName,
        bridgeVersion = bridgeVersion,
        parcelAllowsScripts = parcelAllowsScripts,
        flightAssistEnabled = config.flightAssistEnabled,
        flightAssistBoostActive = flightAssistBoostActive,
        moveLockEnabled = config.moveLockEnabled,
        moveLockActive = moveLockActive,
        moveLockTemporarilyReleased = moveLockTemporarilyReleased,
        lastError = lastError,
    )

    companion object {
        /** Approximate simulator natural flight ceiling in meters. */
        const val SIMULATOR_FLIGHT_CEILING_METERS = 200f

        /** Altitude threshold where Flight Assist proactively engages to keep climb smooth above 200m. */
        const val FLIGHT_ASSIST_ENGAGE_ALTITUDE_METERS = 180f

        /** Maximum Second Life build/flight assist altitude in meters. */
        const val MAX_FLIGHT_ASSIST_ALTITUDE_METERS = 4096f

        /** Default minimum interval between outbound commands in the same category. */
        const val DEFAULT_COMMAND_THROTTLE_MS = 250L

        /** Default wait before declaring bridge unavailable when no attachment responds. */
        const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 8_000L

        private const val CMD_HANDSHAKE = "handshake"
        private const val CMD_FLIGHT_ASSIST = "flight_assist"
        private const val CMD_MOVELOCK = "movelock"
        private const val DEFAULT_BRIDGE_NAME = "LSL Client Bridge"

        private val NULL_UUID = UUID(0L, 0L)

        private val KNOWN_BRIDGE_NAME_PREFIXES = listOf(
            "#firestorm lsl bridge",
            "#linkpoint lsl bridge",
            "firestorm lsl bridge",
            "linkpoint lsl bridge",
        )

        private val BRIDGE_FRAME_PREFIXES = listOf(
            "<bridgeurl",
            "<bridgever",
            "<bridgeauth",
            "<bridgerequest",
            "<bridgeresponse",
            "<bridgemovelock",
            "<bridgeflightassist",
            "<bridgepong",
            "<bridgeack",
            "<bridgenotify",
            "<lslbridge",
        )

        private val VERSION_TAG_REGEX = Regex(
            pattern = "<bridgeVer>([^<]{1,64})</bridgeVer>",
            option = RegexOption.IGNORE_CASE,
        )
        private val URL_TAG_REGEX = Regex(
            pattern = "<bridgeURL>([^<]{1,512})</bridgeURL>",
            option = RegexOption.IGNORE_CASE,
        )
        private val MOVELOCK_TAG_REGEX = Regex(
            pattern = "<bridgeMoveLock>\\s*([^<]{1,16})\\s*</bridgeMoveLock>",
            option = RegexOption.IGNORE_CASE,
        )
        private val FLIGHT_ASSIST_TAG_REGEX = Regex(
            pattern = "<bridgeFlightAssist>\\s*([^<]{1,16})\\s*</bridgeFlightAssist>",
            option = RegexOption.IGNORE_CASE,
        )
        private val AUTH_ERROR_TAG_REGEX = Regex(
            pattern = "<bridgeAuthError(?:\\s*/>|>([^<]{0,256})</bridgeAuthError>)",
            option = RegexOption.IGNORE_CASE,
        )

        /**
         * Derives the deterministic Firestorm-compatible negative chat channel from [agentId].
         *
         * Matches Firestorm's `-((integer)("0x" + llGetSubString((string)llGetOwner(), 0, 6)))`
         * (first 7 hex digits of the UUID negated), with a `-1` fallback if those digits are all
         * zero so channel `0` is never returned.
         */
        fun deriveBridgeChannel(agentId: UUID): Int {
            val top28Bits = ((agentId.mostSignificantBits ushr 36) and 0x0FFFFFFFL).toInt()
            return if (top28Bits == 0) -1 else -top28Bits
        }

        /** Returns `true` if [ownerId] matches [activeAgentId] and is not the null UUID. */
        fun isAuthorizedOwner(ownerId: UUID?, activeAgentId: UUID): Boolean = ownerId != null && ownerId != NULL_UUID && activeAgentId != NULL_UUID && ownerId == activeAgentId

        /** Returns `true` if [objectName] matches a known Firestorm or Linkpoint LSL Bridge attachment. */
        fun isKnownBridgeObjectName(objectName: String): Boolean {
            val normalized = objectName.trim().lowercase(Locale.US)
            return KNOWN_BRIDGE_NAME_PREFIXES.any { normalized.startsWith(it) }
        }

        /** Fast check whether an `llOwnerSay` payload is a Firestorm/Linkpoint bridge protocol frame. */
        fun isBridgeProtocolFrame(rawMessage: String): Boolean {
            val trimmed = rawMessage.trimStart()
            if (!trimmed.startsWith("<")) return false
            val lower = trimmed.lowercase(Locale.US)
            return BRIDGE_FRAME_PREFIXES.any { prefix ->
                lower.startsWith(prefix) && (
                    lower.length == prefix.length ||
                        lower[prefix.length] == '>' ||
                        lower[prefix.length] == ' ' ||
                        lower[prefix.length] == '/'
                    )
            }
        }

        internal fun parseBridgeFrame(rawMessage: String): ParsedBridgeFrame {
            val trimmed = rawMessage.trim()
            if (!isBridgeProtocolFrame(trimmed)) return ParsedBridgeFrame.Malformed
            // Reject obviously unclosed/truncated XML tags.
            if (!trimmed.endsWith(">")) return ParsedBridgeFrame.Malformed

            AUTH_ERROR_TAG_REGEX.find(trimmed)?.let { m ->
                return ParsedBridgeFrame.AuthError(m.groupValues.getOrNull(1)?.trim()?.ifEmpty { null })
            }

            MOVELOCK_TAG_REGEX.find(trimmed)?.let { m ->
                val raw = m.groupValues[1].trim().lowercase(Locale.US)
                val locked = when (raw) {
                    "1", "true", "on", "locked" -> true
                    "0", "false", "off", "unlocked" -> false
                    else -> return ParsedBridgeFrame.Malformed
                }
                return ParsedBridgeFrame.MoveLockAck(locked)
            }

            FLIGHT_ASSIST_TAG_REGEX.find(trimmed)?.let { m ->
                val raw = m.groupValues[1].trim().lowercase(Locale.US)
                val active = when (raw) {
                    "1", "true", "on", "active" -> true
                    "0", "false", "off", "inactive" -> false
                    else -> return ParsedBridgeFrame.Malformed
                }
                return ParsedBridgeFrame.FlightAssistAck(active)
            }

            val versionMatch = VERSION_TAG_REGEX.find(trimmed)
            val urlMatch = URL_TAG_REGEX.find(trimmed)
            if (versionMatch != null || urlMatch != null) {
                return ParsedBridgeFrame.Handshake(
                    version = versionMatch?.groupValues?.getOrNull(1)?.trim()?.ifEmpty { null },
                    bridgeUrl = urlMatch?.groupValues?.getOrNull(1)?.trim()?.ifEmpty { null },
                )
            }

            val lower = trimmed.lowercase(Locale.US)
            if (lower == "<bridgepong/>" ||
                lower == "<bridgeack/>" ||
                lower.startsWith("<bridgeresponse") ||
                lower.startsWith("<lslbridge")
            ) {
                if (lower.endsWith("/>") || lower.contains("</")) {
                    return ParsedBridgeFrame.Ack
                }
            }

            return ParsedBridgeFrame.Malformed
        }

        private fun formatBoostSpeed(speed: Float): String = String.format(Locale.US, "%.2f", speed.coerceIn(LslBridgeConfig.MIN_BOOST_SPEED, LslBridgeConfig.MAX_BOOST_SPEED))

        /**
         * Self-contained Linkpoint / Firestorm-compatible LSL Bridge script template for residents
         * who do not already wear a Firestorm LSL Bridge attachment.
         */
        const val LINKPOINT_BRIDGE_LSL_SCRIPT: String =
            """// #Linkpoint LSL Bridge v1.0 (Firestorm-compatible)
// Create a small transparent prim, drop this script inside, name it "#Linkpoint LSL Bridge v1.0",
// and wear it on any HUD or body attachment point (e.g. Center 2).

integer gBridgeChannel = 0;
integer gListenHandle = 0;
integer gMoveLock = FALSE;
vector gLockPos = ZERO_VECTOR;
float gFlightBoost = 0.0;
integer gMoveLockTarget = 0;

integer deriveChannel(key owner) {
    integer raw = (integer)("0x" + llGetSubString((string)owner, 0, 6));
    if (raw == 0) return -1;
    return -raw;
}

initBridge() {
    if (gListenHandle != 0) llListenRemove(gListenHandle);
    gBridgeChannel = deriveChannel(llGetOwner());
    gListenHandle = llListen(gBridgeChannel, "", llGetOwner(), "");
    llOwnerSay("<bridgeVer>Linkpoint-1.0</bridgeVer>");
}

setMoveLock(integer enabled) {
    gMoveLock = enabled;
    if (gMoveLockTarget != 0) {
        llTargetRemove(gMoveLockTarget);
        gMoveLockTarget = 0;
    }
    if (enabled) {
        gLockPos = llGetPos();
        llMoveToTarget(gLockPos, 0.2);
        llSetStatus(STATUS_PHYSICS, FALSE);
        llOwnerSay("<bridgeMoveLock>1</bridgeMoveLock>");
    } else {
        llStopMoveToTarget();
        llOwnerSay("<bridgeMoveLock>0</bridgeMoveLock>");
    }
}

setFlightBoost(float boost) {
    gFlightBoost = boost;
    if (boost > 0.0) {
        llSetTimerEvent(0.25);
        llOwnerSay("<bridgeFlightAssist>1</bridgeFlightAssist>");
    } else {
        llSetForce(ZERO_VECTOR, FALSE);
        if (!gMoveLock) llSetTimerEvent(0.0);
        llOwnerSay("<bridgeFlightAssist>0</bridgeFlightAssist>");
    }
}

default {
    state_entry() { initBridge(); }
    attach(key id) { if (id != NULL_KEY) initBridge(); }
    on_rez(integer p) { initBridge(); }
    changed(integer change) {
        if (change & (CHANGED_OWNER | CHANGED_REGION | CHANGED_TELEPORT)) {
            initBridge();
        }
    }
    listen(integer ch, string name, key id, string msg) {
        if (id != llGetOwner()) return;
        list parts = llParseStringKeepNulls(msg, ["|"], []);
        if (llGetListLength(parts) < 2) return;
        string cmd = llList2String(parts, 1);
        if (cmd == "lslBridgeVersion") {
            llOwnerSay("<bridgeVer>Linkpoint-1.0</bridgeVer>");
        } else if (cmd == "lslMoveLock") {
            setMoveLock((integer)llList2String(parts, 2));
        } else if (cmd == "lslFlightAssist") {
            setFlightBoost((float)llList2String(parts, 2));
        }
    }
    timer() {
        if (gFlightBoost > 0.0) {
            vector pos = llGetPos();
            if ((llGetAgentInfo(llGetOwner()) & AGENT_FLYING) && pos.z >= 180.0 && pos.z <= 4096.0) {
                llSetForce(<0.0, 0.0, 9.8 * llGetObjectMass(llGetOwner())>, FALSE);
            } else {
                llSetForce(ZERO_VECTOR, FALSE);
            }
        }
    }
}
"""
    }
}
