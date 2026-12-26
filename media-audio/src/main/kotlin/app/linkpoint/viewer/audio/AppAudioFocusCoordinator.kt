package app.linkpoint.viewer.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean

/** Effective playback focus state for shared parcel music, parcel audio media, overlay media, and 3D world audio streams. */
enum class MediaFocusState {
    /** Full playback permitted (volume scale = 1.0f). */
    GAINED,

    /** Playback permitted at reduced volume (ducked for active voice, ringtone, preview, or external transient duck). */
    DUCKED,

    /** Playback must pause because audio focus was lost transiently or permanently. */
    PAUSED,
}

/**
 * App-level Android audio focus coordinator arbitrating focus across all audio lanes:
 * WebRTC voice (`AndroidWebRtcVoiceEngine` / `VoiceAudioFocusController`), foreground incoming
 * call ringtones (`IncomingCallRingtoneController`), notification tone previews
 * (`NotificationTonePreviewController`), foreground UI chimes (`UiAudioPolicyCoordinator` /
 * `LocalUiSounds`), foreground overlay media (`MediaOverlayAudioBinder`), parcel audio streams
 * (`ParcelAudioPlayer` / `StreamPlayer`), and continuous 3D world audio (`SoundController` /
 * `AndroidSoundBackend`).
 *
 * Strict arbitration priority:
 * 1. Voice communication (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`) overrides ringtones, mic capture,
 *    dictation, tone previews, spoken readout, UI chimes, and parcel media.
 * 2. Foreground ringtone (`USAGE_NOTIFICATION_RINGTONE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`)
 *    overrides mic capture, dictation, tone previews, spoken readout, UI chimes, and parcel media.
 * 3. Microphone capture (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`) and speech dictation
 *    (`USAGE_ASSISTANT`, `CONTENT_TYPE_SPEECH`, `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`) pause
 *    parcel media and override tone previews, spoken readout, and UI chimes.
 * 4. Notification tone preview (`USAGE_NOTIFICATION`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`)
 *    overrides spoken readout, UI chimes, and parcel media.
 * 5. Spoken readout (`USAGE_ASSISTANCE_ACCESSIBILITY`, `CONTENT_TYPE_SPEECH`,
 *    `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) overrides UI chimes and ducks parcel media.
 * 6. Foreground UI chimes (`USAGE_ASSISTANCE_SONIFICATION`):
 *    - When parcel media holds focus (`isMediaFocusHeld`), grants an internal co-mixing lease
 *      without requesting raw Android `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, keeping parcel music
 *      at 100% volume (`MediaFocusState.GAINED`).
 *    - When parcel media is idle, acquires a reference-counted external
 *      `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` focus request so external music apps duck cleanly.
 * 7. Parcel media, overlay media, and 3D world audio (`AUDIOFOCUS_GAIN`) share a single grant when
 *    higher-priority lanes are idle, duck or pause while higher-priority lanes are active, and
 *    respect external permanent `AUDIOFOCUS_LOSS` and `ACTION_AUDIO_BECOMING_NOISY`. 3D world audio
 *    co-mixes with both parcel media and overlay media at full configured mixer gain.
 */
