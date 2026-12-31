package app.linkpoint.core.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Live local microphone input telemetry published by [VoiceEngine] for the five-segment
 * level meter and Mic Check tuning mode.
 */
data class LocalMicMeterState(
    /** Normalized smoothed microphone capture level in `[0f, 1f]`. */
    val level: Float = 0f,
    /** Whether recent capture samples exceeded the overdriven / clipping threshold (segments 4–5). */
    val clipping: Boolean = false,
    /** Whether Mic Check tuning mode is currently active. */
    val tuningActive: Boolean = false,
    /** Whether live microphone input is currently being captured (Mic Check or unmuted active call). */
    val capturing: Boolean = false,
) {
    companion object {
        val IDLE = LocalMicMeterState()
    }
}

private val IDLE_LOCAL_MIC_METER: StateFlow<LocalMicMeterState> = MutableStateFlow(LocalMicMeterState.IDLE)

/**
 * Passive cumulative transport byte counters collected from the active WebRTC voice stack
 * for cellular data attribution without altering signaling or media routing.
 */
data class VoiceTransportStats(
    val bytesReceived: Long = 0L,
    val bytesSent: Long = 0L,
) {
    val totalBytes: Long
        get() = bytesReceived.coerceAtLeast(0L) + bytesSent.coerceAtLeast(0L)
}

/**
 * The engine boundary: everything WebRTC-media lives behind these
 * interfaces, on the platform side. This core contains no WebRTC native
 * code and never will — it speaks SDP strings, ICE candidates and SLData
 * text frames; the engine speaks media.
 *
 * A platform supplies one [VoiceEngine] (webrtc-java on the JVM,
 * libwebrtc wrappers on Android/iOS/desktop native) and hands it to
 * `ViewerSession.voice.engine`. Until one is installed, joins fail
 * cleanly with "no voice engine installed".
 *
 * The contract an engine must honour (the core relies on every point):
 *
 *  1. Peer connections are created with Unified Plan SDP, `max-bundle`,
 *     `require` RTCP mux, continual ICE gathering, and the ICE servers from
 *     [VoiceEngine.createPeerConnection].
 *  2. [VoicePeerConnection.createDataChannel] is called by the core
 *     BEFORE [VoicePeerConnection.createOffer]; the returned channel is
 *     the ordered "SLData" channel and must appear in the offer's SDP,
 *     or the voice server rejects spatial control.
 *  3. [VoicePeerConnection.addMicrophoneTrack] attaches the engine's
 *     audio capture track before the offer is created.
 *  4. SDP crosses the boundary as plain strings: the core munges the
 *     offer (see [SdpMunger]) and calls
 *     [VoicePeerConnection.setLocalDescription] with the munged text,
 *     then optionally updates ICE servers via
 *     [VoicePeerConnection.updateIceServers] and calls
 *     [VoicePeerConnection.setRemoteDescription] with the server's
 *     answer, verbatim.
 *  5. Listener callbacks may arrive on ANY engine thread. The core
 *     funnels them onto its signaling scope; implementations must never
 *     block in a callback.
 *  6. [VoicePeerConnection.close] releases all native resources and is
 *     idempotent; the core calls it exactly once per session, but a
 *     defensive engine tolerates repeats.
 */
interface VoiceEngine {
    fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection

    /**
     * Apply the voice-processing settings (U-62): echo cancellation /
     * AGC / noise-suppression level (the WebRTC software APM) and, on
     * platforms that have one, the OS effect (Windows Voice Clarity via
     * Communications mode + the Deep Noise Suppression toggle; Apple
     * VoiceProcessingIO). Default no-op: engines that cannot apply
     * processing leave the call unimplemented and the core never
     * requires it. The core calls this when the peer connection is
     * created and again whenever the app changes the settings; the
     * engine applies the values where its platform allows and ignores
     * the rest. No DSP lives in commonMain.
     */
    fun applyVoiceProcessing(settings: VoiceProcessingSettings) {}

    /**
     * Live local microphone input telemetry (normalized level `0f..1f`, clipping flag,
     * and Mic Check tuning state). Default no-op emits [LocalMicMeterState.IDLE].
     */
    val localMicMeter: StateFlow<LocalMicMeterState>
        get() = IDLE_LOCAL_MIC_METER

