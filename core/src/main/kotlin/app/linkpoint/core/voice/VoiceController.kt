package app.linkpoint.core.voice

import app.linkpoint.core.net.Http
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The app-facing voice surface of a [app.linkpoint.core.ViewerSession]:
 * one active voice channel, the region's voice gate, and the controls an
 * app wires to its UI. Apps observe the StateFlows and call the join /
 * leave / control functions; they never touch caps or SDP.
 *
 * The platform media engine is installed by assigning [engine] (see
 * [VoiceEngine] for the contract). Until then, joins fail cleanly.
 *
 * One active session is a deliberate simplification of this chunk: the
 * official viewer keeps one session per neighbouring region and swaps
 * the primary flag on crossings. [VoiceChannelSession] is reusable per
 * region, so a multi-region client layer can be built on it later; here,
 * entering a new region leaves the previous region's session.
 *
 * Trunk note: linkpoint-base uses kotlinx.atomicfu nowhere here; the
 * only trunk substitution in this file is `app.linkpoint.base.Uuid` →
 * `java.util.UUID` (and bare `@Volatile`, trunk style).
 */
class VoiceController(
    http: Http,
    private val scope: CoroutineScope,
    private val incomingCallTimeoutMs: Long = DEFAULT_INCOMING_CALL_TIMEOUT_MS,
    private val capabilities: () -> Map<String, String>,
) {
    private val signaling = VoiceSignaling(http)

    /** The platform WebRTC engine; null until the app installs one. */
    @Volatile
    var engine: VoiceEngine? = null

    /** The grid's x-grid-info name ("agni", "aditi", …) for STUN defaults; set by the app from its login request. */
    @Volatile
    var gridKey: String? = null

    /**
     * The local user's id (U-62): the session needs it to recognise a
     * moderator-mute aimed at us. Set by the session at login; null
     * until then (self-mute handling stays disabled).
     */
    @Volatile
    var localAgentId: UUID? = null

    /**
     * The voice-processing settings supplier (U-62): the session hands
     * the current settings to the engine at join time. Defaults to the
     * viewer defaults; the session replaces it with its settings flow.
     */
    var voiceProcessingSettings: () -> VoiceProcessingSettings = { VoiceProcessingSettings.DEFAULT }

    private val _events = MutableSharedFlow<VoiceEvent>(extraBufferCapacity = 16)
    /** Session events (self-moderator-mute, trickle/ICE failures); the session is the source, this mirrors it. */
    val events: SharedFlow<VoiceEvent> = _events

    private val _availability = MutableStateFlow<VoiceAvailability>(VoiceAvailability.Unknown)
    /** The region's voice gate state, from SimulatorFeatures. */
    val availability: StateFlow<VoiceAvailability> = _availability

    private val _state = MutableStateFlow(VoiceSessionState.IDLE)
    /** The active session's state (IDLE when there is none). */
    val state: StateFlow<VoiceSessionState> = _state

    private val _failure = MutableStateFlow<String?>(null)
    /** Why the last session failed, when it did. */
    val failure: StateFlow<String?> = _failure

    private val _participants = MutableStateFlow<Map<UUID, VoiceParticipant>>(emptyMap())
    /** Participants of the active channel, with live speaking levels. */
    val participants: StateFlow<Map<UUID, VoiceParticipant>> = _participants

    private val _parcelVoice = MutableStateFlow<ParcelVoiceInfo?>(null)
    /** The current parcel's voice info, once asked (by a join or [refreshParcelVoice]). */
    val parcelVoice: StateFlow<ParcelVoiceInfo?> = _parcelVoice

    private val _isSpatialChannel = MutableStateFlow(false)
    /** Whether the active channel is the spatial (proximal) one — set at join (U-62: moderation is spatial-only). */
    val isSpatialChannel: StateFlow<Boolean> = _isSpatialChannel

    private val _incomingCall = MutableStateFlow<IncomingVoiceCall?>(null)
    /** Pending incoming WebRTC voice call/session invite awaiting Accept or Reject, or null. */
    val incomingCall: StateFlow<IncomingVoiceCall?> = _incomingCall

    private val _activeCallLabel = MutableStateFlow<String?>(null)
    /** Human-readable label for the current voice channel/call (e.g. "Spatial Voice" or caller/group name). */
    val activeCallLabel: StateFlow<String?> = _activeCallLabel

    @Volatile
    private var session: VoiceChannelSession? = null
    private var mirrorJobs = mutableListOf<Job>()
    private var iceRetryJob: Job? = null
    private var incomingCallTimeoutJob: Job? = null
    private val incomingCallLock = Any()

    @Volatile
    private var cachedIceServers: List<IceServerConfig> = emptyList()

    @Volatile
    private var activeSpec: VoiceChannelSpec? = null

    @Volatile
    private var activeChannelUri: String? = null

    @Volatile
    private var spatialJoinDesired: Boolean = false

    @Volatile
    private var pendingParcelForRejoin: ParcelVoiceInfo? = null

    private val regionGeneration = AtomicLong(0L)

    private val _microphoneMuted = MutableStateFlow(false)
    /** Whether the local microphone is muted; updated by user toggles, listen-only capture, and inbound moderator mutes. */
    val microphoneMuted: StateFlow<Boolean> = _microphoneMuted

    private val _listenOnly = MutableStateFlow(false)
    /** Whether the active voice session joined without a microphone capture track (listen-only). */
    val listenOnly: StateFlow<Boolean> = _listenOnly

    private val _moderatorMuted = MutableStateFlow(false)
    /** Whether a moderator currently has the local user muted on a spatial voice channel. */
    val moderatorMuted: StateFlow<Boolean> = _moderatorMuted

    // ------------------------------------------------------------------
    // Region lifecycle (driven by ViewerSession)
    // ------------------------------------------------------------------

    /**
     * Fetch SimulatorFeatures from the region's seed capability and
     * apply the gate. Called on every region entry: active [VoiceChannelSpec.Multiagent]
     * calls are preserved across crossings/teleports, while spatial [VoiceChannelSpec.Local]
     * sessions disconnect cleanly while keeping rejoin intent until SimulatorFeatures
     * and ParcelProperties arrive for the new region.
     */
    suspend fun onRegionEntered(
        seedUrl: String,
        prefetchedFeatures: Map<String, Any?>? = null,
        featuresCapUrl: String? = null,
        seedAlreadyFetched: Boolean = false,
    ) {
        val gen = regionGeneration.incrementAndGet()
        pendingParcelForRejoin = null
        if (activeSpec !is VoiceChannelSpec.Multiagent) {
            leaveInternal(clearSpatialIntent = false)
        }
        _availability.value = VoiceAvailability.Unknown
        _parcelVoice.value = null
        if (seedUrl.isBlank() && prefetchedFeatures == null && featuresCapUrl.isNullOrBlank()) return
        val features = when {
            prefetchedFeatures != null -> prefetchedFeatures
            !featuresCapUrl.isNullOrBlank() -> try {
                signaling.simulatorFeaturesFromCapUrl(featuresCapUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            seedAlreadyFetched -> null
            else -> try {
                signaling.simulatorFeatures(seedUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        if (regionGeneration.get() != gen) return
        if (features != null) {
            _availability.value = VoiceAvailability.fromFeatures(features)
            val pendingInfo = pendingParcelForRejoin
            pendingParcelForRejoin = null
            if (pendingInfo != null &&
                spatialJoinDesired &&
                activeSpec !is VoiceChannelSpec.Multiagent &&
                _availability.value is VoiceAvailability.WebRtc
            ) {
                applyParcelVoiceForSpatial(pendingInfo, gen)
            }
        }
    }

    /** The session is going away entirely (logout / disconnect). Fire-and-forget teardown. */
    fun onDisconnected() {
        regionGeneration.incrementAndGet()
        spatialJoinDesired = false
        pendingParcelForRejoin = null
        cachedIceServers = emptyList()
        clearIncomingCall()
        scope.launch {
            try {
                leaveInternal(clearSpatialIntent = true)
            } catch (e: Exception) { /* already tearing down */ }
        }
        _availability.value = VoiceAvailability.Unknown
        _parcelVoice.value = null
    }

    // ------------------------------------------------------------------
    // App-facing API
    // ------------------------------------------------------------------

    /**
     * Ask the current parcel about its voice channel. When spatial voice is desired
     * (and no Multiagent call is active), automatically rejoins after region entry,
     * switches channels when `channelUri` changes, or disconnects cleanly when parcel
     * voice is disabled while keeping rejoin intent.
     */
    suspend fun refreshParcelVoice(): ParcelVoiceInfo? {
        val gen = regionGeneration.get()
        val cap = capabilities()["ParcelVoiceInfoRequest"] ?: return null
        val info = signaling.parcelVoiceInfo(cap) ?: return null
        if (regionGeneration.get() != gen) return info
        _parcelVoice.value = info
        if (activeSpec is VoiceChannelSpec.Multiagent || !spatialJoinDesired) return info
        when (_availability.value) {
            VoiceAvailability.Unknown -> {
                pendingParcelForRejoin = info
            }
            VoiceAvailability.WebRtc -> {
                applyParcelVoiceForSpatial(info, gen)
            }
            is VoiceAvailability.Unavailable -> {
                if (activeSpec is VoiceChannelSpec.Local) {
                    leaveInternal(clearSpatialIntent = false)
                }
            }
        }
        return info
    }

    /** Join spatial (region/parcel) voice. [primary] marks this the rendered channel. */
    suspend fun joinLocal(parcelLocalId: Int? = null, primary: Boolean = true) =
        join(VoiceChannelSpec.Local(parcelLocalId), primary, callLabel = "Spatial Voice")

    /** Join a group / conference / P2P call whose channel + credentials came from ChatSessionRequest. */
    suspend fun joinMultiagent(channel: String, credentials: String, callLabel: String? = null) =
        join(VoiceChannelSpec.Multiagent(channel, credentials), primary = true, callLabel = callLabel)

    suspend fun join(spec: VoiceChannelSpec, primary: Boolean = true, callLabel: String? = null) {
        spatialJoinDesired = spec is VoiceChannelSpec.Local
        pendingParcelForRejoin = null
        val resolvedLabel = callLabel?.takeIf { it.isNotBlank() } ?: when (spec) {
            is VoiceChannelSpec.Local -> "Spatial Voice"
            is VoiceChannelSpec.Multiagent -> "Voice Call"
        }
        _activeCallLabel.value = resolvedLabel
        joinInternal(spec, primary, isIceRetry = false)
    }

    // ------------------------------------------------------------------
    // Incoming call lifecycle (P2P / group / conference WebRTC invites)
    // ------------------------------------------------------------------

    /**
     * Record an incoming WebRTC voice call/session invite and start the ring timeout.
     * Replacing an existing invite cancels the previous timeout cleanly.
     */
    fun onIncomingCallInvite(call: IncomingVoiceCall) {
        synchronized(incomingCallLock) {
            incomingCallTimeoutJob?.cancel()
            _incomingCall.value = call
            if (incomingCallTimeoutMs > 0L) {
                incomingCallTimeoutJob = scope.launch {
                    delay(incomingCallTimeoutMs)
                    val expired = synchronized(incomingCallLock) {
                        val current = _incomingCall.value
                        if (current?.callId == call.callId) {
                            _incomingCall.value = null
                            incomingCallTimeoutJob = null
                            current
                        } else {
                            null
                        }
                    }
                    if (expired != null) {
                        _events.tryEmit(VoiceEvent.IncomingCallTimedOut(expired))
                    }
                }
            }
        }
    }

    /**
     * Accept the pending incoming voice call (optionally matched by [callId]), dismiss the
     * ringing state immediately, and join the multiagent WebRTC voice channel.
     * If the invite did not carry inline `channelUri`/`channelCredentials`, [resolveCredentials]
     * is invoked to obtain them (e.g. via `ChatSessionRequest`).
     */
    suspend fun acceptIncomingCall(
        callId: String? = null,
        resolveCredentials: (suspend (IncomingVoiceCall) -> Pair<String, String>?)? = null,
    ): Boolean {
        val call = synchronized(incomingCallLock) {
            val current = _incomingCall.value ?: return false
            if (callId != null && current.callId != callId) return false
            _incomingCall.value = null
            incomingCallTimeoutJob?.cancel()
            incomingCallTimeoutJob = null
            current
        }
        val (channelUri, credentials) = if (call.channelUri.isNotBlank()) {
            call.channelUri to call.channelCredentials
        } else {
            val resolved = resolveCredentials?.invoke(call) ?: return false
            if (resolved.first.isBlank()) return false
            resolved
        }
        val label = when {
            call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
            call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
            call.sessionName.isNotBlank() -> call.sessionName
            else -> "Voice Call"
        }
        joinMultiagent(channelUri, credentials, callLabel = label)
        return true
    }

    /**
     * Reject the pending incoming voice call (optionally matched by [callId]), dismiss the
     * ringing state immediately, emit [VoiceEvent.IncomingCallRejected], and invoke [onReject].
     */
    fun rejectIncomingCall(
        callId: String? = null,
        onReject: ((IncomingVoiceCall) -> Unit)? = null,
    ): Boolean {
        val call = synchronized(incomingCallLock) {
            val current = _incomingCall.value ?: return false
            if (callId != null && current.callId != callId) return false
            _incomingCall.value = null
            incomingCallTimeoutJob?.cancel()
            incomingCallTimeoutJob = null
            current
        }
        _events.tryEmit(VoiceEvent.IncomingCallRejected(call))
        onReject?.invoke(call)
        return true
    }

    /** Dismiss any ringing incoming call without joining or emitting rejection. */
    fun clearIncomingCall() {
        synchronized(incomingCallLock) {
            _incomingCall.value = null
            incomingCallTimeoutJob?.cancel()
            incomingCallTimeoutJob = null
        }
    }

    private suspend fun applyParcelVoiceForSpatial(info: ParcelVoiceInfo, gen: Long) {
        if (regionGeneration.get() != gen || !spatialJoinDesired || activeSpec is VoiceChannelSpec.Multiagent) return
        val voiceDisabled = info.channelUri.isEmpty() ||
            (info.voiceServerType.isNotEmpty() && info.voiceServerType != WEBRTC_VOICE_SERVER_TYPE)
        if (voiceDisabled) {
            if (activeSpec is VoiceChannelSpec.Local) {
                leaveInternal(clearSpatialIntent = false)
            }
            return
        }
        val curSession = session
        val alreadyOnChannel = activeSpec is VoiceChannelSpec.Local &&
            curSession != null &&
            curSession.state.value == VoiceSessionState.CONNECTED &&
            activeChannelUri == info.channelUri
        if (alreadyOnChannel) return
        try {
            joinInternal(
                spec = VoiceChannelSpec.Local(info.parcelLocalId.takeIf { it != 0 }),
                primary = true,
                isIceRetry = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Failure is reflected in state/failure flows; spatialJoinDesired stays true for future crossings.
        }
    }

    private suspend fun joinInternal(spec: VoiceChannelSpec, primary: Boolean, isIceRetry: Boolean) {
        val eng = engine ?: throw VoiceException("No voice engine installed")
        leaveInternal(clearSpatialIntent = false)
        val startedWithCachedIceServers = cachedIceServers.isNotEmpty()
        val retryTriggered = AtomicBoolean(false)
        activeSpec = spec
        _isSpatialChannel.value = spec is VoiceChannelSpec.Local
        val s = VoiceChannelSession(
            signaling = signaling,
            caps = capabilities,
            engine = eng,
            parentScope = scope,
            gridKey = { gridKey },
            localAgentId = localAgentId,
            voiceProcessingSettings = voiceProcessingSettings,
            initialIceServers = { cachedIceServers },
            onIceServersProvisioned = { servers ->
                if (servers.isNotEmpty()) cachedIceServers = servers
            },
        )
        session = s
        mirrorJobs += scope.launch { s.state.collect { _state.value = it } }
        mirrorJobs += scope.launch { s.failure.collect { _failure.value = it } }
        mirrorJobs += scope.launch { s.participants.collect { _participants.value = it } }
        mirrorJobs += scope.launch {
            s.listenOnly.collect { isListenOnly ->
                _listenOnly.value = isListenOnly
                if (isListenOnly) _microphoneMuted.value = true
            }
        }
        mirrorJobs += scope.launch { s.moderatorMuted.collect { _moderatorMuted.value = it } }
        mirrorJobs += scope.launch {
            s.parcelVoice.collect { info ->
                if (info != null) {
                    _parcelVoice.value = info
                    activeChannelUri = info.channelUri.ifEmpty { null }
                }
            }
        }
        mirrorJobs += scope.launch {
            s.events.collect { event ->
                if (event is VoiceEvent.SelfModeratorMuted && event.muted) {
                    _microphoneMuted.value = true
                }
                _events.tryEmit(event)
                if (event is VoiceEvent.IceConnectionFailed &&
                    !isIceRetry &&
                    !startedWithCachedIceServers &&
                    cachedIceServers.isNotEmpty() &&
                    session === s &&
                    retryTriggered.compareAndSet(false, true)
                ) {
                    iceRetryJob = scope.launch {
                        try {
                            joinInternal(spec, primary, isIceRetry = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Failure state is mirrored from the retried session.
                        }
                    }
                }
            }
        }
        s.setMicrophoneEnabled(!_microphoneMuted.value)
        try {
            s.join(spec, primary, _availability.value)
            _state.value = s.state.value
            _listenOnly.value = s.listenOnly.value
            if (s.listenOnly.value) {
                _microphoneMuted.value = true
            }
            _moderatorMuted.value = s.moderatorMuted.value
            s.parcelVoice.value?.let { info ->
                _parcelVoice.value = info
                activeChannelUri = info.channelUri.ifEmpty { null }
            }
        } catch (e: Exception) {
            // The session object stays reachable through the flows so the
            // app can read the failure; a later join replaces it.
            throw e
        }
    }

    /** Leave the active channel, if any, and clear spatial auto-rejoin intent. Idempotent. */
    suspend fun leave() {
        leaveInternal(clearSpatialIntent = true)
    }

    private suspend fun leaveInternal(clearSpatialIntent: Boolean) {
        if (clearSpatialIntent) {
            spatialJoinDesired = false
            pendingParcelForRejoin = null
        }
        iceRetryJob?.cancel()
        iceRetryJob = null
        val s = session
        session = null
        activeSpec = null
        activeChannelUri = null
        _isSpatialChannel.value = false
        if (clearSpatialIntent) {
            _activeCallLabel.value = null
        }
        _listenOnly.value = false
        _moderatorMuted.value = false
        mirrorJobs.forEach { it.cancel() }
        mirrorJobs.clear()
        if (s != null) {
            s.leave()
            _state.value = VoiceSessionState.IDLE
            _participants.value = emptyMap()
            if (clearSpatialIntent) {
                _activeCallLabel.value = null
            }
        }
    }

    /** Swap which channel is primary (region crossings): a frame, not a renegotiation. */
    fun setPrimary(primary: Boolean) {
        session?.setPrimary(primary)
    }

    fun setMicrophoneMuted(muted: Boolean) {
        if (!muted && _listenOnly.value) {
            _microphoneMuted.value = true
            session?.setMicrophoneEnabled(false)
            return
        }
        _microphoneMuted.value = muted
        session?.setMicrophoneEnabled(!muted)
    }

    /**
     * Rejoin the currently active voice channel with microphone capture enabled
     * (used when `RECORD_AUDIO` is granted mid-call while in listen-only mode).
     */
    suspend fun rejoinActiveWithMicrophone(): Boolean {
        val spec = activeSpec ?: return false
        val primary = session?.isPrimary ?: true
        _listenOnly.value = false
        _microphoneMuted.value = false
        joinInternal(spec, primary, isIceRetry = false)
        return !_listenOnly.value
    }

    fun setPeerMuted(agentId: UUID, muted: Boolean) {
        session?.setPeerMuted(agentId, muted)
    }

    // ------------------------------------------------------------------
    // Moderation (U-62) — the outbound cap half. The app checks
    // eligibility first (ViewerSession.moderationContext +
    // VoiceModeration.isNearbyChatModerator); these only POST, and return
    // false with no session or no cap.
    // ------------------------------------------------------------------

    /** Mute one participant's voice (moderator action). */
    suspend fun moderateMute(agentId: UUID): Boolean = session?.moderateMute(agentId) ?: false

    /** Unmute one participant's voice (moderator action). */
    suspend fun moderateUnmute(agentId: UUID): Boolean = session?.moderateUnmute(agentId) ?: false

    /** Mute everyone's voice (sticky on the server). */
    suspend fun moderateMuteAll(): Boolean = session?.moderateMuteAll() ?: false

    /** Unmute everyone's voice. */
    suspend fun moderateUnmuteAll(): Boolean = session?.moderateUnmuteAll() ?: false

    /** Hand new voice-processing settings to the engine mid-session (U-62); no-op with no session. */
    fun applyVoiceProcessing(settings: VoiceProcessingSettings) {
        session?.applyVoiceProcessing(settings)
    }

    /** [initialJoin] selects the viewer's x200 join scale vs the x220 slider scale. */
    fun setPeerVolume(agentId: UUID, volume: Float, initialJoin: Boolean = false) {
        session?.setPeerVolume(agentId, volume, initialJoin)
    }

    /** Offer the latest spatial state (speaker + listener, global centimetres / scaled quaternions). */
    fun updateSpatial(
        sp: SlData.GlobalPos, sh: SlData.Heading,
        lp: SlData.GlobalPos, lh: SlData.Heading,
    ) {
        session?.updateSpatial(sp, sh, lp, lh)
    }

    companion object {
        /** Default incoming voice call ringing timeout before automatic dismissal (45 seconds). */
        const val DEFAULT_INCOMING_CALL_TIMEOUT_MS: Long = 45_000L
    }
}