class AppAudioFocusCoordinator constructor(
    private val bridge: FocusBridge,
) {
    constructor(context: Context) : this(AndroidFocusBridge(context.applicationContext))

    private val lock = Any()
    private var voiceFocusOwner: Any? = null
    private var voiceFocusListener: ((Int) -> Unit)? = null
    private var voiceFocusActive: Boolean = false
    private var telecomVoiceActive: Boolean = false
    private var telecomVoiceHeld: Boolean = false
    private var voiceFocusTransientlyLost: Boolean = false
    private var voiceFocusGeneration: Long = 0L
    private var voiceFocusRequestToken: Long? = null

    private enum class TransientFocusLane(
        val notifyDisplacedSameLaneOwner: Boolean,
        val mediaFocusStateWhenActive: MediaFocusState,
    ) {
        RINGTONE(
            notifyDisplacedSameLaneOwner = false,
            mediaFocusStateWhenActive = MediaFocusState.DUCKED,
        ),
        MIC_CAPTURE(
            notifyDisplacedSameLaneOwner = true,
            mediaFocusStateWhenActive = MediaFocusState.PAUSED,
        ),
        DICTATION(
            notifyDisplacedSameLaneOwner = true,
            mediaFocusStateWhenActive = MediaFocusState.PAUSED,
        ),
        TONE_PREVIEW(
            notifyDisplacedSameLaneOwner = true,
            mediaFocusStateWhenActive = MediaFocusState.DUCKED,
        ),
        SPOKEN_READOUT(
            notifyDisplacedSameLaneOwner = true,
            mediaFocusStateWhenActive = MediaFocusState.DUCKED,
        ),
    }

    private class TransientLaneState {
        var owner: Any? = null
        var listener: ((Int) -> Unit)? = null
        var onAudioBecomingNoisy: (() -> Unit)? = null
        var active: Boolean = false
        var transientlyLost: Boolean = false
        var generation: Long = 0L
        var requestToken: Long? = null
    }

    private val transientLanes: EnumMap<TransientFocusLane, TransientLaneState> =
        EnumMap<TransientFocusLane, TransientLaneState>(TransientFocusLane::class.java).apply {
            for (lane in TransientFocusLane.entries) {
                this[lane] = TransientLaneState()
            }
        }

    private fun laneStateLocked(lane: TransientFocusLane): TransientLaneState = transientLanes.getValue(lane)

    private var uiChimeExternalFocusHeld: Boolean = false
    private var activeUiChimeLeaseCount: Int = 0
    private var uiChimeFocusGeneration: Long = 0L
    private var uiChimeRequestSeq: Long = 0L
    private var uiChimeFocusRequestToken: Long? = null
    private var uiChimeStopCallback: (() -> Unit)? = null

    private var overlayMediaLeaseCount: Int = 0
    private var overlayMediaLostPermanently: Boolean = false
    private var overlayMediaGeneration: Long = 0L
    private var externalMediaFocusState: MediaFocusState = MediaFocusState.GAINED

    private val _overlayMediaFocusState = MutableStateFlow(MediaFocusState.GAINED)

    /** Observable focus state applied to foreground video overlays and shared media web views. */
    val overlayMediaFocusState: StateFlow<MediaFocusState> = _overlayMediaFocusState

    private var mediaWanted: Boolean = false
    private var mediaFocusHeld: Boolean = false
    private var mediaLostPermanently: Boolean = false
    private var mediaFocusGeneration: Long = 0L
    private var mediaFocusRequestToken: Long? = null

    private var worldAudioWanted: Boolean = false
    private var worldAudioLostPermanently: Boolean = false
    private var remoteCastingActive: Boolean = false

    private val noisyReceiverSyncLock = Any()
    private var noisyReceiverRegistered: Boolean = false

    private val _mediaFocusState = MutableStateFlow(MediaFocusState.GAINED)

    /** Observable focus state applied to parcel music and parcel audio media streams. */
    val mediaFocusState: StateFlow<MediaFocusState> = _mediaFocusState

    private val _worldAudioFocusState = MutableStateFlow(MediaFocusState.GAINED)

    /** Observable focus state applied to continuous 3D world audio playback. */
    val worldAudioFocusState: StateFlow<MediaFocusState> = _worldAudioFocusState

    private val _voiceOrRingtoneFocusRevision = MutableStateFlow(0L)

    /**
     * Monotonic revision incremented whenever voice, telecom voice, incoming call ringtone focus
     * activates, or external media focus is interrupted or lost, allowing bounded cold-start
     * replay waiters to cancel immediately.
     */
    val voiceOrRingtoneFocusRevision: StateFlow<Long> = _voiceOrRingtoneFocusRevision.asStateFlow()

    val isVoiceFocusActive: Boolean
        get() = synchronized(lock) { voiceFocusActive || telecomVoiceActive }

    /**
     * Whether Linkpoint currently holds active, unheld voice focus (raw voice focus not
     * transiently lost, or an active Telecom voice call not on hold).
     */
    val isVoiceFocusActiveAndUnheld: Boolean
        get() = synchronized(lock) { hasActiveUnheldVoiceFocusLocked() }

    val isTelecomVoiceActive: Boolean
        get() = synchronized(lock) { telecomVoiceActive }

    val isTelecomVoiceHeld: Boolean
        get() = synchronized(lock) { telecomVoiceHeld }

    val isRingtoneFocusActive: Boolean
        get() = synchronized(lock) { laneStateLocked(TransientFocusLane.RINGTONE).active }

    val isMicCaptureFocusActive: Boolean
        get() = synchronized(lock) { laneStateLocked(TransientFocusLane.MIC_CAPTURE).active }

    val isDictationFocusActive: Boolean
        get() = synchronized(lock) { laneStateLocked(TransientFocusLane.DICTATION).active }

    val isTonePreviewFocusActive: Boolean
        get() = synchronized(lock) { laneStateLocked(TransientFocusLane.TONE_PREVIEW).active }

    val isSpokenReadoutFocusActive: Boolean
        get() = synchronized(lock) { laneStateLocked(TransientFocusLane.SPOKEN_READOUT).active }

    /**
     * Whether any focus lane with higher precedence than parcel media and UI audio (voice,
     * telecom call, ringtone, mic capture, speech dictation, notification tone preview, or spoken
     * readout) is currently active or transiently lost.
     */
    val hasHigherThanMediaFocus: Boolean
        get() = synchronized(lock) { hasHigherThanMediaFocusLocked() }

    val isUiChimeFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld || activeUiChimeLeaseCount > 0 }

    val isUiChimeExternalFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld }

    val activeUiChimeLeases: Int
        get() = synchronized(lock) { activeUiChimeLeaseCount }

    val activeOverlayMediaLeases: Int
        get() = synchronized(lock) { overlayMediaLeaseCount }

    val isOverlayMediaFocusActive: Boolean
        get() = synchronized(lock) { overlayMediaLeaseCount > 0 }

    val isMediaFocusHeld: Boolean
        get() = synchronized(lock) { mediaFocusHeld }

    /**
     * Whether shared media focus is currently held and paused due to an external transient focus
     * loss (`AudioManager.AUDIOFOCUS_LOSS_TRANSIENT`).
     */
    val isExternalMediaFocusPaused: Boolean
        get() = synchronized(lock) { isExternalMediaFocusPausedLocked() }

    val isWorldAudioWanted: Boolean
        get() = synchronized(lock) { worldAudioWanted }

    val isRemoteCastingActive: Boolean
        get() = synchronized(lock) { remoteCastingActive }

    private data class PreemptedTransientLane(
        val lane: TransientFocusLane,
        val token: Long? = null,
        val listener: ((Int) -> Unit)? = null,
    )

    private data class PreemptedUiChime(
        val token: Long? = null,
        val stopCallback: (() -> Unit)? = null,
    )

    private data class PreemptionEffects(
        val transientLanes: List<PreemptedTransientLane> = emptyList(),
        val uiChimeToken: Long? = null,
        val uiChimeStopCallback: (() -> Unit)? = null,
        val mediaToken: Long? = null,
    )

    private fun requestBridgeTransientFocus(
        lane: TransientFocusLane,
        token: Long,
        onFocusChange: (Int) -> Unit,
    ): Int = when (lane) {
        TransientFocusLane.RINGTONE -> bridge.requestRingtoneFocus(token, onFocusChange)
        TransientFocusLane.MIC_CAPTURE -> bridge.requestMicCaptureFocus(token, onFocusChange)
        TransientFocusLane.DICTATION -> bridge.requestDictationFocus(token, onFocusChange)
        TransientFocusLane.TONE_PREVIEW -> bridge.requestTonePreviewFocus(token, onFocusChange)
        TransientFocusLane.SPOKEN_READOUT -> bridge.requestSpokenReadoutFocus(token, onFocusChange)
    }

    private fun abandonBridgeTransientFocus(
        lane: TransientFocusLane,
        token: Long,
    ) {
        when (lane) {
            TransientFocusLane.RINGTONE -> bridge.abandonRingtoneFocus(token)
            TransientFocusLane.MIC_CAPTURE -> bridge.abandonMicCaptureFocus(token)
            TransientFocusLane.DICTATION -> bridge.abandonDictationFocus(token)
            TransientFocusLane.TONE_PREVIEW -> bridge.abandonTonePreviewFocus(token)
            TransientFocusLane.SPOKEN_READOUT -> bridge.abandonSpokenReadoutFocus(token)
        }
    }

    private fun hasHigherThanMediaFocusLocked(): Boolean = voiceFocusActive ||
        telecomVoiceActive ||
        TransientFocusLane.entries.any { lane ->
            val state = laneStateLocked(lane)
            state.active || state.transientlyLost
        }

    private fun isExternalMediaFocusPausedLocked(): Boolean = mediaFocusHeld && externalMediaFocusState == MediaFocusState.PAUSED

    private fun higherThanMediaFocusStateLocked(): MediaFocusState = if (
        voiceFocusTransientlyLost ||
        telecomVoiceHeld ||
        TransientFocusLane.entries.any { lane ->
            val state = laneStateLocked(lane)
            state.transientlyLost || (state.active && lane.mediaFocusStateWhenActive == MediaFocusState.PAUSED)
        }
    ) {
        MediaFocusState.PAUSED
    } else {
        MediaFocusState.DUCKED
    }

    private fun hasActiveUnheldVoiceFocusLocked(): Boolean = (voiceFocusActive && !voiceFocusTransientlyLost) || (telecomVoiceActive && !telecomVoiceHeld)

    private fun isCoHostedDictationActiveLocked(): Boolean {
        val state = laneStateLocked(TransientFocusLane.DICTATION)
        return state.active && state.requestToken == null
    }

    private fun hasHigherPriorityActiveTransientLaneLocked(lane: TransientFocusLane): Boolean {
        for (candidate in TransientFocusLane.entries) {
            if (candidate.ordinal >= lane.ordinal) break
            if (laneStateLocked(candidate).active) return true
        }
        return false
    }

    private fun hasHigherPriorityActiveLaneLocked(lane: TransientFocusLane): Boolean = voiceFocusActive || telecomVoiceActive || hasHigherPriorityActiveTransientLaneLocked(lane)

    private fun anyMediaLaneWantedLocked(): Boolean = (!remoteCastingActive && (mediaWanted || overlayMediaLeaseCount > 0)) || worldAudioWanted

    private fun wantsNoisyReceiverLocked(): Boolean = (!remoteCastingActive && overlayMediaLeaseCount > 0) ||
        worldAudioWanted ||
        laneStateLocked(TransientFocusLane.TONE_PREVIEW).active ||
        uiChimeExternalFocusHeld ||
        activeUiChimeLeaseCount > 0

    private fun syncNoisyReceiver() {
        synchronized(noisyReceiverSyncLock) {
            val shouldBeRegistered = synchronized(lock) { wantsNoisyReceiverLocked() }
            if (shouldBeRegistered == noisyReceiverRegistered) return
            if (shouldBeRegistered) {
                noisyReceiverRegistered = true
                val registered = runCatching {
                    bridge.registerAudioBecomingNoisyReceiver { onAudioBecomingNoisy() }
                }.isSuccess
                if (!registered) {
                    noisyReceiverRegistered = false
                }
            } else {
                noisyReceiverRegistered = false
                val _ = runCatching { bridge.unregisterAudioBecomingNoisyReceiver() }
            }
        }
    }

    private fun onAudioBecomingNoisy() {
        val tonePreviewNoisyCallback: (() -> Unit)?
        val uiChimeNoisyStopCallback: (() -> Unit)?
        val uiChimeTokenToAbandon: Long?
        val shouldPauseMediaOrOverlay: Boolean
        synchronized(lock) {
            val toneState = laneStateLocked(TransientFocusLane.TONE_PREVIEW)
            tonePreviewNoisyCallback = if (toneState.active) toneState.onAudioBecomingNoisy else null
            val hadActiveUiChime = uiChimeExternalFocusHeld || activeUiChimeLeaseCount > 0
            if (hadActiveUiChime) {
                uiChimeTokenToAbandon = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
                uiChimeExternalFocusHeld = false
                activeUiChimeLeaseCount = 0
                uiChimeFocusRequestToken = null
                uiChimeFocusGeneration++
                uiChimeNoisyStopCallback = uiChimeStopCallback
            } else {
                uiChimeTokenToAbandon = null
                uiChimeNoisyStopCallback = null
            }
            shouldPauseMediaOrOverlay = anyMediaLaneWantedLocked()
        }
        if (shouldPauseMediaOrOverlay) {
            onOverlayMediaAudioBecomingNoisy()
        }
        tonePreviewNoisyCallback?.invoke()
        if (uiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
        }
        uiChimeNoisyStopCallback?.invoke()
        syncNoisyReceiver()
    }

    private fun anyMediaLaneRecoverableLocked(): Boolean = (
        !remoteCastingActive && (
            (mediaWanted && !mediaLostPermanently) ||
                (overlayMediaLeaseCount > 0 && !overlayMediaLostPermanently)
            )
        ) || (worldAudioWanted && !worldAudioLostPermanently)

    private fun effectiveParcelMediaStateLocked(targetState: MediaFocusState): MediaFocusState = if (overlayMediaLeaseCount > 0) MediaFocusState.PAUSED else targetState

    private fun setActiveMediaLanesStateLocked(
        targetState: MediaFocusState,
        markPermanentLoss: Boolean = false,
    ) {
        if (overlayMediaLeaseCount > 0) {
            if (markPermanentLoss) {
                overlayMediaLostPermanently = true
                _overlayMediaFocusState.value = MediaFocusState.PAUSED
            } else if (!overlayMediaLostPermanently) {
                _overlayMediaFocusState.value = targetState
            }
        }
        if (mediaWanted) {
            if (markPermanentLoss) {
                mediaLostPermanently = true
                _mediaFocusState.value = MediaFocusState.PAUSED
            } else if (!mediaLostPermanently) {
                _mediaFocusState.value = effectiveParcelMediaStateLocked(targetState)
            }
        }
        if (worldAudioWanted) {
            if (markPermanentLoss) {
                worldAudioLostPermanently = true
                _worldAudioFocusState.value = MediaFocusState.PAUSED
            } else if (!worldAudioLostPermanently) {
                _worldAudioFocusState.value = targetState
            }
        }
    }

    private fun preemptMediaLocked(targetState: MediaFocusState): Long? {
        val token = if (mediaFocusHeld) mediaFocusRequestToken else null
        if (mediaFocusHeld) {
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            externalMediaFocusState = MediaFocusState.GAINED
            mediaFocusGeneration++
        }
        setActiveMediaLanesStateLocked(targetState)
        return token
    }

    private fun preemptTransientLaneLocked(
        lane: TransientFocusLane,
        onlyIfTransientlyLost: Boolean = false,
    ): PreemptedTransientLane? {
        val state = laneStateLocked(lane)
        val shouldAbandon = if (onlyIfTransientlyLost) {
            state.transientlyLost
        } else {
            state.active || state.transientlyLost || state.owner != null
        }
        if (!shouldAbandon) return null
        val token = state.requestToken
        val listener = if (state.active) state.listener else null
        state.active = false
        state.transientlyLost = false
        state.owner = null
        state.listener = null
        state.onAudioBecomingNoisy = null
        state.requestToken = null
        state.generation++
        return PreemptedTransientLane(lane = lane, token = token, listener = listener)
    }

    private fun collectParkedTransientTokensLocked(): List<Pair<TransientFocusLane, Long>> = buildList {
        for (lane in TransientFocusLane.entries) {
            val state = laneStateLocked(lane)
            if (state.transientlyLost && !state.active && state.owner == null) {
                val token = state.requestToken
                state.transientlyLost = false
                state.requestToken = null
                state.generation++
                if (token != null) {
                    add(lane to token)
                }
            }
        }
    }

    private fun abandonTransientTokens(tokens: List<Pair<TransientFocusLane, Long>>) {
        for ((lane, token) in tokens) {
            val _ = runCatching { abandonBridgeTransientFocus(lane, token) }
        }
    }

    private fun preemptUiChimeLocked(stopLeaseFreeInteractions: Boolean = false): PreemptedUiChime {
        val hadActiveLease = uiChimeExternalFocusHeld || activeUiChimeLeaseCount > 0
        val token = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
        if (hadActiveLease) {
            uiChimeExternalFocusHeld = false
            activeUiChimeLeaseCount = 0
            uiChimeFocusRequestToken = null
        }
        uiChimeFocusGeneration++
        return PreemptedUiChime(
            token = token,
            // Short interaction cues intentionally do not acquire chime focus leases.
            // External media loss must also stop them and invalidate their queued work.
            stopCallback = if (hadActiveLease || stopLeaseFreeInteractions) uiChimeStopCallback else null,
        )
    }

    private fun preemptLowerLanesForVoiceLocked(): PreemptionEffects {
        val mediaToken = preemptMediaLocked(MediaFocusState.DUCKED)
        val preemptedTransientLanes = TransientFocusLane.entries.mapNotNull { lane ->
            preemptTransientLaneLocked(lane)
        }
        val preemptedUiChime = preemptUiChimeLocked()
        return PreemptionEffects(
            transientLanes = preemptedTransientLanes,
            uiChimeToken = preemptedUiChime.token,
            uiChimeStopCallback = preemptedUiChime.stopCallback,
            mediaToken = mediaToken,
        )
    }

    private fun dispatchPreemptionEffects(effects: PreemptionEffects) {
        for (preempted in effects.transientLanes) {
            preempted.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        }
        effects.uiChimeStopCallback?.invoke()
        for (preempted in effects.transientLanes) {
            val token = preempted.token
            if (token != null) {
                val _ = runCatching { abandonBridgeTransientFocus(preempted.lane, token) }
            }
        }
        if (effects.uiChimeToken != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(effects.uiChimeToken) }
        }
        if (effects.mediaToken != null) {
            val _ = runCatching { bridge.abandonMediaFocus(effects.mediaToken) }
        }
        syncNoisyReceiver()
    }

    /**
     * Marks whether an active Android Telecom voice call is currently held (`onSetInactive`).
     *
     * While Telecom voice is active and held, parcel media transitions to [MediaFocusState.PAUSED]
     * (matching raw voice `AUDIOFOCUS_LOSS_TRANSIENT`) so parcel audio never bleeds over an
     * interrupting phone call. When hold ends, parcel media returns to
     * [higherThanMediaFocusStateLocked].
     */
    fun setTelecomVoiceHeld(held: Boolean) {
        val preemptedDictation: PreemptedTransientLane?
        synchronized(lock) {
            if (!telecomVoiceActive) {
                telecomVoiceHeld = false
                return
            }
            if (telecomVoiceHeld == held) return
            telecomVoiceHeld = held
            preemptedDictation = if (held && isCoHostedDictationActiveLocked()) {
                preemptTransientLaneLocked(TransientFocusLane.DICTATION)
            } else {
                null
            }
            setActiveMediaLanesStateLocked(
                if (held) MediaFocusState.PAUSED else higherThanMediaFocusStateLocked(),
            )
        }
        preemptedDictation?.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
    }

    /**
     * Marks whether Android Telecom currently owns OS voice communication audio focus and mode.
     *
     * When [active] is `true`, app-local lower-priority lanes (ringtone, tone preview, UI chimes,
     * and parcel media) are preempted/ducked without requesting raw `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`
     * from `AudioManager`. When [active] becomes `false`, parcel media focus is restored if desired.
     */
    fun setTelecomVoiceActive(active: Boolean) {
        if (active) {
            val effects: PreemptionEffects
            val previousVoiceTokenToAbandon: Long?
            synchronized(lock) {
                if (telecomVoiceActive) return
                telecomVoiceActive = true
                telecomVoiceHeld = false
                _voiceOrRingtoneFocusRevision.value += 1L
                effects = preemptLowerLanesForVoiceLocked()
                previousVoiceTokenToAbandon = if (voiceFocusActive || voiceFocusOwner != null) {
                    voiceFocusRequestToken
                } else {
                    null
                }
                if (voiceFocusActive || voiceFocusOwner != null) {
                    voiceFocusActive = false
                    voiceFocusTransientlyLost = false
                    voiceFocusOwner = null
                    voiceFocusListener = null
                    voiceFocusRequestToken = null
                    voiceFocusGeneration++
                }
            }
            dispatchPreemptionEffects(effects)
            if (previousVoiceTokenToAbandon != null) {
                val _ = runCatching { bridge.abandonVoiceFocus(previousVoiceTokenToAbandon) }
            }
        } else {
            val shouldRestoreMedia = synchronized(lock) {
                if (!telecomVoiceActive) {
                    telecomVoiceHeld = false
                    return
                }
                telecomVoiceActive = false
                telecomVoiceHeld = false
                anyMediaLaneRecoverableLocked() && !hasHigherThanMediaFocusLocked()
            }
            if (shouldRestoreMedia) {
                val _ = requestMediaFocusIfIdle()
            }
        }
    }

    /**
     * Request voice communication focus (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`).
     * Preempts any active ringtone, tone preview, external UI chime focus, and parcel media focus
     * so Android never fires a self-inflicted focus loss on voice.
     */
    fun requestVoiceFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val effects: PreemptionEffects
        val previousVoiceTokenToAbandon: Long?
        val gen: Long
        synchronized(lock) {
            effects = preemptLowerLanesForVoiceLocked()
            previousVoiceTokenToAbandon = if (voiceFocusActive || voiceFocusOwner != null) {
                voiceFocusRequestToken
            } else {
                null
            }
            voiceFocusActive = false
            voiceFocusTransientlyLost = false
            gen = ++voiceFocusGeneration
            voiceFocusOwner = owner
            voiceFocusListener = onFocusChange
            voiceFocusRequestToken = gen
        }

        dispatchPreemptionEffects(effects)
        if (previousVoiceTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonVoiceFocus(previousVoiceTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestVoiceFocus(gen) { change -> onVoiceFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        val effectiveResult = synchronized(lock) {
            if (voiceFocusGeneration != gen) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                voiceFocusActive = true
                _voiceOrRingtoneFocusRevision.value += 1L
                setActiveMediaLanesStateLocked(MediaFocusState.DUCKED)
                result
            } else {
                voiceFocusActive = false
                if (voiceFocusOwner === owner) {
                    voiceFocusOwner = null
                    voiceFocusListener = null
                }
                if (voiceFocusRequestToken == gen) {
                    voiceFocusRequestToken = null
                }
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonVoiceFocus(gen) }
        }
        return effectiveResult
    }

    /**
     * Abandon voice communication focus for [owner].
     *
     * When [externalLoss] is `false` (normal call end / release), parcel media focus is restored
     * if parcel streams still want playback. When [externalLoss] is `true` (another app took
     * `AUDIOFOCUS_LOSS`), parcel media stays paused so Linkpoint does not steal focus back.
     */
    fun abandonVoiceFocus(
        owner: Any,
        externalLoss: Boolean = false,
    ) {
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (voiceFocusOwner !== owner) return
            tokenToAbandon = voiceFocusRequestToken
            voiceFocusOwner = null
            voiceFocusListener = null
            voiceFocusActive = false
            voiceFocusTransientlyLost = false
            voiceFocusRequestToken = null
            voiceFocusGeneration++
            if (externalLoss) {
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                shouldRestoreMedia = false
            } else {
                shouldRestoreMedia = anyMediaLaneRecoverableLocked() && !hasHigherThanMediaFocusLocked()
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonVoiceFocus(tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
    }

    /**
     * Request transient ringtone focus (`USAGE_NOTIFICATION_RINGTONE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`)
     * for foreground incoming call ringing. Denied if voice communication focus is active;
     * preempts any active tone preview, external UI chime focus, and parcel media focus.
     */
    fun requestRingtoneFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int = requestTransientLaneFocus(TransientFocusLane.RINGTONE, owner, onFocusChange)

    /**
     * Abandon foreground ringtone focus for [owner] and restore parcel media focus when neither
     * voice communication, tone preview, permanent external focus loss, nor transient external
     * focus loss is active.
     *
     * When [externalLoss] is `true` (another app took `AUDIOFOCUS_LOSS`), parcel media stays
     * paused so Linkpoint does not steal focus back. When [transientExternalLoss] is `true` (or
     * transient external loss was recorded on the ringtone lane) and parcel media wants playback,
     * the interrupted focus token stays parked until Android delivers `AUDIOFOCUS_GAIN` or
     * `AUDIOFOCUS_LOSS`, keeping parcel media paused during the interruption.
     */
    fun abandonRingtoneFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        abandonTransientLaneFocus(TransientFocusLane.RINGTONE, owner, externalLoss, transientExternalLoss)
    }

    /**
     * Request exclusive transient microphone capture focus (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`)
     * for on-device sound clip recording. Denied while voice communication or foreground ringtone
     * focus is active; pauses parcel media (`MediaFocusState.PAUSED`) and preempts tone previews,
     * spoken readouts, and UI chimes until [abandonMicCaptureFocus] is called.
     */
    fun requestMicCaptureFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int = requestTransientLaneFocus(TransientFocusLane.MIC_CAPTURE, owner, onFocusChange)

    /**
     * Abandon microphone capture focus for [owner] and restore parcel media focus when
     * higher-priority lanes are idle and neither permanent nor transient external focus loss is
     * active.
     */
    fun abandonMicCaptureFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        abandonTransientLaneFocus(TransientFocusLane.MIC_CAPTURE, owner, externalLoss, transientExternalLoss)
    }

    /**
     * Request exclusive transient speech dictation focus (`USAGE_ASSISTANT`,
     * `CONTENT_TYPE_SPEECH`, `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`) for chat voice dictation.
     * Denied while voice communication, foreground ringtone, or mic capture focus is active;
     * pauses parcel media (`MediaFocusState.PAUSED`) and preempts tone previews, spoken readouts,
     * and UI chimes until [abandonDictationFocus] is called.
     *
     * When [allowDuringActiveVoice] is `true` and Linkpoint already holds active, unheld voice
     * focus without active ringtone or mic capture lanes, grants an app-local co-hosted dictation
     * lease without issuing a conflicting Android OS focus request.
     */
    fun requestDictationFocus(
        owner: Any,
        allowDuringActiveVoice: Boolean = false,
        onFocusChange: (Int) -> Unit = {},
    ): Int = requestTransientLaneFocus(
        lane = TransientFocusLane.DICTATION,
        owner = owner,
        onFocusChange = onFocusChange,
        allowCoHostedDuringActiveVoice = allowDuringActiveVoice,
    )

    /**
     * Abandon speech dictation focus for [owner] and restore parcel media focus when
     * higher-priority lanes are idle and neither permanent nor transient external focus loss is
     * active.
     */
    fun abandonDictationFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        abandonTransientLaneFocus(TransientFocusLane.DICTATION, owner, externalLoss, transientExternalLoss)
    }

    /**
     * Request transient notification tone preview focus (`USAGE_NOTIFICATION`,
     * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`). Denied while voice communication, foreground
     * ringtone, or mic capture focus is active; ducks parcel media until [abandonTonePreviewFocus]
     * is called.
     */
    fun requestTonePreviewFocus(
        owner: Any,
        onAudioBecomingNoisy: (() -> Unit)? = null,
        onFocusChange: (Int) -> Unit = {},
    ): Int = requestTransientLaneFocus(
        lane = TransientFocusLane.TONE_PREVIEW,
        owner = owner,
        onFocusChange = onFocusChange,
        onAudioBecomingNoisy = onAudioBecomingNoisy,
    )

    /**
     * Abandon notification tone preview focus for [owner] and restore parcel media focus when
     * higher-priority lanes are idle and neither permanent nor transient external focus loss is
     * active.
     *
     * When [externalLoss] is `true` (another app took `AUDIOFOCUS_LOSS`), parcel media stays
     * paused so Linkpoint does not steal focus back. When [transientExternalLoss] is `true` (or
     * transient external loss was recorded on the tone preview lane) and parcel media wants
     * playback, the interrupted focus token stays parked until Android delivers `AUDIOFOCUS_GAIN`
     * or `AUDIOFOCUS_LOSS`, keeping parcel media paused during the interruption.
     */
    fun abandonTonePreviewFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        abandonTransientLaneFocus(TransientFocusLane.TONE_PREVIEW, owner, externalLoss, transientExternalLoss)
    }

    /**
     * Request transient spoken readout focus (`USAGE_ASSISTANCE_ACCESSIBILITY`,
     * `CONTENT_TYPE_SPEECH`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`). Denied while WebRTC voice,
     * Telecom calls, foreground ringtones, mic capture, or notification tone previews are active;
     * preempts UI chimes and ducks parcel media and external media apps until
     * [abandonSpokenReadoutFocus] is called.
     */
    fun requestSpokenReadoutFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int = requestTransientLaneFocus(TransientFocusLane.SPOKEN_READOUT, owner, onFocusChange)

    /**
     * Abandon spoken readout focus for [owner] and restore parcel media focus when higher-priority
     * lanes are idle and neither permanent nor transient external focus loss is active.
     */
    fun abandonSpokenReadoutFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        abandonTransientLaneFocus(TransientFocusLane.SPOKEN_READOUT, owner, externalLoss, transientExternalLoss)
    }

    private fun requestTransientLaneFocus(
        lane: TransientFocusLane,
        owner: Any,
        onFocusChange: (Int) -> Unit,
        onAudioBecomingNoisy: (() -> Unit)? = null,
        allowCoHostedDuringActiveVoice: Boolean = false,
    ): Int {
        val effects: PreemptionEffects
        val previousTokenToAbandon: Long?
        val gen: Long
        val coHostedWithVoice: Boolean
        synchronized(lock) {
            coHostedWithVoice = allowCoHostedDuringActiveVoice && (voiceFocusActive || telecomVoiceActive)
            if (coHostedWithVoice) {
                if (!hasActiveUnheldVoiceFocusLocked() || hasHigherPriorityActiveTransientLaneLocked(lane)) {
                    return AudioManager.AUDIOFOCUS_REQUEST_FAILED
                }
            } else if (hasHigherPriorityActiveLaneLocked(lane)) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            val mediaToken = preemptMediaLocked(lane.mediaFocusStateWhenActive)
            val state = laneStateLocked(lane)
            previousTokenToAbandon = if (state.active || state.transientlyLost || state.owner != null) {
                state.requestToken
            } else {
                null
            }
            val preemptedSameLaneListener = if (
                lane.notifyDisplacedSameLaneOwner &&
                state.active &&
                state.owner !== owner
            ) {
                state.listener
            } else {
                null
            }
            val preemptedTransientLanes = buildList {
                for (candidate in TransientFocusLane.entries) {
                    when {
                        candidate.ordinal < lane.ordinal -> {
                            preemptTransientLaneLocked(candidate, onlyIfTransientlyLost = true)?.let(::add)
                        }

                        candidate == lane -> {
                            if (preemptedSameLaneListener != null) {
                                add(PreemptedTransientLane(lane = lane, listener = preemptedSameLaneListener))
                            }
                        }

                        else -> {
                            preemptTransientLaneLocked(candidate)?.let(::add)
                        }
                    }
                }
            }
            val preemptedUiChime = preemptUiChimeLocked()
            effects = PreemptionEffects(
                transientLanes = preemptedTransientLanes,
                uiChimeToken = preemptedUiChime.token,
                uiChimeStopCallback = preemptedUiChime.stopCallback,
                mediaToken = mediaToken,
            )
            state.active = coHostedWithVoice
            state.transientlyLost = false
            gen = ++state.generation
            state.owner = owner
            state.listener = onFocusChange
            state.onAudioBecomingNoisy = onAudioBecomingNoisy
            state.requestToken = if (coHostedWithVoice) null else gen
        }

        dispatchPreemptionEffects(effects)
        if (previousTokenToAbandon != null) {
            val _ = runCatching { abandonBridgeTransientFocus(lane, previousTokenToAbandon) }
        }
        if (coHostedWithVoice) {
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        val result = runCatching {
            requestBridgeTransientFocus(lane, gen) { change -> onTransientLaneFocusChange(lane, gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            val state = laneStateLocked(lane)
            if (state.generation != gen || hasHigherPriorityActiveLaneLocked(lane)) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (state.generation == gen && state.owner === owner) {
                    state.owner = null
                    state.listener = null
                    state.onAudioBecomingNoisy = null
                    state.active = false
                    state.requestToken = null
                }
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                state.active = true
                if (lane == TransientFocusLane.RINGTONE) {
                    _voiceOrRingtoneFocusRevision.value += 1L
                }
                setActiveMediaLanesStateLocked(lane.mediaFocusStateWhenActive)
                result
            } else {
                state.active = false
                if (state.owner === owner) {
                    state.owner = null
                    state.listener = null
                    state.onAudioBecomingNoisy = null
                }
                if (state.requestToken == gen) {
                    state.requestToken = null
                }
                restoreMedia = effects.mediaToken != null && anyMediaLaneRecoverableLocked() && !hasHigherThanMediaFocusLocked()
                if (!restoreMedia && anyMediaLaneWantedLocked() && !mediaFocusHeld && !hasHigherThanMediaFocusLocked()) {
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                }
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { abandonBridgeTransientFocus(lane, gen) }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
        return effectiveResult
    }

    private fun abandonTransientLaneFocus(
        lane: TransientFocusLane,
        owner: Any,
        externalLoss: Boolean,
        transientExternalLoss: Boolean,
    ) {
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            val state = laneStateLocked(lane)
            if (state.owner !== owner) return
            val isTransientLoss = !externalLoss && (transientExternalLoss || state.transientlyLost)
            if (isTransientLoss && anyMediaLaneRecoverableLocked() && state.requestToken != null) {
                state.owner = null
                state.listener = null
                state.onAudioBecomingNoisy = null
                state.active = false
                state.transientlyLost = true
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                tokenToAbandon = null
                shouldRestoreMedia = false
            } else {
                tokenToAbandon = state.requestToken
                state.owner = null
                state.listener = null
                state.onAudioBecomingNoisy = null
                state.active = false
                state.transientlyLost = false
                state.requestToken = null
                state.generation++
                if (externalLoss) {
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                    shouldRestoreMedia = false
                } else if (isTransientLoss) {
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                    shouldRestoreMedia = false
                } else if (hasHigherThanMediaFocusLocked()) {
                    setActiveMediaLanesStateLocked(higherThanMediaFocusStateLocked())
                    shouldRestoreMedia = false
                } else {
                    shouldRestoreMedia = anyMediaLaneRecoverableLocked()
                    if (shouldRestoreMedia) {
                        // Publish the restored state atomically with the lane
                        // going inactive; requestMediaFocusIfIdle() below
                        // corrects to PAUSED if the bridge request fails.
                        setActiveMediaLanesStateLocked(MediaFocusState.GAINED)
                    }
                }
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { abandonBridgeTransientFocus(lane, tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
    }

    /**
     * Registers a callback invoked outside the coordinator lock whenever active UI chime leases
     * are preempted by a higher-priority focus lane, interrupted by external `AUDIOFOCUS_LOSS` /
     * `AUDIOFOCUS_LOSS_TRANSIENT`, or halted by an `ACTION_AUDIO_BECOMING_NOISY` disconnect.
     */
    fun registerUiChimeStopCallback(onStop: () -> Unit) {
        synchronized(lock) {
            uiChimeStopCallback = onStop
        }
    }

    /**
     * Unregisters a previously registered UI chime stop callback if it is still the active handler.
     */
    fun unregisterUiChimeStopCallback(onStop: () -> Unit) {
        synchronized(lock) {
            if (uiChimeStopCallback === onStop) {
                uiChimeStopCallback = null
            }
        }
    }

    /**
     * Acquire a reference-counted foreground UI chime focus lease.
     *
     * - Returns `null` when voice, ringtone, tone preview, or spoken readout focus is active or
     *   transiently lost.
     * - When parcel media already holds focus ([isMediaFocusHeld]), grants an internal co-mixing
     *   lease without requesting raw Android `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, keeping parcel
     *   music at 100% volume (`MediaFocusState.GAINED`).
     * - When parcel media is idle, acquires a single shared Android
     *   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` request so external music apps duck cleanly.
     */
    fun acquireUiChimeLease(): UiChimeFocusLease? {
        var gen = 0L
        var requestToken = 0L
        var immediateLease: UiChimeFocusLease? = null
        synchronized(lock) {
            if (hasHigherThanMediaFocusLocked()) return null
            if (mediaFocusHeld) {
                if (externalMediaFocusState == MediaFocusState.PAUSED) return null
                activeUiChimeLeaseCount++
                immediateLease = UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = false)
            } else if (uiChimeExternalFocusHeld) {
                activeUiChimeLeaseCount++
                immediateLease = UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = true)
            } else {
                gen = uiChimeFocusGeneration
                requestToken = ++uiChimeRequestSeq
            }
        }
        if (immediateLease != null) {
            syncNoisyReceiver()
            return immediateLease
        }

        val result = runCatching {
            bridge.requestUiChimeFocus(requestToken) { change ->
                onUiChimeFocusChange(gen, requestToken, change)
            }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return null
        }

        var abandonSuperseded = false
        val lease = synchronized(lock) {
            if (uiChimeFocusGeneration != gen || hasHigherThanMediaFocusLocked()) {
                abandonSuperseded = true
                null
            } else if (mediaFocusHeld) {
                // Parcel media acquired AUDIOFOCUS_GAIN while the UI chime request was in flight;
                // abandon the transient external request and either deny while paused or co-mix.
                abandonSuperseded = true
                if (externalMediaFocusState == MediaFocusState.PAUSED) {
                    null
                } else {
                    activeUiChimeLeaseCount++
                    UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = false)
                }
            } else if (uiChimeExternalFocusHeld) {
                // Another concurrent idle UI chime request already established external focus in
                // this generation; abandon our redundant OS token and share the active grant.
                abandonSuperseded = true
                activeUiChimeLeaseCount++
                UiChimeFocusLease(generation = gen, externalFocus = true)
            } else {
                uiChimeExternalFocusHeld = true
                uiChimeFocusRequestToken = requestToken
                activeUiChimeLeaseCount++
                UiChimeFocusLease(generation = gen, externalFocus = true)
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonUiChimeFocus(requestToken) }
        }
        if (lease != null) {
            syncNoisyReceiver()
        }
        return lease
    }

    /**
     * Releases a previously acquired [UiChimeFocusLease]. Idempotent; abandons Android transient
     * focus only when the final active external lease completes.
     */
    fun releaseUiChimeLease(lease: UiChimeFocusLease) {
        if (!lease.markReleased()) return
        val tokenToAbandon = synchronized(lock) {
            if (lease.generation != uiChimeFocusGeneration || activeUiChimeLeaseCount == 0) {
                null
            } else {
                activeUiChimeLeaseCount = (activeUiChimeLeaseCount - 1).coerceAtLeast(0)
                if (activeUiChimeLeaseCount == 0 && uiChimeExternalFocusHeld) {
                    val token = uiChimeFocusRequestToken
                    uiChimeExternalFocusHeld = false
                    uiChimeFocusRequestToken = null
                    token
                } else {
                    null
                }
            }
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(tokenToAbandon) }
        }
        syncNoisyReceiver()
    }

    /**
     * Immediately abandons any held UI chime transient focus (e.g. on background transition) and
     * invalidates outstanding leases so late `finally` releases do not double-abandon.
     */
    fun abandonUiChimeFocus() {
        val tokenToAbandon = synchronized(lock) {
            val token = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            uiChimeExternalFocusHeld = false
            activeUiChimeLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeFocusGeneration++
            token
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(tokenToAbandon) }
        }
        syncNoisyReceiver()
    }

    /**
     * Acquire a reference-counted overlay media focus lease for foreground video overlays or
     * shared media web views.
     *
     * Ranked below voice, ringtone, mic capture, tone preview, and spoken readout, and above
     * parcel background streams:
     * - Pauses active parcel background streams (`mediaFocusState = PAUSED`) while active.
     * - Acquires Android `AUDIOFOCUS_GAIN` when higher lanes are idle and no shared media grant
     *   is already held.
     * - Reflects higher-lane ducking/pausing in [overlayMediaFocusState].
     */
    fun acquireOverlayMediaLease(): OverlayMediaFocusLease {
        val lease: OverlayMediaFocusLease
        val needRequest: Boolean
        synchronized(lock) {
            overlayMediaLeaseCount++
            overlayMediaLostPermanently = false
            lease = OverlayMediaFocusLease(generation = overlayMediaGeneration)
            if (mediaWanted && !mediaLostPermanently) {
                _mediaFocusState.value = MediaFocusState.PAUSED
            }
            if (remoteCastingActive) {
                _overlayMediaFocusState.value = MediaFocusState.GAINED
                needRequest = false
            } else if (hasHigherThanMediaFocusLocked()) {
                _overlayMediaFocusState.value = higherThanMediaFocusStateLocked()
                needRequest = false
            } else if (mediaFocusHeld) {
                _overlayMediaFocusState.value = externalMediaFocusState
                needRequest = false
            } else {
                needRequest = true
            }
        }
        if (needRequest) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
        return lease
    }

    /**
     * Release a previously acquired [OverlayMediaFocusLease]. Idempotent.
     *
     * When the final active overlay lease is released, restores parcel background streams if
     * wanted and eligible, or abandons Android `AUDIOFOCUS_GAIN` when parcel streams are idle.
     */
    fun releaseOverlayMediaLease(lease: OverlayMediaFocusLease) {
        if (!lease.markReleased()) return
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        val needRestoreMedia: Boolean
        synchronized(lock) {
            if (lease.generation != overlayMediaGeneration) return
            overlayMediaLeaseCount = (overlayMediaLeaseCount - 1).coerceAtLeast(0)
            if (overlayMediaLeaseCount > 0) return
            overlayMediaLostPermanently = false
            _overlayMediaFocusState.value = MediaFocusState.GAINED
            if (!anyMediaLaneRecoverableLocked()) {
                mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
                if (mediaFocusHeld) {
                    mediaFocusHeld = false
                    mediaFocusRequestToken = null
                    externalMediaFocusState = MediaFocusState.GAINED
                    mediaFocusGeneration++
                }
                parkedTokensToAbandon = collectParkedTransientTokensLocked()
                if (mediaWanted && mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                if (worldAudioWanted && worldAudioLostPermanently) {
                    _worldAudioFocusState.value = MediaFocusState.PAUSED
                }
                needRestoreMedia = false
            } else if (hasHigherThanMediaFocusLocked()) {
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                val higherState = higherThanMediaFocusStateLocked()
                setActiveMediaLanesStateLocked(higherState)
                needRestoreMedia = false
            } else if (mediaFocusHeld) {
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                setActiveMediaLanesStateLocked(externalMediaFocusState)
                needRestoreMedia = false
            } else {
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRestoreMedia = true
            }
        }
        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        if (needRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
    }

    /**
     * Explicitly recover overlay media focus after a permanent external `AUDIOFOCUS_LOSS` or
     * noisy-output disconnect (e.g. user tapped Play again). Respects higher-priority lanes.
     */
    fun requestOverlayMediaFocusRecovery(): MediaFocusState {
        val shouldRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            overlayMediaLostPermanently = false
            if (overlayMediaLeaseCount == 0 || remoteCastingActive) {
                shouldRequest = false
                currentState = _overlayMediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                shouldRequest = false
                val state = higherThanMediaFocusStateLocked()
                _overlayMediaFocusState.value = state
                currentState = state
            } else if (mediaFocusHeld) {
                shouldRequest = false
                _overlayMediaFocusState.value = externalMediaFocusState
                currentState = externalMediaFocusState
            } else {
                shouldRequest = true
                currentState = _overlayMediaFocusState.value
            }
        }
        if (shouldRequest) {
            val _ = requestMediaFocusIfIdle()
            return _overlayMediaFocusState.value
        }
        return currentState
    }

    /**
     * Handle a noisy audio output disconnect reported by an active video overlay player.
     * Abandons held `AUDIOFOCUS_GAIN` and moves overlay (and parcel) media into permanent pause
     * state until the user explicitly resumes playback.
     */
    fun onOverlayMediaAudioBecomingNoisy() {
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        synchronized(lock) {
            if (!anyMediaLaneWantedLocked()) return
            setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
            mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            externalMediaFocusState = MediaFocusState.GAINED
            mediaFocusGeneration++
            parkedTokensToAbandon = collectParkedTransientTokensLocked()
        }
        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
    }

    /**
     * Update whether any parcel stream (music and/or audio media) currently wants playback.
     * Shares a single Android `AUDIOFOCUS_GAIN` grant across both streams when higher-priority
     * lanes are idle, and never requests `AUDIOFOCUS_GAIN` while voice, ringtone, or tone preview
     * holds focus.
     */
    fun setMediaPlaybackWanted(wanted: Boolean): MediaFocusState {
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        val needRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            val wasWanted = mediaWanted
            mediaWanted = wanted
            if (!wanted) {
                mediaLostPermanently = false
                if (!anyMediaLaneRecoverableLocked()) {
                    mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
                    if (mediaFocusHeld) {
                        mediaFocusHeld = false
                        mediaFocusRequestToken = null
                        externalMediaFocusState = MediaFocusState.GAINED
                        mediaFocusGeneration++
                    }
                    parkedTokensToAbandon = collectParkedTransientTokensLocked()
                } else {
                    mediaTokenToAbandon = null
                    parkedTokensToAbandon = emptyList()
                }
                _mediaFocusState.value = MediaFocusState.GAINED
                needRequest = false
                currentState = MediaFocusState.GAINED
            } else if (remoteCastingActive) {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _mediaFocusState.value = MediaFocusState.GAINED
                currentState = MediaFocusState.GAINED
            } else if (wasWanted && mediaLostPermanently) {
                // External app took permanent focus or output became noisy while parcel audio
                // remained configured on; do not steal focus back or un-pause until the user
                // explicitly restarts/reconnects playback.
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (hasHigherThanMediaFocusLocked()) {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                val state = effectiveParcelMediaStateLocked(higherThanMediaFocusStateLocked())
                _mediaFocusState.value = state
                currentState = state
            } else if (overlayMediaLeaseCount > 0) {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (mediaFocusHeld) {
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _mediaFocusState.value = externalMediaFocusState
                currentState = externalMediaFocusState
            } else {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = true
                currentState = _mediaFocusState.value
            }
        }

        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        return if (needRequest) {
            requestMediaFocusIfIdle()
        } else {
            currentState
        }
    }

    /**
     * Handle a noisy audio output disconnect (e.g. headphones unplugged or Bluetooth disconnected)
     * reported by [StreamPlayer]. Abandons held `AUDIOFOCUS_GAIN` and moves parcel media into
     * permanent pause state until the user explicitly resumes playback or media becomes unwanted.
     */
    fun onMediaAudioBecomingNoisy() {
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        synchronized(lock) {
            if (!anyMediaLaneWantedLocked()) return
            setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
            mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            externalMediaFocusState = MediaFocusState.GAINED
            mediaFocusGeneration++
            parkedTokensToAbandon = collectParkedTransientTokensLocked()
        }
        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
    }

    /**
     * Explicitly recover parcel media focus after an external `AUDIOFOCUS_LOSS` (e.g. user tapped
     * reconnect or Play Media). Still respects active voice, ringtone, tone preview, spoken
     * readout, and foreground overlay priority.
     */
    fun requestMediaFocusRecovery(): MediaFocusState {
        val shouldRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            mediaLostPermanently = false
            if (!mediaWanted || remoteCastingActive) {
                shouldRequest = false
                currentState = _mediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                shouldRequest = false
                val state = effectiveParcelMediaStateLocked(higherThanMediaFocusStateLocked())
                _mediaFocusState.value = state
                currentState = state
            } else if (overlayMediaLeaseCount > 0) {
                shouldRequest = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (mediaFocusHeld) {
                shouldRequest = false
                _mediaFocusState.value = externalMediaFocusState
                currentState = externalMediaFocusState
            } else {
                shouldRequest = true
                currentState = _mediaFocusState.value
            }
        }
        return if (shouldRequest) requestMediaFocusIfIdle() else currentState
    }

    /**
     * Update whether continuous 3D world audio currently wants foreground playback.
     *
     * Shares the coordinator's single Android `AUDIOFOCUS_GAIN` grant with parcel media and
     * overlay media when higher-priority lanes are idle, co-mixing with both at full configured
     * mixer gain. Keeps the `ACTION_AUDIO_BECOMING_NOISY` receiver registered whenever 3D world
     * audio is wanted, and never auto-resumes after permanent focus loss or noisy disconnect.
     */
    fun setWorldAudioWanted(wanted: Boolean): MediaFocusState {
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        val needRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            val wasWanted = worldAudioWanted
            worldAudioWanted = wanted
            if (!wanted) {
                worldAudioLostPermanently = false
                if (!anyMediaLaneRecoverableLocked()) {
                    mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
                    if (mediaFocusHeld) {
                        mediaFocusHeld = false
                        mediaFocusRequestToken = null
                        externalMediaFocusState = MediaFocusState.GAINED
                        mediaFocusGeneration++
                    }
                    parkedTokensToAbandon = collectParkedTransientTokensLocked()
                } else {
                    mediaTokenToAbandon = null
                    parkedTokensToAbandon = emptyList()
                }
                _worldAudioFocusState.value = MediaFocusState.GAINED
                needRequest = false
                currentState = MediaFocusState.GAINED
            } else if (wasWanted && worldAudioLostPermanently) {
                // External app took permanent focus or output became noisy while 3D world audio
                // remained wanted; do not steal focus back or un-pause until explicit user recovery.
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _worldAudioFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (hasHigherThanMediaFocusLocked()) {
                worldAudioLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                val state = higherThanMediaFocusStateLocked()
                _worldAudioFocusState.value = state
                currentState = state
            } else if (mediaFocusHeld) {
                worldAudioLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = false
                _worldAudioFocusState.value = externalMediaFocusState
                currentState = externalMediaFocusState
            } else {
                worldAudioLostPermanently = false
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                needRequest = true
                currentState = _worldAudioFocusState.value
            }
        }

        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        val finalState = if (needRequest) {
            val _ = requestMediaFocusIfIdle()
            _worldAudioFocusState.value
        } else {
            currentState
        }
        syncNoisyReceiver()
        return finalState
    }

    /**
     * Explicitly recover 3D world audio focus after a permanent external `AUDIOFOCUS_LOSS` or
     * `ACTION_AUDIO_BECOMING_NOISY` disconnect (e.g. user unmuted, enabled 3D sounds, adjusted
     * sound/master volume, or tapped Resume). Respects active higher-priority lanes.
     */
    fun requestWorldAudioFocusRecovery(): MediaFocusState {
        val shouldRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            worldAudioLostPermanently = false
            if (!worldAudioWanted) {
                shouldRequest = false
                currentState = _worldAudioFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                shouldRequest = false
                val state = higherThanMediaFocusStateLocked()
                _worldAudioFocusState.value = state
                currentState = state
            } else if (mediaFocusHeld) {
                shouldRequest = false
                _worldAudioFocusState.value = externalMediaFocusState
                currentState = externalMediaFocusState
            } else {
                shouldRequest = true
                currentState = _worldAudioFocusState.value
            }
        }
        val finalState = if (shouldRequest) {
            val _ = requestMediaFocusIfIdle()
            _worldAudioFocusState.value
        } else {
            currentState
        }
        syncNoisyReceiver()
        return finalState
    }

    /**
     * Marks whether parcel or overlay media is currently casting remotely via Google Cast.
     *
     * When [active] is `true`, releases local `AUDIOFOCUS_GAIN` for parcel and overlay media
     * (unless 3D world audio still needs it) without affecting WebRTC voice, UI chimes, ringtones,
     * dictation, or spoken readout on the phone.
     */
    fun setRemoteCastingActive(active: Boolean) {
        val mediaTokenToAbandon: Long?
        val parkedTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        val shouldRestoreLocalMedia: Boolean
        synchronized(lock) {
            if (remoteCastingActive == active) return
            remoteCastingActive = active
            if (active) {
                if (!anyMediaLaneRecoverableLocked()) {
                    mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
                    if (mediaFocusHeld) {
                        mediaFocusHeld = false
                        mediaFocusRequestToken = null
                        externalMediaFocusState = MediaFocusState.GAINED
                        mediaFocusGeneration++
                    }
                    parkedTokensToAbandon = collectParkedTransientTokensLocked()
                } else {
                    mediaTokenToAbandon = null
                    parkedTokensToAbandon = emptyList()
                }
                shouldRestoreLocalMedia = false
            } else {
                mediaTokenToAbandon = null
                parkedTokensToAbandon = emptyList()
                shouldRestoreLocalMedia = anyMediaLaneRecoverableLocked() &&
                    !hasHigherThanMediaFocusLocked() &&
                    !mediaFocusHeld
            }
        }
        abandonTransientTokens(parkedTokensToAbandon)
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        if (shouldRestoreLocalMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
    }

    /** Abandon all held voice, ringtone, mic capture, dictation, tone preview, spoken readout, UI chime, and media audio focus requests cleanly. Idempotent. */
    fun release() {
        val voiceTokenToAbandon: Long?
        val transientTokensToAbandon: List<Pair<TransientFocusLane, Long>>
        val uiChimeTokenToAbandon: Long?
        val mediaTokenToAbandon: Long?
        synchronized(lock) {
            voiceTokenToAbandon = if (voiceFocusActive || voiceFocusOwner != null) voiceFocusRequestToken else null
            transientTokensToAbandon = buildList {
                for (lane in TransientFocusLane.entries) {
                    val state = laneStateLocked(lane)
                    if (state.active || state.transientlyLost || state.owner != null) {
                        state.requestToken?.let { token -> add(lane to token) }
                    }
                    state.owner = null
                    state.listener = null
                    state.onAudioBecomingNoisy = null
                    state.active = false
                    state.transientlyLost = false
                    state.requestToken = null
                    state.generation++
                }
            }
            uiChimeTokenToAbandon = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
            voiceFocusOwner = null
            voiceFocusListener = null
            voiceFocusActive = false
            telecomVoiceActive = false
            telecomVoiceHeld = false
            voiceFocusTransientlyLost = false
            voiceFocusRequestToken = null
            voiceFocusGeneration++
            uiChimeExternalFocusHeld = false
            activeUiChimeLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeStopCallback = null
            uiChimeFocusGeneration++
            overlayMediaLeaseCount = 0
            overlayMediaLostPermanently = false
            overlayMediaGeneration++
            externalMediaFocusState = MediaFocusState.GAINED
            _overlayMediaFocusState.value = MediaFocusState.GAINED
            mediaWanted = false
            mediaFocusHeld = false
            mediaLostPermanently = false
            mediaFocusRequestToken = null
            mediaFocusGeneration++
            _mediaFocusState.value = MediaFocusState.GAINED
            worldAudioWanted = false
            worldAudioLostPermanently = false
            remoteCastingActive = false
            _worldAudioFocusState.value = MediaFocusState.GAINED
        }
        if (voiceTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonVoiceFocus(voiceTokenToAbandon) }
        }
        abandonTransientTokens(transientTokensToAbandon)
        if (uiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
        }
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        syncNoisyReceiver()
    }

    private fun requestMediaFocusIfIdle(): MediaFocusState {
        val gen: Long
        val uiChimeTokenToAbandon: Long?
        synchronized(lock) {
            if (!anyMediaLaneRecoverableLocked()) return _mediaFocusState.value
            if (hasHigherThanMediaFocusLocked()) {
                val state = higherThanMediaFocusStateLocked()
                setActiveMediaLanesStateLocked(state)
                return _mediaFocusState.value
            }
            if (mediaFocusHeld) return _mediaFocusState.value
            uiChimeTokenToAbandon = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            if (uiChimeExternalFocusHeld) {
                uiChimeExternalFocusHeld = false
                uiChimeFocusRequestToken = null
            }
            gen = ++mediaFocusGeneration
        }

        if (uiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
            syncNoisyReceiver()
        }

        val result = runCatching {
            bridge.requestMediaFocus(gen) { change -> onMediaFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonBecauseSuperseded = false
        var lateUiChimeTokenToAbandon: Long? = null
        var preemptedUiChime: PreemptedUiChime? = null
        val state = synchronized(lock) {
            if (gen != mediaFocusGeneration || !anyMediaLaneRecoverableLocked()) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!mediaFocusHeld && (activeUiChimeLeaseCount > 0 || uiChimeExternalFocusHeld)) {
                    preemptedUiChime = preemptUiChimeLocked()
                }
                _mediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                mediaFocusHeld = false
                mediaFocusRequestToken = null
                externalMediaFocusState = MediaFocusState.GAINED
                val higherState = higherThanMediaFocusStateLocked()
                setActiveMediaLanesStateLocked(higherState)
                if (activeUiChimeLeaseCount > 0 || uiChimeExternalFocusHeld) {
                    preemptedUiChime = preemptUiChimeLocked()
                }
                _mediaFocusState.value
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                mediaFocusHeld = true
                mediaFocusRequestToken = gen
                externalMediaFocusState = MediaFocusState.GAINED
                if (uiChimeExternalFocusHeld) {
                    lateUiChimeTokenToAbandon = uiChimeFocusRequestToken
                    uiChimeExternalFocusHeld = false
                    uiChimeFocusRequestToken = null
                }
                setActiveMediaLanesStateLocked(MediaFocusState.GAINED)
                _mediaFocusState.value
            } else {
                mediaFocusHeld = false
                mediaFocusRequestToken = null
                externalMediaFocusState = MediaFocusState.GAINED
                setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                if (activeUiChimeLeaseCount > 0 || uiChimeExternalFocusHeld) {
                    preemptedUiChime = preemptUiChimeLocked()
                }
                _mediaFocusState.value
            }
        }

        if (abandonBecauseSuperseded) {
            val _ = runCatching { bridge.abandonMediaFocus(gen) }
        }
        if (lateUiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(lateUiChimeTokenToAbandon) }
        }
        val preempted = preemptedUiChime
        if (preempted != null) {
            if (preempted.token != null) {
                val _ = runCatching { bridge.abandonUiChimeFocus(preempted.token) }
            }
            syncNoisyReceiver()
            preempted.stopCallback?.invoke()
        }
        return state
    }

    private fun onVoiceFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        val preemptedDictation: PreemptedTransientLane?
        val listener = synchronized(lock) {
            if (gen != voiceFocusGeneration || !voiceFocusActive) return
            preemptedDictation = when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    voiceFocusActive = false
                    voiceFocusTransientlyLost = false
                    val preempted = if (isCoHostedDictationActiveLocked()) {
                        preemptTransientLaneLocked(TransientFocusLane.DICTATION)
                    } else {
                        null
                    }
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                    preempted
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    voiceFocusTransientlyLost = true
                    val preempted = if (isCoHostedDictationActiveLocked()) {
                        preemptTransientLaneLocked(TransientFocusLane.DICTATION)
                    } else {
                        null
                    }
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                    preempted
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                AudioManager.AUDIOFOCUS_GAIN,
                -> {
                    voiceFocusTransientlyLost = false
                    setActiveMediaLanesStateLocked(higherThanMediaFocusStateLocked())
                    null
                }

                else -> null
            }
            voiceFocusListener
        }
        preemptedDictation?.listener?.invoke(focusChange)
        listener?.invoke(focusChange)
    }

    private fun onTransientLaneFocusChange(
        lane: TransientFocusLane,
        gen: Long,
        focusChange: Int,
    ) {
        var tokenToAbandon: Long? = null
        var shouldRestoreMedia = false
        val listener = synchronized(lock) {
            val state = laneStateLocked(lane)
            if (gen != state.generation || (!state.active && !state.transientlyLost)) return
            val isParked = !state.active && state.transientlyLost && state.owner == null
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    state.active = false
                    state.transientlyLost = false
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                    if (isParked) {
                        tokenToAbandon = state.requestToken
                        state.listener = null
                        state.onAudioBecomingNoisy = null
                        state.requestToken = null
                        state.generation++
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    state.active = false
                    state.transientlyLost = true
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (state.transientlyLost) {
                        state.transientlyLost = false
                        if (isParked) {
                            tokenToAbandon = state.requestToken
                            state.listener = null
                            state.onAudioBecomingNoisy = null
                            state.requestToken = null
                            state.generation++
                            shouldRestoreMedia = anyMediaLaneRecoverableLocked() && !hasHigherThanMediaFocusLocked()
                        }
                    }
                }
            }
            state.listener
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { abandonBridgeTransientFocus(lane, tokenToAbandon) }
        }
        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        syncNoisyReceiver()
        listener?.invoke(focusChange)
    }

    private fun onUiChimeFocusChange(
        gen: Long,
        token: Long,
        focusChange: Int,
    ) {
        if (focusChange != AudioManager.AUDIOFOCUS_LOSS &&
            focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            return
        }
        val tokenToAbandon: Long?
        val stopCallback: (() -> Unit)?
        synchronized(lock) {
            if (gen != uiChimeFocusGeneration ||
                !uiChimeExternalFocusHeld ||
                uiChimeFocusRequestToken != token
            ) {
                return
            }
            tokenToAbandon = uiChimeFocusRequestToken
            uiChimeExternalFocusHeld = false
            activeUiChimeLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeFocusGeneration++
            stopCallback = uiChimeStopCallback
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(tokenToAbandon) }
        }
        syncNoisyReceiver()
        stopCallback?.invoke()
    }

    private fun onMediaFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var mediaTokenToAbandon: Long? = null
        var preemptedUiChime: PreemptedUiChime? = null
        synchronized(lock) {
            if (gen != mediaFocusGeneration || hasHigherThanMediaFocusLocked()) return
            when (focusChange) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    mediaFocusHeld = true
                    externalMediaFocusState = MediaFocusState.GAINED
                    setActiveMediaLanesStateLocked(MediaFocusState.GAINED)
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    externalMediaFocusState = MediaFocusState.DUCKED
                    setActiveMediaLanesStateLocked(MediaFocusState.DUCKED)
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    externalMediaFocusState = MediaFocusState.PAUSED
                    _voiceOrRingtoneFocusRevision.value += 1L
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED)
                    preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = true)
                }

                AudioManager.AUDIOFOCUS_LOSS -> {
                    mediaTokenToAbandon = mediaFocusRequestToken ?: gen
                    mediaFocusHeld = false
                    mediaFocusRequestToken = null
                    externalMediaFocusState = MediaFocusState.GAINED
                    mediaFocusGeneration++
                    _voiceOrRingtoneFocusRevision.value += 1L
                    setActiveMediaLanesStateLocked(MediaFocusState.PAUSED, markPermanentLoss = true)
                    preemptedUiChime = preemptUiChimeLocked(stopLeaseFreeInteractions = true)
                }
            }
        }
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
        val preempted = preemptedUiChime
        if (preempted != null) {
            if (preempted.token != null) {
                val _ = runCatching { bridge.abandonUiChimeFocus(preempted.token) }
            }
            syncNoisyReceiver()
            preempted.stopCallback?.invoke()
        }
    }

    /** Single-use reference-counted lease token returned by [acquireOverlayMediaLease]. */
    class OverlayMediaFocusLease internal constructor(
        internal val generation: Long,
    ) {
        private val released = AtomicBoolean(false)

        internal fun markReleased(): Boolean = released.compareAndSet(false, true)
    }

    /** Single-use reference-counted lease token returned by [acquireUiChimeLease]. */
    class UiChimeFocusLease internal constructor(
        internal val generation: Long,
        internal val externalFocus: Boolean,
    ) {
        private val released = AtomicBoolean(false)

        internal fun markReleased(): Boolean = released.compareAndSet(false, true)
    }

    interface FocusBridge {
        fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int
        fun abandonVoiceFocus(token: Long)
        fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonRingtoneFocus(token: Long) = Unit
        fun requestMicCaptureFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonMicCaptureFocus(token: Long) = Unit
        fun requestDictationFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonDictationFocus(token: Long) = Unit
        fun requestTonePreviewFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonTonePreviewFocus(token: Long) = Unit
        fun requestSpokenReadoutFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonSpokenReadoutFocus(token: Long) = Unit
        fun requestUiChimeFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonUiChimeFocus(token: Long) = Unit
        fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int
        fun abandonMediaFocus(token: Long)
        fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) = Unit
        fun unregisterAudioBecomingNoisyReceiver() = Unit
    }

    private class AndroidFocusBridge(
        private val appContext: Context,
    ) : FocusBridge {
        private val audioManager: AudioManager? =
            appContext.getSystemService(AudioManager::class.java)

        private val bridgeLock = Any()
        private var noisyReceiver: BroadcastReceiver? = null
        private val voiceRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val ringtoneRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val micCaptureRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val dictationRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val tonePreviewRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val spokenReadoutRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val uiChimeRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val mediaRequests = LinkedHashMap<Long, AudioFocusRequest>()

        private fun requestFocusForLane(
            requests: LinkedHashMap<Long, AudioFocusRequest>,
            token: Long,
            req: AudioFocusRequest,
        ): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val result = am.requestAudioFocus(req)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    val _ = requests.put(token, req)
                }
            }
            return result
        }

        private fun abandonFocusForLane(
            requests: LinkedHashMap<Long, AudioFocusRequest>,
            token: Long,
        ) {
            val req = synchronized(bridgeLock) {
                requests.remove(token)
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(voiceRequests, token, req)
        }

        override fun abandonVoiceFocus(token: Long) {
            abandonFocusForLane(voiceRequests, token)
        }

        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(ringtoneRequests, token, req)
        }

        override fun abandonRingtoneFocus(token: Long) {
            abandonFocusForLane(ringtoneRequests, token)
        }

        override fun requestMicCaptureFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(micCaptureRequests, token, req)
        }

        override fun abandonMicCaptureFocus(token: Long) {
            abandonFocusForLane(micCaptureRequests, token)
        }

        override fun requestDictationFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(dictationRequests, token, req)
        }

        override fun abandonDictationFocus(token: Long) {
            abandonFocusForLane(dictationRequests, token)
        }

        override fun requestTonePreviewFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(tonePreviewRequests, token, req)
        }

        override fun abandonTonePreviewFocus(token: Long) {
            abandonFocusForLane(tonePreviewRequests, token)
        }

        override fun requestSpokenReadoutFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(spokenReadoutRequests, token, req)
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            abandonFocusForLane(spokenReadoutRequests, token)
        }

        override fun requestUiChimeFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(uiChimeRequests, token, req)
        }

        override fun abandonUiChimeFocus(token: Long) {
            abandonFocusForLane(uiChimeRequests, token)
        }

        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            return requestFocusForLane(mediaRequests, token, req)
        }

        override fun abandonMediaFocus(token: Long) {
            abandonFocusForLane(mediaRequests, token)
        }

        override fun registerAudioBecomingNoisyReceiver(onNoisy: () -> Unit) {
            unregisterAudioBecomingNoisyReceiver()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                        onNoisy()
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            val previous = synchronized(bridgeLock) {
                val prev = noisyReceiver
                noisyReceiver = receiver
                prev
            }
            if (previous != null && previous !== receiver) {
                val _ = runCatching { appContext.unregisterReceiver(previous) }
            }
        }

        override fun unregisterAudioBecomingNoisyReceiver() {
            val receiver = synchronized(bridgeLock) {
                val current = noisyReceiver
                noisyReceiver = null
                current
            } ?: return
            val _ = runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    companion object {
        /** Volume multiplier applied to parcel streams while ducked for voice, ringtone, tone preview, or external transient ducking. */
        const val DUCK_VOLUME_MULTIPLIER: Float = 0.2f
    }
}