    /**
     * Start non-disruptive Mic Check tuning mode. When no call is active, opens local
     * capture-only monitoring; when a call is active, taps the existing capture stream
     * without renegotiating or dropping the peer connection.
     */
    fun startMicCheck(): Boolean = false

    /** Stop Mic Check tuning mode and release any standalone capture resources. */
    fun stopMicCheck() {}

    /**
     * Returns cumulative passive WebRTC voice transport byte counters (RX + TX) observed across
     * active and completed peer connections. Default no-op returns zeroes.
     */
    fun transportStatsSnapshot(): VoiceTransportStats = VoiceTransportStats()

    /**
     * Triggers a non-blocking asynchronous refresh of underlying WebRTC peer transport stats so
     * [transportStatsSnapshot] reflects recent audio RX/TX bytes.
     */
    fun refreshTransportStats() {}

    /**
     * Applies an optional runtime maximum outbound voice audio bitrate in bits per second
     * (e.g. under Cellular Data Saver), or `null` to restore unconstrained WebRTC defaults
     * without mutating saved voice preferences.
     */
    fun setMaxAudioBitrateBps(maxBitrateBps: Int?) {}
}

/** One WebRTC peer connection, engine-side. See [VoiceEngine] for the contract. */
interface VoicePeerConnection {
    /** Set by the core before any other call. */
    var listener: VoicePeerListener?

    /** Create the ordered data channel with [label] ("SLData"). Must precede [createOffer]. */
    fun createDataChannel(label: String): VoiceDataChannel

    /**
     * Attach the engine's microphone capture track. Must precede [createOffer].
     *
     * @return `true` if a microphone capture track was attached, or `false` when operating
     *   in listen-only mode (e.g. `RECORD_AUDIO` not granted or no capture device).
     */
    fun addMicrophoneTrack(): Boolean

    /**
     * Create an SDP offer. Pass [iceRestart] = `true` during mid-session ICE restart
     * renegotiation so the engine generates fresh ICE credentials (`ice-ufrag`/`ice-pwd`).
     */
    suspend fun createOffer(iceRestart: Boolean = false): String

    /** Apply the (core-munged) local offer SDP. */
    suspend fun setLocalDescription(sdp: String)

    /**
     * Update ICE servers (e.g. provisioned TURN relays) via `PeerConnection.setConfiguration`
     * before applying the remote answer so continual gathering can allocate relay candidates.
     */
    fun updateIceServers(iceServers: List<IceServerConfig>) {}

    /** Apply the server's answer SDP, verbatim. */
    suspend fun setRemoteDescription(sdp: String)

    /** Enable/disable microphone capture (mute). */
    fun setMicrophoneEnabled(enabled: Boolean)

    /**
     * Re-acquire platform audio focus and unmute remote voice playback without changing
     * local microphone mute, listen-only, or moderator-mute state.
     *
     * @return `true` if audio focus is active (or was successfully reacquired), `false` if
     *   the platform denied the focus request.
     */
    fun resumeAudioFocus(): Boolean = true

    /** Trigger an ICE restart on the underlying peer connection (e.g. after a network handover). */
    fun restartIce() {}

    /**
     * Whether the underlying ICE transport is currently connected (`CONNECTED` or `COMPLETED`)
     * and the peer connection has not been closed. Defaults to `false` for engines that do not
     * track live ICE state.
     */
    fun isIceConnected(): Boolean = false

    fun close()
}

/** Engine -> core notifications. May be called from any engine thread; never block. */
interface VoicePeerListener {
    fun onIceCandidate(candidate: VoiceCandidate)
    fun onIceGatheringComplete()
    fun onIceConnectionDisconnected() {}
    fun onIceConnectionConnected() {}
    fun onIceConnectionFailed()

    /** Called when platform audio focus suspends or restores local microphone capture and remote voice audio. */
    fun onAudioFocusSuspendedChanged(suspended: Boolean) {}
}

/** The ordered "SLData" data channel, engine-side. Text frames only. */
interface VoiceDataChannel {
    /** Set by the core before the offer is created. */
    var listener: VoiceDataChannelListener?

    val isOpen: Boolean

    /** Send one text frame; false when the channel is not open. */
    fun send(text: String): Boolean

    fun close()
}

/** Channel -> core notifications. May be called from any engine thread; never block. */
interface VoiceDataChannelListener {
    fun onOpen()
    fun onMessage(text: String)
}
