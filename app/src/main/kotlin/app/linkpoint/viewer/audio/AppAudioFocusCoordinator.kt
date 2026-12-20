package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Effective playback focus state for shared parcel music and parcel audio media streams. */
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
 * `LocalUiSounds`), and parcel audio streams (`ParcelAudioPlayer` / `StreamPlayer`).
 *
 * Strict arbitration priority:
 * 1. Voice communication (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`) overrides ringtones, tone
 *    previews, UI chimes, and parcel media.
 * 2. Foreground ringtone (`USAGE_NOTIFICATION_RINGTONE`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`)
 *    overrides tone previews, UI chimes, and parcel media.
 * 3. Notification tone preview (`USAGE_NOTIFICATION`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`)
 *    overrides parcel media and blocks UI chimes.
 * 4. Foreground UI chimes (`USAGE_ASSISTANCE_SONIFICATION`):
 *    - When parcel media holds focus (`isMediaFocusHeld`), grants an internal co-mixing lease
 *      without requesting raw Android `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, keeping parcel music
 *      at 100% volume (`MediaFocusState.GAINED`).
 *    - When parcel media is idle, acquires a reference-counted external
 *      `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` focus request so external music apps duck cleanly.
 * 5. Parcel media (`AUDIOFOCUS_GAIN`) shares a single grant across music and audio media when
 *    higher-priority lanes are idle, ducks while voice/ringtone/tone preview is active, and
 *    respects external permanent `AUDIOFOCUS_LOSS`.
 */
class AppAudioFocusCoordinator internal constructor(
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

    private var ringtoneFocusOwner: Any? = null
    private var ringtoneFocusListener: ((Int) -> Unit)? = null
    private var ringtoneFocusActive: Boolean = false
    private var ringtoneFocusTransientlyLost: Boolean = false
    private var ringtoneFocusGeneration: Long = 0L
    private var ringtoneFocusRequestToken: Long? = null

    private var micCaptureFocusOwner: Any? = null
    private var micCaptureFocusListener: ((Int) -> Unit)? = null
    private var micCaptureFocusActive: Boolean = false
    private var micCaptureFocusTransientlyLost: Boolean = false
    private var micCaptureFocusGeneration: Long = 0L
    private var micCaptureFocusRequestToken: Long? = null

    private var tonePreviewFocusOwner: Any? = null
    private var tonePreviewFocusListener: ((Int) -> Unit)? = null
    private var tonePreviewFocusActive: Boolean = false
    private var tonePreviewFocusTransientlyLost: Boolean = false
    private var tonePreviewFocusGeneration: Long = 0L
    private var tonePreviewFocusRequestToken: Long? = null

    private var spokenReadoutFocusOwner: Any? = null
    private var spokenReadoutFocusListener: ((Int) -> Unit)? = null
    private var spokenReadoutFocusActive: Boolean = false
    private var spokenReadoutFocusTransientlyLost: Boolean = false
    private var spokenReadoutFocusGeneration: Long = 0L
    private var spokenReadoutFocusRequestToken: Long? = null

    private var uiChimeExternalFocusHeld: Boolean = false
    private var uiChimeExternalLeaseCount: Int = 0
    private var uiChimeCoMixLeaseCount: Int = 0
    private var uiChimeFocusGeneration: Long = 0L
    private var uiChimeRequestSeq: Long = 0L
    private var uiChimeFocusRequestToken: Long? = null

    private var mediaWanted: Boolean = false
    private var mediaFocusHeld: Boolean = false
    private var mediaLostPermanently: Boolean = false
    private var mediaFocusGeneration: Long = 0L
    private var mediaFocusRequestToken: Long? = null

    private val _mediaFocusState = MutableStateFlow(MediaFocusState.GAINED)

    /** Observable focus state applied to parcel music and parcel audio media streams. */
    val mediaFocusState: StateFlow<MediaFocusState> = _mediaFocusState

    val isVoiceFocusActive: Boolean
        get() = synchronized(lock) { voiceFocusActive || telecomVoiceActive }

    val isTelecomVoiceActive: Boolean
        get() = synchronized(lock) { telecomVoiceActive }

    val isTelecomVoiceHeld: Boolean
        get() = synchronized(lock) { telecomVoiceHeld }

    val isRingtoneFocusActive: Boolean
        get() = synchronized(lock) { ringtoneFocusActive }

    val isMicCaptureFocusActive: Boolean
        get() = synchronized(lock) { micCaptureFocusActive }

    val isTonePreviewFocusActive: Boolean
        get() = synchronized(lock) { tonePreviewFocusActive }

    val isSpokenReadoutFocusActive: Boolean
        get() = synchronized(lock) { spokenReadoutFocusActive }

    /**
     * Whether any focus lane with higher precedence than parcel media and UI audio (voice,
     * telecom call, ringtone, notification tone preview, or spoken readout) is currently active
     * or transiently lost.
     */
    val hasHigherThanMediaFocus: Boolean
        get() = synchronized(lock) { hasHigherThanMediaFocusLocked() }

    val isUiChimeFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0 }

    val isUiChimeExternalFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld }

    val activeUiChimeLeases: Int
        get() = synchronized(lock) { uiChimeExternalLeaseCount + uiChimeCoMixLeaseCount }

    val isMediaFocusHeld: Boolean
        get() = synchronized(lock) { mediaFocusHeld }

    private data class PreemptedLane(
        val token: Long? = null,
        val listener: ((Int) -> Unit)? = null,
    )

    private data class PreemptionEffects(
        val ringtone: PreemptedLane = PreemptedLane(),
        val micCapture: PreemptedLane = PreemptedLane(),
        val tonePreview: PreemptedLane = PreemptedLane(),
        val spokenReadout: PreemptedLane = PreemptedLane(),
        val uiChimeToken: Long? = null,
        val mediaToken: Long? = null,
    )

    private fun hasHigherThanMediaFocusLocked(): Boolean = voiceFocusActive ||
        telecomVoiceActive ||
        ringtoneFocusActive ||
        ringtoneFocusTransientlyLost ||
        micCaptureFocusActive ||
        micCaptureFocusTransientlyLost ||
        tonePreviewFocusActive ||
        tonePreviewFocusTransientlyLost ||
        spokenReadoutFocusActive ||
        spokenReadoutFocusTransientlyLost

    private fun higherThanMediaFocusStateLocked(): MediaFocusState = if (
        voiceFocusTransientlyLost ||
        telecomVoiceHeld ||
        ringtoneFocusTransientlyLost ||
        micCaptureFocusActive ||
        micCaptureFocusTransientlyLost ||
        tonePreviewFocusTransientlyLost ||
        spokenReadoutFocusTransientlyLost
    ) {
        MediaFocusState.PAUSED
    } else {
        MediaFocusState.DUCKED
    }

    private fun preemptMediaAndDuckLocked(): Long? {
        val token = if (mediaFocusHeld) mediaFocusRequestToken else null
        if (mediaFocusHeld) {
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            mediaFocusGeneration++
        }
        if (mediaWanted && !mediaLostPermanently) {
            _mediaFocusState.value = MediaFocusState.DUCKED
        }
        return token
    }

    private fun preemptMediaAndPauseLocked(): Long? {
        val token = if (mediaFocusHeld) mediaFocusRequestToken else null
        if (mediaFocusHeld) {
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            mediaFocusGeneration++
        }
        if (mediaWanted && !mediaLostPermanently) {
            _mediaFocusState.value = MediaFocusState.PAUSED
        }
        return token
    }

    private fun preemptRingtoneLocked(onlyIfTransientlyLost: Boolean = false): PreemptedLane {
        val shouldAbandon = if (onlyIfTransientlyLost) {
            ringtoneFocusTransientlyLost
        } else {
            ringtoneFocusActive || ringtoneFocusTransientlyLost || ringtoneFocusOwner != null
        }
        if (!shouldAbandon) return PreemptedLane()
        val token = ringtoneFocusRequestToken
        val listener = if (ringtoneFocusActive) ringtoneFocusListener else null
        ringtoneFocusActive = false
        ringtoneFocusTransientlyLost = false
        ringtoneFocusOwner = null
        ringtoneFocusListener = null
        ringtoneFocusRequestToken = null
        ringtoneFocusGeneration++
        return PreemptedLane(token = token, listener = listener)
    }

    private fun preemptMicCaptureLocked(onlyIfTransientlyLost: Boolean = false): PreemptedLane {
        val shouldAbandon = if (onlyIfTransientlyLost) {
            micCaptureFocusTransientlyLost
        } else {
            micCaptureFocusActive || micCaptureFocusTransientlyLost || micCaptureFocusOwner != null
        }
        if (!shouldAbandon) return PreemptedLane()
        val token = micCaptureFocusRequestToken
        val listener = if (micCaptureFocusActive) micCaptureFocusListener else null
        micCaptureFocusActive = false
        micCaptureFocusTransientlyLost = false
        micCaptureFocusOwner = null
        micCaptureFocusListener = null
        micCaptureFocusRequestToken = null
        micCaptureFocusGeneration++
        return PreemptedLane(token = token, listener = listener)
    }

    private fun preemptTonePreviewLocked(onlyIfTransientlyLost: Boolean = false): PreemptedLane {
        val shouldAbandon = if (onlyIfTransientlyLost) {
            tonePreviewFocusTransientlyLost
        } else {
            tonePreviewFocusActive || tonePreviewFocusTransientlyLost || tonePreviewFocusOwner != null
        }
        if (!shouldAbandon) return PreemptedLane()
        val token = tonePreviewFocusRequestToken
        val listener = if (tonePreviewFocusActive) tonePreviewFocusListener else null
        tonePreviewFocusActive = false
        tonePreviewFocusTransientlyLost = false
        tonePreviewFocusOwner = null
        tonePreviewFocusListener = null
        tonePreviewFocusRequestToken = null
        tonePreviewFocusGeneration++
        return PreemptedLane(token = token, listener = listener)
    }

    private fun preemptSpokenReadoutLocked(onlyIfTransientlyLost: Boolean = false): PreemptedLane {
        val shouldAbandon = if (onlyIfTransientlyLost) {
            spokenReadoutFocusTransientlyLost
        } else {
            spokenReadoutFocusActive || spokenReadoutFocusTransientlyLost || spokenReadoutFocusOwner != null
        }
        if (!shouldAbandon) return PreemptedLane()
        val token = spokenReadoutFocusRequestToken
        val listener = if (spokenReadoutFocusActive) spokenReadoutFocusListener else null
        spokenReadoutFocusActive = false
        spokenReadoutFocusTransientlyLost = false
        spokenReadoutFocusOwner = null
        spokenReadoutFocusListener = null
        spokenReadoutFocusRequestToken = null
        spokenReadoutFocusGeneration++
        return PreemptedLane(token = token, listener = listener)
    }

    private fun preemptUiChimeLocked(): Long? {
        val token = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
        if (uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0) {
            uiChimeExternalFocusHeld = false
            uiChimeExternalLeaseCount = 0
            uiChimeCoMixLeaseCount = 0
            uiChimeFocusRequestToken = null
        }
        uiChimeFocusGeneration++
        return token
    }

    private fun preemptLowerLanesForVoiceLocked(): PreemptionEffects {
        val mediaToken = preemptMediaAndDuckLocked()
        val ringtone = preemptRingtoneLocked()
        val micCapture = preemptMicCaptureLocked()
        val tonePreview = preemptTonePreviewLocked()
        val spokenReadout = preemptSpokenReadoutLocked()
        val uiChimeToken = preemptUiChimeLocked()
        return PreemptionEffects(
            ringtone = ringtone,
            micCapture = micCapture,
            tonePreview = tonePreview,
            spokenReadout = spokenReadout,
            uiChimeToken = uiChimeToken,
            mediaToken = mediaToken,
        )
    }

    private fun dispatchPreemptionEffects(effects: PreemptionEffects) {
        effects.ringtone.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        effects.micCapture.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        effects.tonePreview.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        effects.spokenReadout.listener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        if (effects.ringtone.token != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(effects.ringtone.token) }
        }
        if (effects.micCapture.token != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(effects.micCapture.token) }
        }
        if (effects.tonePreview.token != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(effects.tonePreview.token) }
        }
        if (effects.spokenReadout.token != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(effects.spokenReadout.token) }
        }
        if (effects.uiChimeToken != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(effects.uiChimeToken) }
        }
        if (effects.mediaToken != null) {
            val _ = runCatching { bridge.abandonMediaFocus(effects.mediaToken) }
        }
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
        synchronized(lock) {
            if (!telecomVoiceActive) {
                telecomVoiceHeld = false
                return
            }
            if (telecomVoiceHeld == held) return
            telecomVoiceHeld = held
            if (mediaWanted && !mediaLostPermanently) {
                _mediaFocusState.value = if (held) {
                    MediaFocusState.PAUSED
                } else {
                    higherThanMediaFocusStateLocked()
                }
            }
        }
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
                mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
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
                if (mediaWanted && !mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.DUCKED
                }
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
                if (mediaWanted) {
                    mediaLostPermanently = true
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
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
                if (mediaWanted) {
                    mediaLostPermanently = true
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                shouldRestoreMedia = false
            } else {
                shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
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
    ): Int {
        val effects: PreemptionEffects
        val previousRingtoneTokenToAbandon: Long?
        val gen: Long
        synchronized(lock) {
            if (voiceFocusActive || telecomVoiceActive) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            val mediaToken = preemptMediaAndDuckLocked()
            val micCapture = preemptMicCaptureLocked()
            val tonePreview = preemptTonePreviewLocked()
            val spokenReadout = preemptSpokenReadoutLocked()
            val uiChimeToken = preemptUiChimeLocked()
            effects = PreemptionEffects(
                micCapture = micCapture,
                tonePreview = tonePreview,
                spokenReadout = spokenReadout,
                uiChimeToken = uiChimeToken,
                mediaToken = mediaToken,
            )
            previousRingtoneTokenToAbandon = if (ringtoneFocusActive || ringtoneFocusTransientlyLost || ringtoneFocusOwner != null) {
                ringtoneFocusRequestToken
            } else {
                null
            }
            ringtoneFocusActive = false
            ringtoneFocusTransientlyLost = false
            gen = ++ringtoneFocusGeneration
            ringtoneFocusOwner = owner
            ringtoneFocusListener = onFocusChange
            ringtoneFocusRequestToken = gen
        }

        dispatchPreemptionEffects(effects)
        if (previousRingtoneTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(previousRingtoneTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestRingtoneFocus(gen) { change -> onRingtoneFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (ringtoneFocusGeneration != gen || voiceFocusActive || telecomVoiceActive) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (ringtoneFocusGeneration == gen && ringtoneFocusOwner === owner) {
                    ringtoneFocusOwner = null
                    ringtoneFocusListener = null
                    ringtoneFocusActive = false
                    ringtoneFocusRequestToken = null
                }
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                ringtoneFocusActive = true
                if (mediaWanted && !mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.DUCKED
                }
                result
            } else {
                ringtoneFocusActive = false
                if (ringtoneFocusOwner === owner) {
                    ringtoneFocusOwner = null
                    ringtoneFocusListener = null
                }
                if (ringtoneFocusRequestToken == gen) {
                    ringtoneFocusRequestToken = null
                }
                restoreMedia = effects.mediaToken != null && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                if (!restoreMedia && mediaWanted && !mediaFocusHeld && !hasHigherThanMediaFocusLocked()) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonRingtoneFocus(gen) }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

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
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (ringtoneFocusOwner !== owner) return
            val isTransientLoss = !externalLoss && (transientExternalLoss || ringtoneFocusTransientlyLost)
            if (isTransientLoss && mediaWanted && !mediaLostPermanently && ringtoneFocusRequestToken != null) {
                ringtoneFocusOwner = null
                ringtoneFocusListener = null
                ringtoneFocusActive = false
                ringtoneFocusTransientlyLost = true
                _mediaFocusState.value = MediaFocusState.PAUSED
                tokenToAbandon = null
                shouldRestoreMedia = false
            } else {
                tokenToAbandon = ringtoneFocusRequestToken
                ringtoneFocusOwner = null
                ringtoneFocusListener = null
                ringtoneFocusActive = false
                ringtoneFocusTransientlyLost = false
                ringtoneFocusRequestToken = null
                ringtoneFocusGeneration++
                if (externalLoss) {
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else if (isTransientLoss) {
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else {
                    shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                }
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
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
    ): Int {
        val effects: PreemptionEffects
        val previousCaptureTokenToAbandon: Long?
        val gen: Long
        synchronized(lock) {
            if (voiceFocusActive || telecomVoiceActive || ringtoneFocusActive) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            val mediaToken = preemptMediaAndPauseLocked()
            val parkedRingtone = preemptRingtoneLocked(onlyIfTransientlyLost = true)
            val tonePreview = preemptTonePreviewLocked()
            val spokenReadout = preemptSpokenReadoutLocked()
            val uiChimeToken = preemptUiChimeLocked()
            previousCaptureTokenToAbandon = if (
                micCaptureFocusActive ||
                micCaptureFocusTransientlyLost ||
                micCaptureFocusOwner != null
            ) {
                micCaptureFocusRequestToken
            } else {
                null
            }
            val preemptedCaptureListener = if (micCaptureFocusActive && micCaptureFocusOwner !== owner) {
                micCaptureFocusListener
            } else {
                null
            }
            effects = PreemptionEffects(
                ringtone = parkedRingtone,
                micCapture = PreemptedLane(listener = preemptedCaptureListener),
                tonePreview = tonePreview,
                spokenReadout = spokenReadout,
                uiChimeToken = uiChimeToken,
                mediaToken = mediaToken,
            )
            micCaptureFocusActive = false
            micCaptureFocusTransientlyLost = false
            gen = ++micCaptureFocusGeneration
            micCaptureFocusOwner = owner
            micCaptureFocusListener = onFocusChange
            micCaptureFocusRequestToken = gen
        }

        dispatchPreemptionEffects(effects)
        if (previousCaptureTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(previousCaptureTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestMicCaptureFocus(gen) { change -> onMicCaptureFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (micCaptureFocusGeneration != gen || voiceFocusActive || telecomVoiceActive || ringtoneFocusActive) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (micCaptureFocusGeneration == gen && micCaptureFocusOwner === owner) {
                    micCaptureFocusOwner = null
                    micCaptureFocusListener = null
                    micCaptureFocusActive = false
                    micCaptureFocusRequestToken = null
                }
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                micCaptureFocusActive = true
                if (mediaWanted && !mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                result
            } else {
                micCaptureFocusActive = false
                if (micCaptureFocusOwner === owner) {
                    micCaptureFocusOwner = null
                    micCaptureFocusListener = null
                }
                if (micCaptureFocusRequestToken == gen) {
                    micCaptureFocusRequestToken = null
                }
                restoreMedia = effects.mediaToken != null && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                if (!restoreMedia && mediaWanted && !mediaFocusHeld && !hasHigherThanMediaFocusLocked()) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(gen) }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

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
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (micCaptureFocusOwner !== owner) return
            val isTransientLoss = !externalLoss && (transientExternalLoss || micCaptureFocusTransientlyLost)
            if (isTransientLoss && mediaWanted && !mediaLostPermanently && micCaptureFocusRequestToken != null) {
                micCaptureFocusOwner = null
                micCaptureFocusListener = null
                micCaptureFocusActive = false
                micCaptureFocusTransientlyLost = true
                _mediaFocusState.value = MediaFocusState.PAUSED
                tokenToAbandon = null
                shouldRestoreMedia = false
            } else {
                tokenToAbandon = micCaptureFocusRequestToken
                micCaptureFocusOwner = null
                micCaptureFocusListener = null
                micCaptureFocusActive = false
                micCaptureFocusTransientlyLost = false
                micCaptureFocusRequestToken = null
                micCaptureFocusGeneration++
                if (externalLoss) {
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else if (isTransientLoss) {
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else {
                    shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                }
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
    }

    /**
     * Request transient notification tone preview focus (`USAGE_NOTIFICATION`,
     * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`). Denied while voice communication, foreground
     * ringtone, or mic capture focus is active; ducks parcel media until [abandonTonePreviewFocus]
     * is called.
     */
    fun requestTonePreviewFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int {
        val effects: PreemptionEffects
        val previousPreviewTokenToAbandon: Long?
        val gen: Long
        synchronized(lock) {
            if (voiceFocusActive || telecomVoiceActive || ringtoneFocusActive || micCaptureFocusActive) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            val mediaToken = preemptMediaAndDuckLocked()
            val parkedRingtone = preemptRingtoneLocked(onlyIfTransientlyLost = true)
            val parkedMicCapture = preemptMicCaptureLocked(onlyIfTransientlyLost = true)
            val spokenReadout = preemptSpokenReadoutLocked()
            val uiChimeToken = preemptUiChimeLocked()
            previousPreviewTokenToAbandon = if (tonePreviewFocusActive || tonePreviewFocusTransientlyLost || tonePreviewFocusOwner != null) {
                tonePreviewFocusRequestToken
            } else {
                null
            }
            val preemptedPreviewListener = if (tonePreviewFocusActive && tonePreviewFocusOwner !== owner) {
                tonePreviewFocusListener
            } else {
                null
            }
            effects = PreemptionEffects(
                ringtone = parkedRingtone,
                micCapture = parkedMicCapture,
                tonePreview = PreemptedLane(listener = preemptedPreviewListener),
                spokenReadout = spokenReadout,
                uiChimeToken = uiChimeToken,
                mediaToken = mediaToken,
            )
            tonePreviewFocusActive = false
            tonePreviewFocusTransientlyLost = false
            gen = ++tonePreviewFocusGeneration
            tonePreviewFocusOwner = owner
            tonePreviewFocusListener = onFocusChange
            tonePreviewFocusRequestToken = gen
        }

        dispatchPreemptionEffects(effects)
        if (previousPreviewTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(previousPreviewTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestTonePreviewFocus(gen) { change -> onTonePreviewFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (
                tonePreviewFocusGeneration != gen ||
                voiceFocusActive ||
                telecomVoiceActive ||
                ringtoneFocusActive ||
                micCaptureFocusActive
            ) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (tonePreviewFocusGeneration == gen && tonePreviewFocusOwner === owner) {
                    tonePreviewFocusOwner = null
                    tonePreviewFocusListener = null
                    tonePreviewFocusActive = false
                    tonePreviewFocusRequestToken = null
                }
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                tonePreviewFocusActive = true
                if (mediaWanted && !mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.DUCKED
                }
                result
            } else {
                tonePreviewFocusActive = false
                if (tonePreviewFocusOwner === owner) {
                    tonePreviewFocusOwner = null
                    tonePreviewFocusListener = null
                }
                if (tonePreviewFocusRequestToken == gen) {
                    tonePreviewFocusRequestToken = null
                }
                restoreMedia = effects.mediaToken != null && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                if (!restoreMedia && mediaWanted && !mediaFocusHeld && !hasHigherThanMediaFocusLocked()) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(gen) }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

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
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (tonePreviewFocusOwner !== owner) return
            val isTransientLoss = !externalLoss && (transientExternalLoss || tonePreviewFocusTransientlyLost)
            if (isTransientLoss && mediaWanted && !mediaLostPermanently && tonePreviewFocusRequestToken != null) {
                tonePreviewFocusOwner = null
                tonePreviewFocusListener = null
                tonePreviewFocusActive = false
                tonePreviewFocusTransientlyLost = true
                _mediaFocusState.value = MediaFocusState.PAUSED
                tokenToAbandon = null
                shouldRestoreMedia = false
            } else {
                tokenToAbandon = tonePreviewFocusRequestToken
                tonePreviewFocusOwner = null
                tonePreviewFocusListener = null
                tonePreviewFocusActive = false
                tonePreviewFocusTransientlyLost = false
                tonePreviewFocusRequestToken = null
                tonePreviewFocusGeneration++
                if (externalLoss) {
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else if (isTransientLoss) {
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else {
                    shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                }
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
    }

    /**
     * Request transient spoken readout focus (`USAGE_ASSISTANCE_ACCESSIBILITY`,
     * `CONTENT_TYPE_SPEECH`, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`). Denied while WebRTC voice,
     * Telecom calls, foreground ringtones, or notification tone previews are active; preempts UI
     * chimes and ducks parcel media and external media apps until [abandonSpokenReadoutFocus] is
     * called.
     */
    fun requestSpokenReadoutFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int {
        val effects: PreemptionEffects
        val previousReadoutTokenToAbandon: Long?
        val gen: Long
        synchronized(lock) {
            if (
                voiceFocusActive ||
                telecomVoiceActive ||
                ringtoneFocusActive ||
                micCaptureFocusActive ||
                tonePreviewFocusActive
            ) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            val mediaToken = preemptMediaAndDuckLocked()
            val parkedRingtone = preemptRingtoneLocked(onlyIfTransientlyLost = true)
            val parkedMicCapture = preemptMicCaptureLocked(onlyIfTransientlyLost = true)
            val parkedTonePreview = preemptTonePreviewLocked(onlyIfTransientlyLost = true)
            val uiChimeToken = preemptUiChimeLocked()
            previousReadoutTokenToAbandon = if (
                spokenReadoutFocusActive ||
                spokenReadoutFocusTransientlyLost ||
                spokenReadoutFocusOwner != null
            ) {
                spokenReadoutFocusRequestToken
            } else {
                null
            }
            val preemptedReadoutListener = if (spokenReadoutFocusActive && spokenReadoutFocusOwner !== owner) {
                spokenReadoutFocusListener
            } else {
                null
            }
            effects = PreemptionEffects(
                ringtone = parkedRingtone,
                micCapture = parkedMicCapture,
                tonePreview = parkedTonePreview,
                spokenReadout = PreemptedLane(listener = preemptedReadoutListener),
                uiChimeToken = uiChimeToken,
                mediaToken = mediaToken,
            )
            spokenReadoutFocusActive = false
            spokenReadoutFocusTransientlyLost = false
            gen = ++spokenReadoutFocusGeneration
            spokenReadoutFocusOwner = owner
            spokenReadoutFocusListener = onFocusChange
            spokenReadoutFocusRequestToken = gen
        }

        dispatchPreemptionEffects(effects)
        if (previousReadoutTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(previousReadoutTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestSpokenReadoutFocus(gen) { change -> onSpokenReadoutFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (
                spokenReadoutFocusGeneration != gen ||
                voiceFocusActive ||
                telecomVoiceActive ||
                ringtoneFocusActive ||
                micCaptureFocusActive ||
                tonePreviewFocusActive
            ) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (spokenReadoutFocusGeneration == gen && spokenReadoutFocusOwner === owner) {
                    spokenReadoutFocusOwner = null
                    spokenReadoutFocusListener = null
                    spokenReadoutFocusActive = false
                    spokenReadoutFocusRequestToken = null
                }
                AudioManager.AUDIOFOCUS_REQUEST_FAILED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                spokenReadoutFocusActive = true
                if (mediaWanted && !mediaLostPermanently) {
                    _mediaFocusState.value = MediaFocusState.DUCKED
                }
                result
            } else {
                spokenReadoutFocusActive = false
                if (spokenReadoutFocusOwner === owner) {
                    spokenReadoutFocusOwner = null
                    spokenReadoutFocusListener = null
                }
                if (spokenReadoutFocusRequestToken == gen) {
                    spokenReadoutFocusRequestToken = null
                }
                restoreMedia = effects.mediaToken != null && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                if (!restoreMedia && mediaWanted && !mediaFocusHeld && !hasHigherThanMediaFocusLocked()) {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(gen) }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

    /**
     * Abandon spoken readout focus for [owner] and restore parcel media focus when higher-priority
     * lanes are idle and neither permanent nor transient external focus loss is active.
     */
    fun abandonSpokenReadoutFocus(
        owner: Any,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        val tokenToAbandon: Long?
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (spokenReadoutFocusOwner !== owner) return
            val isTransientLoss = !externalLoss && (transientExternalLoss || spokenReadoutFocusTransientlyLost)
            if (isTransientLoss && mediaWanted && !mediaLostPermanently && spokenReadoutFocusRequestToken != null) {
                spokenReadoutFocusOwner = null
                spokenReadoutFocusListener = null
                spokenReadoutFocusActive = false
                spokenReadoutFocusTransientlyLost = true
                _mediaFocusState.value = MediaFocusState.PAUSED
                tokenToAbandon = null
                shouldRestoreMedia = false
            } else {
                tokenToAbandon = spokenReadoutFocusRequestToken
                spokenReadoutFocusOwner = null
                spokenReadoutFocusListener = null
                spokenReadoutFocusActive = false
                spokenReadoutFocusTransientlyLost = false
                spokenReadoutFocusRequestToken = null
                spokenReadoutFocusGeneration++
                if (externalLoss) {
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else if (isTransientLoss) {
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    shouldRestoreMedia = false
                } else {
                    shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                }
            }
        }

        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(tokenToAbandon) }
        }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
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
        val gen: Long
        val requestToken: Long
        synchronized(lock) {
            if (hasHigherThanMediaFocusLocked()) return null
            if (mediaFocusHeld) {
                uiChimeCoMixLeaseCount++
                return UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = false)
            }
            if (uiChimeExternalFocusHeld) {
                uiChimeExternalLeaseCount++
                return UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = true)
            }
            gen = uiChimeFocusGeneration
            requestToken = ++uiChimeRequestSeq
        }

        val result = runCatching { bridge.requestUiChimeFocus(requestToken) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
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
                // abandon the transient external request and co-mix directly with parcel media.
                abandonSuperseded = true
                uiChimeCoMixLeaseCount++
                UiChimeFocusLease(generation = uiChimeFocusGeneration, externalFocus = false)
            } else if (uiChimeExternalFocusHeld) {
                // Another concurrent idle UI chime request already established external focus in
                // this generation; abandon our redundant OS token and share the active grant.
                abandonSuperseded = true
                uiChimeExternalLeaseCount++
                UiChimeFocusLease(generation = gen, externalFocus = true)
            } else {
                uiChimeExternalFocusHeld = true
                uiChimeFocusRequestToken = requestToken
                uiChimeExternalLeaseCount++
                UiChimeFocusLease(generation = gen, externalFocus = true)
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonUiChimeFocus(requestToken) }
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
            if (lease.generation != uiChimeFocusGeneration) {
                null
            } else if (!lease.externalFocus) {
                uiChimeCoMixLeaseCount = (uiChimeCoMixLeaseCount - 1).coerceAtLeast(0)
                null
            } else if (!uiChimeExternalFocusHeld) {
                null
            } else {
                uiChimeExternalLeaseCount = (uiChimeExternalLeaseCount - 1).coerceAtLeast(0)
                if (uiChimeExternalLeaseCount == 0) {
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
    }

    /**
     * Immediately abandons any held UI chime transient focus (e.g. on background transition) and
     * invalidates outstanding leases so late `finally` releases do not double-abandon.
     */
    fun abandonUiChimeFocus() {
        val tokenToAbandon = synchronized(lock) {
            val token = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            uiChimeExternalFocusHeld = false
            uiChimeExternalLeaseCount = 0
            uiChimeCoMixLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeFocusGeneration++
            token
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(tokenToAbandon) }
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
        val parkedRingtoneTokenToAbandon: Long?
        val parkedMicCaptureTokenToAbandon: Long?
        val parkedTonePreviewTokenToAbandon: Long?
        val parkedSpokenReadoutTokenToAbandon: Long?
        val needRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            val wasWanted = mediaWanted
            mediaWanted = wanted
            if (!wanted) {
                mediaLostPermanently = false
                mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
                if (mediaFocusHeld) {
                    mediaFocusHeld = false
                    mediaFocusRequestToken = null
                    mediaFocusGeneration++
                }
                parkedRingtoneTokenToAbandon = if (ringtoneFocusTransientlyLost && !ringtoneFocusActive && ringtoneFocusOwner == null) {
                    val token = ringtoneFocusRequestToken
                    ringtoneFocusTransientlyLost = false
                    ringtoneFocusRequestToken = null
                    ringtoneFocusGeneration++
                    token
                } else {
                    null
                }
                parkedMicCaptureTokenToAbandon = if (
                    micCaptureFocusTransientlyLost &&
                    !micCaptureFocusActive &&
                    micCaptureFocusOwner == null
                ) {
                    val token = micCaptureFocusRequestToken
                    micCaptureFocusTransientlyLost = false
                    micCaptureFocusRequestToken = null
                    micCaptureFocusGeneration++
                    token
                } else {
                    null
                }
                parkedTonePreviewTokenToAbandon = if (tonePreviewFocusTransientlyLost && !tonePreviewFocusActive && tonePreviewFocusOwner == null) {
                    val token = tonePreviewFocusRequestToken
                    tonePreviewFocusTransientlyLost = false
                    tonePreviewFocusRequestToken = null
                    tonePreviewFocusGeneration++
                    token
                } else {
                    null
                }
                parkedSpokenReadoutTokenToAbandon = if (
                    spokenReadoutFocusTransientlyLost &&
                    !spokenReadoutFocusActive &&
                    spokenReadoutFocusOwner == null
                ) {
                    val token = spokenReadoutFocusRequestToken
                    spokenReadoutFocusTransientlyLost = false
                    spokenReadoutFocusRequestToken = null
                    spokenReadoutFocusGeneration++
                    token
                } else {
                    null
                }
                _mediaFocusState.value = MediaFocusState.GAINED
                needRequest = false
                currentState = MediaFocusState.GAINED
            } else if (wasWanted && mediaLostPermanently) {
                // External app took permanent focus or output became noisy while parcel audio
                // remained configured on; do not steal focus back or un-pause until the user
                // explicitly restarts/reconnects playback.
                mediaTokenToAbandon = null
                parkedRingtoneTokenToAbandon = null
                parkedMicCaptureTokenToAbandon = null
                parkedTonePreviewTokenToAbandon = null
                parkedSpokenReadoutTokenToAbandon = null
                needRequest = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (hasHigherThanMediaFocusLocked()) {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedRingtoneTokenToAbandon = null
                parkedMicCaptureTokenToAbandon = null
                parkedTonePreviewTokenToAbandon = null
                parkedSpokenReadoutTokenToAbandon = null
                needRequest = false
                val state = higherThanMediaFocusStateLocked()
                _mediaFocusState.value = state
                currentState = state
            } else if (mediaFocusHeld) {
                mediaTokenToAbandon = null
                parkedRingtoneTokenToAbandon = null
                parkedMicCaptureTokenToAbandon = null
                parkedTonePreviewTokenToAbandon = null
                parkedSpokenReadoutTokenToAbandon = null
                needRequest = false
                currentState = _mediaFocusState.value
            } else {
                mediaLostPermanently = false
                mediaTokenToAbandon = null
                parkedRingtoneTokenToAbandon = null
                parkedMicCaptureTokenToAbandon = null
                parkedTonePreviewTokenToAbandon = null
                parkedSpokenReadoutTokenToAbandon = null
                needRequest = true
                currentState = _mediaFocusState.value
            }
        }

        if (parkedRingtoneTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(parkedRingtoneTokenToAbandon) }
        }
        if (parkedMicCaptureTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(parkedMicCaptureTokenToAbandon) }
        }
        if (parkedTonePreviewTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(parkedTonePreviewTokenToAbandon) }
        }
        if (parkedSpokenReadoutTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(parkedSpokenReadoutTokenToAbandon) }
        }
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
        val parkedRingtoneTokenToAbandon: Long?
        val parkedMicCaptureTokenToAbandon: Long?
        val parkedTonePreviewTokenToAbandon: Long?
        val parkedSpokenReadoutTokenToAbandon: Long?
        synchronized(lock) {
            if (!mediaWanted) return
            mediaLostPermanently = true
            mediaTokenToAbandon = if (mediaFocusHeld) mediaFocusRequestToken else null
            mediaFocusHeld = false
            mediaFocusRequestToken = null
            mediaFocusGeneration++
            parkedRingtoneTokenToAbandon = if (ringtoneFocusTransientlyLost && !ringtoneFocusActive && ringtoneFocusOwner == null) {
                val token = ringtoneFocusRequestToken
                ringtoneFocusTransientlyLost = false
                ringtoneFocusRequestToken = null
                ringtoneFocusGeneration++
                token
            } else {
                null
            }
            parkedMicCaptureTokenToAbandon = if (
                micCaptureFocusTransientlyLost &&
                !micCaptureFocusActive &&
                micCaptureFocusOwner == null
            ) {
                val token = micCaptureFocusRequestToken
                micCaptureFocusTransientlyLost = false
                micCaptureFocusRequestToken = null
                micCaptureFocusGeneration++
                token
            } else {
                null
            }
            parkedTonePreviewTokenToAbandon = if (tonePreviewFocusTransientlyLost && !tonePreviewFocusActive && tonePreviewFocusOwner == null) {
                val token = tonePreviewFocusRequestToken
                tonePreviewFocusTransientlyLost = false
                tonePreviewFocusRequestToken = null
                tonePreviewFocusGeneration++
                token
            } else {
                null
            }
            parkedSpokenReadoutTokenToAbandon = if (
                spokenReadoutFocusTransientlyLost &&
                !spokenReadoutFocusActive &&
                spokenReadoutFocusOwner == null
            ) {
                val token = spokenReadoutFocusRequestToken
                spokenReadoutFocusTransientlyLost = false
                spokenReadoutFocusRequestToken = null
                spokenReadoutFocusGeneration++
                token
            } else {
                null
            }
            _mediaFocusState.value = MediaFocusState.PAUSED
        }
        if (parkedRingtoneTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(parkedRingtoneTokenToAbandon) }
        }
        if (parkedMicCaptureTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(parkedMicCaptureTokenToAbandon) }
        }
        if (parkedTonePreviewTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(parkedTonePreviewTokenToAbandon) }
        }
        if (parkedSpokenReadoutTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(parkedSpokenReadoutTokenToAbandon) }
        }
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
    }

    /**
     * Explicitly recover parcel media focus after an external `AUDIOFOCUS_LOSS` (e.g. user tapped
     * reconnect or Play Media). Still respects active voice, ringtone, and tone preview priority.
     */
    fun requestMediaFocusRecovery(): MediaFocusState {
        val shouldRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            mediaLostPermanently = false
            if (!mediaWanted) {
                shouldRequest = false
                currentState = _mediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                shouldRequest = false
                val state = higherThanMediaFocusStateLocked()
                _mediaFocusState.value = state
                currentState = state
            } else if (mediaFocusHeld) {
                shouldRequest = false
                _mediaFocusState.value = MediaFocusState.GAINED
                currentState = MediaFocusState.GAINED
            } else {
                shouldRequest = true
                currentState = _mediaFocusState.value
            }
        }
        return if (shouldRequest) requestMediaFocusIfIdle() else currentState
    }

    /** Abandon all held voice, ringtone, mic capture, tone preview, spoken readout, UI chime, and media audio focus requests cleanly. Idempotent. */
    fun release() {
        val voiceTokenToAbandon: Long?
        val ringtoneTokenToAbandon: Long?
        val micCaptureTokenToAbandon: Long?
        val tonePreviewTokenToAbandon: Long?
        val spokenReadoutTokenToAbandon: Long?
        val uiChimeTokenToAbandon: Long?
        val mediaTokenToAbandon: Long?
        synchronized(lock) {
            voiceTokenToAbandon = if (voiceFocusActive || voiceFocusOwner != null) voiceFocusRequestToken else null
            ringtoneTokenToAbandon = if (ringtoneFocusActive || ringtoneFocusTransientlyLost || ringtoneFocusOwner != null) {
                ringtoneFocusRequestToken
            } else {
                null
            }
            micCaptureTokenToAbandon = if (
                micCaptureFocusActive ||
                micCaptureFocusTransientlyLost ||
                micCaptureFocusOwner != null
            ) {
                micCaptureFocusRequestToken
            } else {
                null
            }
            tonePreviewTokenToAbandon = if (tonePreviewFocusActive || tonePreviewFocusTransientlyLost || tonePreviewFocusOwner != null) {
                tonePreviewFocusRequestToken
            } else {
                null
            }
            spokenReadoutTokenToAbandon = if (
                spokenReadoutFocusActive ||
                spokenReadoutFocusTransientlyLost ||
                spokenReadoutFocusOwner != null
            ) {
                spokenReadoutFocusRequestToken
            } else {
                null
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
            ringtoneFocusOwner = null
            ringtoneFocusListener = null
            ringtoneFocusActive = false
            ringtoneFocusTransientlyLost = false
            ringtoneFocusRequestToken = null
            ringtoneFocusGeneration++
            micCaptureFocusOwner = null
            micCaptureFocusListener = null
            micCaptureFocusActive = false
            micCaptureFocusTransientlyLost = false
            micCaptureFocusRequestToken = null
            micCaptureFocusGeneration++
            tonePreviewFocusOwner = null
            tonePreviewFocusListener = null
            tonePreviewFocusActive = false
            tonePreviewFocusTransientlyLost = false
            tonePreviewFocusRequestToken = null
            tonePreviewFocusGeneration++
            spokenReadoutFocusOwner = null
            spokenReadoutFocusListener = null
            spokenReadoutFocusActive = false
            spokenReadoutFocusTransientlyLost = false
            spokenReadoutFocusRequestToken = null
            spokenReadoutFocusGeneration++
            uiChimeExternalFocusHeld = false
            uiChimeExternalLeaseCount = 0
            uiChimeCoMixLeaseCount = 0
            uiChimeFocusRequestToken = null
            uiChimeFocusGeneration++
            mediaWanted = false
            mediaFocusHeld = false
            mediaLostPermanently = false
            mediaFocusRequestToken = null
            mediaFocusGeneration++
            _mediaFocusState.value = MediaFocusState.GAINED
        }
        if (voiceTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonVoiceFocus(voiceTokenToAbandon) }
        }
        if (ringtoneTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(ringtoneTokenToAbandon) }
        }
        if (micCaptureTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(micCaptureTokenToAbandon) }
        }
        if (tonePreviewTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(tonePreviewTokenToAbandon) }
        }
        if (spokenReadoutTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(spokenReadoutTokenToAbandon) }
        }
        if (uiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
        }
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
    }

    private fun requestMediaFocusIfIdle(): MediaFocusState {
        val gen: Long
        val uiChimeTokenToAbandon: Long?
        synchronized(lock) {
            if (!mediaWanted) return MediaFocusState.GAINED
            if (hasHigherThanMediaFocusLocked()) {
                val state = higherThanMediaFocusStateLocked()
                _mediaFocusState.value = state
                return state
            }
            if (mediaFocusHeld) return _mediaFocusState.value
            uiChimeTokenToAbandon = if (uiChimeExternalFocusHeld) uiChimeFocusRequestToken else null
            if (uiChimeExternalFocusHeld) {
                uiChimeExternalFocusHeld = false
                uiChimeExternalLeaseCount = 0
                uiChimeFocusRequestToken = null
                uiChimeFocusGeneration++
            }
            gen = ++mediaFocusGeneration
        }

        if (uiChimeTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonUiChimeFocus(uiChimeTokenToAbandon) }
        }

        val result = runCatching {
            bridge.requestMediaFocus(gen) { change -> onMediaFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonBecauseSuperseded = false
        val state = synchronized(lock) {
            if (gen != mediaFocusGeneration) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                _mediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                mediaFocusHeld = false
                mediaFocusRequestToken = null
                val state = higherThanMediaFocusStateLocked()
                _mediaFocusState.value = state
                state
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                mediaFocusHeld = true
                mediaFocusRequestToken = gen
                mediaLostPermanently = false
                _mediaFocusState.value = MediaFocusState.GAINED
                MediaFocusState.GAINED
            } else {
                mediaFocusHeld = false
                mediaFocusRequestToken = null
                _mediaFocusState.value = MediaFocusState.PAUSED
                MediaFocusState.PAUSED
            }
        }

        if (abandonBecauseSuperseded) {
            val _ = runCatching { bridge.abandonMediaFocus(gen) }
        }
        return state
    }

    private fun onVoiceFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        val listener = synchronized(lock) {
            if (gen != voiceFocusGeneration || !voiceFocusActive) return
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    voiceFocusActive = false
                    voiceFocusTransientlyLost = false
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    voiceFocusTransientlyLost = true
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                AudioManager.AUDIOFOCUS_GAIN,
                -> {
                    voiceFocusTransientlyLost = false
                    if (mediaWanted && !mediaLostPermanently) {
                        _mediaFocusState.value = MediaFocusState.DUCKED
                    }
                }
            }
            voiceFocusListener
        }
        listener?.invoke(focusChange)
    }

    private fun onRingtoneFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var tokenToAbandon: Long? = null
        var shouldRestoreMedia = false
        val listener = synchronized(lock) {
            if (gen != ringtoneFocusGeneration || (!ringtoneFocusActive && !ringtoneFocusTransientlyLost)) return
            val isParked = !ringtoneFocusActive && ringtoneFocusTransientlyLost && ringtoneFocusOwner == null
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    ringtoneFocusActive = false
                    ringtoneFocusTransientlyLost = false
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    if (isParked) {
                        tokenToAbandon = ringtoneFocusRequestToken
                        ringtoneFocusListener = null
                        ringtoneFocusRequestToken = null
                        ringtoneFocusGeneration++
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    ringtoneFocusActive = false
                    ringtoneFocusTransientlyLost = true
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (ringtoneFocusTransientlyLost) {
                        ringtoneFocusTransientlyLost = false
                        if (isParked) {
                            tokenToAbandon = ringtoneFocusRequestToken
                            ringtoneFocusListener = null
                            ringtoneFocusRequestToken = null
                            ringtoneFocusGeneration++
                            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                        }
                    }
                }
            }
            ringtoneFocusListener
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonRingtoneFocus(tokenToAbandon) }
        }
        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        listener?.invoke(focusChange)
    }

    private fun onMicCaptureFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var tokenToAbandon: Long? = null
        var shouldRestoreMedia = false
        val listener = synchronized(lock) {
            if (
                gen != micCaptureFocusGeneration ||
                (!micCaptureFocusActive && !micCaptureFocusTransientlyLost)
            ) {
                return
            }
            val isParked = !micCaptureFocusActive && micCaptureFocusTransientlyLost && micCaptureFocusOwner == null
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    micCaptureFocusActive = false
                    micCaptureFocusTransientlyLost = false
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    if (isParked) {
                        tokenToAbandon = micCaptureFocusRequestToken
                        micCaptureFocusListener = null
                        micCaptureFocusRequestToken = null
                        micCaptureFocusGeneration++
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    micCaptureFocusActive = false
                    micCaptureFocusTransientlyLost = true
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (micCaptureFocusTransientlyLost) {
                        micCaptureFocusTransientlyLost = false
                        if (isParked) {
                            tokenToAbandon = micCaptureFocusRequestToken
                            micCaptureFocusListener = null
                            micCaptureFocusRequestToken = null
                            micCaptureFocusGeneration++
                            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                        }
                    }
                }
            }
            micCaptureFocusListener
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMicCaptureFocus(tokenToAbandon) }
        }
        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        listener?.invoke(focusChange)
    }

    private fun onTonePreviewFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var tokenToAbandon: Long? = null
        var shouldRestoreMedia = false
        val listener = synchronized(lock) {
            if (gen != tonePreviewFocusGeneration || (!tonePreviewFocusActive && !tonePreviewFocusTransientlyLost)) return
            val isParked = !tonePreviewFocusActive && tonePreviewFocusTransientlyLost && tonePreviewFocusOwner == null
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    tonePreviewFocusActive = false
                    tonePreviewFocusTransientlyLost = false
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    if (isParked) {
                        tokenToAbandon = tonePreviewFocusRequestToken
                        tonePreviewFocusListener = null
                        tonePreviewFocusRequestToken = null
                        tonePreviewFocusGeneration++
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    tonePreviewFocusActive = false
                    tonePreviewFocusTransientlyLost = true
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (tonePreviewFocusTransientlyLost) {
                        tonePreviewFocusTransientlyLost = false
                        if (isParked) {
                            tokenToAbandon = tonePreviewFocusRequestToken
                            tonePreviewFocusListener = null
                            tonePreviewFocusRequestToken = null
                            tonePreviewFocusGeneration++
                            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                        }
                    }
                }
            }
            tonePreviewFocusListener
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonTonePreviewFocus(tokenToAbandon) }
        }
        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        listener?.invoke(focusChange)
    }

    private fun onSpokenReadoutFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var tokenToAbandon: Long? = null
        var shouldRestoreMedia = false
        val listener = synchronized(lock) {
            if (
                gen != spokenReadoutFocusGeneration ||
                (!spokenReadoutFocusActive && !spokenReadoutFocusTransientlyLost)
            ) {
                return
            }
            val isParked = !spokenReadoutFocusActive && spokenReadoutFocusTransientlyLost && spokenReadoutFocusOwner == null
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    spokenReadoutFocusActive = false
                    spokenReadoutFocusTransientlyLost = false
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                    if (isParked) {
                        tokenToAbandon = spokenReadoutFocusRequestToken
                        spokenReadoutFocusListener = null
                        spokenReadoutFocusRequestToken = null
                        spokenReadoutFocusGeneration++
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    spokenReadoutFocusActive = false
                    spokenReadoutFocusTransientlyLost = true
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (spokenReadoutFocusTransientlyLost) {
                        spokenReadoutFocusTransientlyLost = false
                        if (isParked) {
                            tokenToAbandon = spokenReadoutFocusRequestToken
                            spokenReadoutFocusListener = null
                            spokenReadoutFocusRequestToken = null
                            spokenReadoutFocusGeneration++
                            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                        }
                    }
                }
            }
            spokenReadoutFocusListener
        }
        if (tokenToAbandon != null) {
            val _ = runCatching { bridge.abandonSpokenReadoutFocus(tokenToAbandon) }
        }
        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        listener?.invoke(focusChange)
    }

    private fun onMediaFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var mediaTokenToAbandon: Long? = null
        synchronized(lock) {
            if (gen != mediaFocusGeneration || hasHigherThanMediaFocusLocked()) return
            when (focusChange) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    mediaFocusHeld = true
                    mediaLostPermanently = false
                    _mediaFocusState.value = MediaFocusState.GAINED
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    _mediaFocusState.value = MediaFocusState.DUCKED
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }

                AudioManager.AUDIOFOCUS_LOSS -> {
                    mediaTokenToAbandon = mediaFocusRequestToken ?: gen
                    mediaFocusHeld = false
                    mediaFocusRequestToken = null
                    mediaLostPermanently = true
                    mediaFocusGeneration++
                    _mediaFocusState.value = MediaFocusState.PAUSED
                }
            }
        }
        if (mediaTokenToAbandon != null) {
            val _ = runCatching { bridge.abandonMediaFocus(mediaTokenToAbandon) }
        }
    }

    /** Single-use reference-counted lease token returned by [acquireUiChimeLease]. */
    class UiChimeFocusLease internal constructor(
        internal val generation: Long,
        internal val externalFocus: Boolean,
    ) {
        private val released = AtomicBoolean(false)

        internal fun markReleased(): Boolean = released.compareAndSet(false, true)
    }

    internal interface FocusBridge {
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
        fun requestUiChimeFocus(token: Long): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonUiChimeFocus(token: Long) = Unit
        fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int
        fun abandonMediaFocus(token: Long)
    }

    private class AndroidFocusBridge(
        appContext: Context,
    ) : FocusBridge {
        private val audioManager: AudioManager? =
            appContext.getSystemService(AudioManager::class.java)

        private val bridgeLock = Any()
        private val voiceRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val ringtoneRequests = LinkedHashMap<Long, AudioFocusRequest>()
        private val micCaptureRequests = LinkedHashMap<Long, AudioFocusRequest>()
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

        override fun requestUiChimeFocus(token: Long): Int {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { /* transient UI chime */ }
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
    }

    companion object {
        /** Volume multiplier applied to parcel streams while ducked for voice, ringtone, tone preview, or external transient ducking. */
        const val DUCK_VOLUME_MULTIPLIER: Float = 0.2f
    }
}
