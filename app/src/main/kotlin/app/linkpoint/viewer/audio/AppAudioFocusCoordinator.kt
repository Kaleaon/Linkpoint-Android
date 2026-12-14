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
    private var voiceFocusGeneration: Long = 0L

    private var ringtoneFocusOwner: Any? = null
    private var ringtoneFocusListener: ((Int) -> Unit)? = null
    private var ringtoneFocusActive: Boolean = false
    private var ringtoneFocusGeneration: Long = 0L

    private var tonePreviewFocusOwner: Any? = null
    private var tonePreviewFocusListener: ((Int) -> Unit)? = null
    private var tonePreviewFocusActive: Boolean = false
    private var tonePreviewFocusGeneration: Long = 0L

    private var uiChimeExternalFocusHeld: Boolean = false
    private var uiChimeExternalLeaseCount: Int = 0
    private var uiChimeCoMixLeaseCount: Int = 0
    private var uiChimeFocusGeneration: Long = 0L

    private var mediaWanted: Boolean = false
    private var mediaFocusHeld: Boolean = false
    private var mediaLostPermanently: Boolean = false
    private var mediaFocusGeneration: Long = 0L

    private val _mediaFocusState = MutableStateFlow(MediaFocusState.GAINED)

    /** Observable focus state applied to parcel music and parcel audio media streams. */
    val mediaFocusState: StateFlow<MediaFocusState> = _mediaFocusState

    val isVoiceFocusActive: Boolean
        get() = synchronized(lock) { voiceFocusActive }

    val isRingtoneFocusActive: Boolean
        get() = synchronized(lock) { ringtoneFocusActive }

    val isTonePreviewFocusActive: Boolean
        get() = synchronized(lock) { tonePreviewFocusActive }

    val isUiChimeFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0 }

    val isUiChimeExternalFocusHeld: Boolean
        get() = synchronized(lock) { uiChimeExternalFocusHeld }

    val activeUiChimeLeases: Int
        get() = synchronized(lock) { uiChimeExternalLeaseCount + uiChimeCoMixLeaseCount }

    val isMediaFocusHeld: Boolean
        get() = synchronized(lock) { mediaFocusHeld }

    private fun hasHigherThanMediaFocusLocked(): Boolean = voiceFocusActive || ringtoneFocusActive || tonePreviewFocusActive

    /**
     * Request voice communication focus (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE`).
     * Preempts any active ringtone, tone preview, external UI chime focus, and parcel media focus
     * so Android never fires a self-inflicted focus loss on voice.
     */
    fun requestVoiceFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit,
    ): Int {
        val abandonMedia: Boolean
        val abandonPreviousVoice: Boolean
        val abandonRingtone: Boolean
        val preemptedRingtoneListener: ((Int) -> Unit)?
        val abandonTonePreview: Boolean
        val preemptedTonePreviewListener: ((Int) -> Unit)?
        val abandonUiChime: Boolean
        val gen: Long
        synchronized(lock) {
            abandonMedia = mediaFocusHeld
            if (mediaFocusHeld) {
                mediaFocusHeld = false
                mediaFocusGeneration++
            }
            if (mediaWanted && !mediaLostPermanently) {
                _mediaFocusState.value = MediaFocusState.DUCKED
            }
            abandonRingtone = ringtoneFocusActive || ringtoneFocusOwner != null
            preemptedRingtoneListener = if (ringtoneFocusActive) ringtoneFocusListener else null
            if (abandonRingtone) {
                ringtoneFocusActive = false
                ringtoneFocusOwner = null
                ringtoneFocusListener = null
                ringtoneFocusGeneration++
            }
            abandonTonePreview = tonePreviewFocusActive || tonePreviewFocusOwner != null
            preemptedTonePreviewListener = if (tonePreviewFocusActive) tonePreviewFocusListener else null
            if (abandonTonePreview) {
                tonePreviewFocusActive = false
                tonePreviewFocusOwner = null
                tonePreviewFocusListener = null
                tonePreviewFocusGeneration++
            }
            abandonUiChime = uiChimeExternalFocusHeld
            if (uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0) {
                uiChimeExternalFocusHeld = false
                uiChimeExternalLeaseCount = 0
                uiChimeCoMixLeaseCount = 0
                uiChimeFocusGeneration++
            }
            abandonPreviousVoice = voiceFocusActive || voiceFocusOwner != null
            voiceFocusActive = false
            gen = ++voiceFocusGeneration
            voiceFocusOwner = owner
            voiceFocusListener = onFocusChange
        }

        preemptedRingtoneListener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        preemptedTonePreviewListener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        if (abandonRingtone) {
            val _ = runCatching { bridge.abandonRingtoneFocus() }
        }
        if (abandonTonePreview) {
            val _ = runCatching { bridge.abandonTonePreviewFocus() }
        }
        if (abandonUiChime) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
        }
        if (abandonPreviousVoice) {
            val _ = runCatching { bridge.abandonVoiceFocus() }
        }

        val result = runCatching {
            bridge.requestVoiceFocus { change -> onVoiceFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        synchronized(lock) {
            if (voiceFocusGeneration == gen) {
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    voiceFocusActive = true
                    if (mediaWanted && !mediaLostPermanently) {
                        _mediaFocusState.value = MediaFocusState.DUCKED
                    }
                } else {
                    voiceFocusActive = false
                    if (voiceFocusOwner === owner) {
                        voiceFocusOwner = null
                        voiceFocusListener = null
                    }
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }
            }
        }
        return result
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
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (voiceFocusOwner !== owner) return
            voiceFocusOwner = null
            voiceFocusListener = null
            voiceFocusActive = false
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

        val _ = runCatching { bridge.abandonVoiceFocus() }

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
        val abandonMedia: Boolean
        val abandonPreviousRingtone: Boolean
        val abandonTonePreview: Boolean
        val preemptedTonePreviewListener: ((Int) -> Unit)?
        val abandonUiChime: Boolean
        val gen: Long
        synchronized(lock) {
            if (voiceFocusActive) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            abandonMedia = mediaFocusHeld
            if (mediaFocusHeld) {
                mediaFocusHeld = false
                mediaFocusGeneration++
            }
            if (mediaWanted && !mediaLostPermanently) {
                _mediaFocusState.value = MediaFocusState.DUCKED
            }
            abandonTonePreview = tonePreviewFocusActive || tonePreviewFocusOwner != null
            preemptedTonePreviewListener = if (tonePreviewFocusActive) tonePreviewFocusListener else null
            if (abandonTonePreview) {
                tonePreviewFocusActive = false
                tonePreviewFocusOwner = null
                tonePreviewFocusListener = null
                tonePreviewFocusGeneration++
            }
            abandonUiChime = uiChimeExternalFocusHeld
            if (uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0) {
                uiChimeExternalFocusHeld = false
                uiChimeExternalLeaseCount = 0
                uiChimeCoMixLeaseCount = 0
                uiChimeFocusGeneration++
            }
            abandonPreviousRingtone = ringtoneFocusActive || ringtoneFocusOwner != null
            ringtoneFocusActive = false
            gen = ++ringtoneFocusGeneration
            ringtoneFocusOwner = owner
            ringtoneFocusListener = onFocusChange
        }

        preemptedTonePreviewListener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        if (abandonTonePreview) {
            val _ = runCatching { bridge.abandonTonePreviewFocus() }
        }
        if (abandonUiChime) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
        }
        if (abandonPreviousRingtone) {
            val _ = runCatching { bridge.abandonRingtoneFocus() }
        }

        val result = runCatching {
            bridge.requestRingtoneFocus { change -> onRingtoneFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (ringtoneFocusGeneration != gen || voiceFocusActive) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (ringtoneFocusOwner === owner) {
                    ringtoneFocusOwner = null
                    ringtoneFocusListener = null
                    ringtoneFocusActive = false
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
                restoreMedia = abandonMedia && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonRingtoneFocus() }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

    /**
     * Abandon foreground ringtone focus for [owner] and restore parcel media focus when neither
     * voice communication, tone preview, nor permanent external focus loss is active.
     */
    fun abandonRingtoneFocus(owner: Any) {
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (ringtoneFocusOwner !== owner) return
            ringtoneFocusOwner = null
            ringtoneFocusListener = null
            ringtoneFocusActive = false
            ringtoneFocusGeneration++
            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
        }

        val _ = runCatching { bridge.abandonRingtoneFocus() }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
    }

    /**
     * Request transient notification tone preview focus (`USAGE_NOTIFICATION`,
     * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`). Denied while voice communication or foreground
     * ringtone focus is active; ducks parcel media until [abandonTonePreviewFocus] is called.
     */
    fun requestTonePreviewFocus(
        owner: Any,
        onFocusChange: (Int) -> Unit = {},
    ): Int {
        val abandonMedia: Boolean
        val abandonPreviousPreview: Boolean
        val preemptedPreviewListener: ((Int) -> Unit)?
        val abandonUiChime: Boolean
        val gen: Long
        synchronized(lock) {
            if (voiceFocusActive || ringtoneFocusActive) {
                return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            abandonMedia = mediaFocusHeld
            if (mediaFocusHeld) {
                mediaFocusHeld = false
                mediaFocusGeneration++
            }
            if (mediaWanted && !mediaLostPermanently) {
                _mediaFocusState.value = MediaFocusState.DUCKED
            }
            abandonUiChime = uiChimeExternalFocusHeld
            if (uiChimeExternalFocusHeld || uiChimeCoMixLeaseCount > 0) {
                uiChimeExternalFocusHeld = false
                uiChimeExternalLeaseCount = 0
                uiChimeCoMixLeaseCount = 0
                uiChimeFocusGeneration++
            }
            abandonPreviousPreview = tonePreviewFocusActive || tonePreviewFocusOwner != null
            preemptedPreviewListener = if (tonePreviewFocusActive && tonePreviewFocusOwner !== owner) {
                tonePreviewFocusListener
            } else {
                null
            }
            tonePreviewFocusActive = false
            gen = ++tonePreviewFocusGeneration
            tonePreviewFocusOwner = owner
            tonePreviewFocusListener = onFocusChange
        }

        preemptedPreviewListener?.invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        if (abandonUiChime) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
        }
        if (abandonPreviousPreview) {
            val _ = runCatching { bridge.abandonTonePreviewFocus() }
        }

        val result = runCatching {
            bridge.requestTonePreviewFocus { change -> onTonePreviewFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonSuperseded = false
        var restoreMedia = false
        val effectiveResult = synchronized(lock) {
            if (tonePreviewFocusGeneration != gen || voiceFocusActive || ringtoneFocusActive) {
                abandonSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (tonePreviewFocusOwner === owner) {
                    tonePreviewFocusOwner = null
                    tonePreviewFocusListener = null
                    tonePreviewFocusActive = false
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
                restoreMedia = abandonMedia && mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
                result
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonTonePreviewFocus() }
        }
        if (restoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
        return effectiveResult
    }

    /**
     * Abandon notification tone preview focus for [owner] and restore parcel media focus when
     * higher-priority lanes are idle and no permanent external focus loss occurred.
     */
    fun abandonTonePreviewFocus(owner: Any) {
        val shouldRestoreMedia: Boolean
        synchronized(lock) {
            if (tonePreviewFocusOwner !== owner) return
            tonePreviewFocusOwner = null
            tonePreviewFocusListener = null
            tonePreviewFocusActive = false
            tonePreviewFocusGeneration++
            shouldRestoreMedia = mediaWanted && !mediaLostPermanently && !hasHigherThanMediaFocusLocked()
        }

        val _ = runCatching { bridge.abandonTonePreviewFocus() }

        if (shouldRestoreMedia) {
            val _ = requestMediaFocusIfIdle()
        }
    }

    /**
     * Acquire a reference-counted foreground UI chime focus lease.
     *
     * - Returns `null` when voice, ringtone, or tone preview focus is active.
     * - When parcel media already holds focus ([isMediaFocusHeld]), grants an internal co-mixing
     *   lease without requesting raw Android `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, keeping parcel
     *   music at 100% volume (`MediaFocusState.GAINED`).
     * - When parcel media is idle, acquires a single shared Android
     *   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` request so external music apps duck cleanly.
     */
    fun acquireUiChimeLease(): UiChimeFocusLease? {
        val gen: Long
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
            gen = ++uiChimeFocusGeneration
        }

        val result = runCatching { bridge.requestUiChimeFocus() }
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
            } else {
                uiChimeExternalFocusHeld = true
                uiChimeExternalLeaseCount++
                UiChimeFocusLease(generation = gen, externalFocus = true)
            }
        }
        if (abandonSuperseded) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
        return lease
    }

    /**
     * Releases a previously acquired [UiChimeFocusLease]. Idempotent; abandons Android transient
     * focus only when the final active external lease completes.
     */
    fun releaseUiChimeLease(lease: UiChimeFocusLease) {
        if (!lease.markReleased()) return
        val shouldAbandon = synchronized(lock) {
            if (lease.generation != uiChimeFocusGeneration) {
                false
            } else if (!lease.externalFocus) {
                uiChimeCoMixLeaseCount = (uiChimeCoMixLeaseCount - 1).coerceAtLeast(0)
                false
            } else if (!uiChimeExternalFocusHeld) {
                false
            } else {
                uiChimeExternalLeaseCount = (uiChimeExternalLeaseCount - 1).coerceAtLeast(0)
                if (uiChimeExternalLeaseCount == 0) {
                    uiChimeExternalFocusHeld = false
                    true
                } else {
                    false
                }
            }
        }
        if (shouldAbandon) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
    }

    /**
     * Immediately abandons any held UI chime transient focus (e.g. on background transition) and
     * invalidates outstanding leases so late `finally` releases do not double-abandon.
     */
    fun abandonUiChimeFocus() {
        val shouldAbandon = synchronized(lock) {
            val held = uiChimeExternalFocusHeld
            uiChimeExternalFocusHeld = false
            uiChimeExternalLeaseCount = 0
            uiChimeCoMixLeaseCount = 0
            uiChimeFocusGeneration++
            held
        }
        if (shouldAbandon) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
    }

    /**
     * Update whether any parcel stream (music and/or audio media) currently wants playback.
     * Shares a single Android `AUDIOFOCUS_GAIN` grant across both streams when higher-priority
     * lanes are idle, and never requests `AUDIOFOCUS_GAIN` while voice, ringtone, or tone preview
     * holds focus.
     */
    fun setMediaPlaybackWanted(wanted: Boolean): MediaFocusState {
        val abandonMedia: Boolean
        val needRequest: Boolean
        val currentState: MediaFocusState
        synchronized(lock) {
            val wasWanted = mediaWanted
            mediaWanted = wanted
            if (!wanted) {
                mediaLostPermanently = false
                abandonMedia = mediaFocusHeld
                if (mediaFocusHeld) {
                    mediaFocusHeld = false
                    mediaFocusGeneration++
                }
                _mediaFocusState.value = MediaFocusState.GAINED
                needRequest = false
                currentState = MediaFocusState.GAINED
            } else if (wasWanted && mediaLostPermanently) {
                // External app took permanent focus or output became noisy while parcel audio
                // remained configured on; do not steal focus back or un-pause until the user
                // explicitly restarts/reconnects playback.
                abandonMedia = false
                needRequest = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                currentState = MediaFocusState.PAUSED
            } else if (hasHigherThanMediaFocusLocked()) {
                mediaLostPermanently = false
                abandonMedia = false
                needRequest = false
                _mediaFocusState.value = MediaFocusState.DUCKED
                currentState = MediaFocusState.DUCKED
            } else if (mediaFocusHeld) {
                abandonMedia = false
                needRequest = false
                currentState = _mediaFocusState.value
            } else {
                mediaLostPermanently = false
                abandonMedia = false
                needRequest = true
                currentState = _mediaFocusState.value
            }
        }

        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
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
        val abandonMedia: Boolean
        synchronized(lock) {
            if (!mediaWanted) return
            mediaLostPermanently = true
            abandonMedia = mediaFocusHeld
            mediaFocusHeld = false
            mediaFocusGeneration++
            _mediaFocusState.value = MediaFocusState.PAUSED
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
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
                _mediaFocusState.value = MediaFocusState.DUCKED
                currentState = MediaFocusState.DUCKED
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

    /** Abandon all held voice, ringtone, tone preview, UI chime, and media audio focus requests cleanly. Idempotent. */
    fun release() {
        val abandonVoice: Boolean
        val abandonRingtone: Boolean
        val abandonTonePreview: Boolean
        val abandonUiChime: Boolean
        val abandonMedia: Boolean
        synchronized(lock) {
            abandonVoice = voiceFocusActive || voiceFocusOwner != null
            abandonRingtone = ringtoneFocusActive || ringtoneFocusOwner != null
            abandonTonePreview = tonePreviewFocusActive || tonePreviewFocusOwner != null
            abandonUiChime = uiChimeExternalFocusHeld
            abandonMedia = mediaFocusHeld
            voiceFocusOwner = null
            voiceFocusListener = null
            voiceFocusActive = false
            voiceFocusGeneration++
            ringtoneFocusOwner = null
            ringtoneFocusListener = null
            ringtoneFocusActive = false
            ringtoneFocusGeneration++
            tonePreviewFocusOwner = null
            tonePreviewFocusListener = null
            tonePreviewFocusActive = false
            tonePreviewFocusGeneration++
            uiChimeExternalFocusHeld = false
            uiChimeExternalLeaseCount = 0
            uiChimeCoMixLeaseCount = 0
            uiChimeFocusGeneration++
            mediaWanted = false
            mediaFocusHeld = false
            mediaLostPermanently = false
            mediaFocusGeneration++
            _mediaFocusState.value = MediaFocusState.GAINED
        }
        if (abandonVoice) {
            val _ = runCatching { bridge.abandonVoiceFocus() }
        }
        if (abandonRingtone) {
            val _ = runCatching { bridge.abandonRingtoneFocus() }
        }
        if (abandonTonePreview) {
            val _ = runCatching { bridge.abandonTonePreviewFocus() }
        }
        if (abandonUiChime) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
        }
    }

    private fun requestMediaFocusIfIdle(): MediaFocusState {
        val gen: Long
        val abandonUiChime: Boolean
        synchronized(lock) {
            if (!mediaWanted) return MediaFocusState.GAINED
            if (hasHigherThanMediaFocusLocked()) {
                _mediaFocusState.value = MediaFocusState.DUCKED
                return MediaFocusState.DUCKED
            }
            if (mediaFocusHeld) return _mediaFocusState.value
            abandonUiChime = uiChimeExternalFocusHeld
            if (uiChimeExternalFocusHeld) {
                uiChimeExternalFocusHeld = false
                uiChimeExternalLeaseCount = 0
                uiChimeFocusGeneration++
            }
            gen = ++mediaFocusGeneration
        }

        if (abandonUiChime) {
            val _ = runCatching { bridge.abandonUiChimeFocus() }
        }

        val result = runCatching {
            bridge.requestMediaFocus { change -> onMediaFocusChange(gen, change) }
        }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

        var abandonBecauseSuperseded = false
        val state = synchronized(lock) {
            if (gen != mediaFocusGeneration) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                _mediaFocusState.value
            } else if (hasHigherThanMediaFocusLocked()) {
                abandonBecauseSuperseded = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                mediaFocusHeld = false
                _mediaFocusState.value = MediaFocusState.DUCKED
                MediaFocusState.DUCKED
            } else if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                mediaFocusHeld = true
                mediaLostPermanently = false
                _mediaFocusState.value = MediaFocusState.GAINED
                MediaFocusState.GAINED
            } else {
                mediaFocusHeld = false
                _mediaFocusState.value = MediaFocusState.PAUSED
                MediaFocusState.PAUSED
            }
        }

        if (abandonBecauseSuperseded) {
            val _ = runCatching { bridge.abandonMediaFocus() }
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
                    if (mediaWanted) {
                        mediaLostPermanently = true
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (mediaWanted) {
                        _mediaFocusState.value = MediaFocusState.PAUSED
                    }
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
                AudioManager.AUDIOFOCUS_GAIN,
                -> {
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
        val listener = synchronized(lock) {
            if (gen != ringtoneFocusGeneration || !ringtoneFocusActive) return
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                ringtoneFocusActive = false
            }
            ringtoneFocusListener
        }
        listener?.invoke(focusChange)
    }

    private fun onTonePreviewFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        val listener = synchronized(lock) {
            if (gen != tonePreviewFocusGeneration || !tonePreviewFocusActive) return
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                tonePreviewFocusActive = false
            }
            tonePreviewFocusListener
        }
        listener?.invoke(focusChange)
    }

    private fun onMediaFocusChange(
        gen: Long,
        focusChange: Int,
    ) {
        var abandonMedia = false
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
                    mediaFocusHeld = false
                    mediaLostPermanently = true
                    mediaFocusGeneration++
                    _mediaFocusState.value = MediaFocusState.PAUSED
                    abandonMedia = true
                }
            }
        }
        if (abandonMedia) {
            val _ = runCatching { bridge.abandonMediaFocus() }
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
        fun requestVoiceFocus(onFocusChange: (Int) -> Unit): Int
        fun abandonVoiceFocus()
        fun requestRingtoneFocus(onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonRingtoneFocus() = Unit
        fun requestTonePreviewFocus(onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonTonePreviewFocus() = Unit
        fun requestUiChimeFocus(): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        fun abandonUiChimeFocus() = Unit
        fun requestMediaFocus(onFocusChange: (Int) -> Unit): Int
        fun abandonMediaFocus()
    }

    private class AndroidFocusBridge(
        appContext: Context,
    ) : FocusBridge {
        private val audioManager: AudioManager? =
            appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        private val bridgeLock = Any()
        private var voiceRequest: AudioFocusRequest? = null
        private var ringtoneRequest: AudioFocusRequest? = null
        private var tonePreviewRequest: AudioFocusRequest? = null
        private var uiChimeRequest: AudioFocusRequest? = null
        private var mediaRequest: AudioFocusRequest? = null

        override fun requestVoiceFocus(onFocusChange: (Int) -> Unit): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(bridgeLock) {
                val existing = voiceRequest
                voiceRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            synchronized(bridgeLock) {
                voiceRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (voiceRequest === req) {
                        voiceRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    if (voiceRequest === req) {
                        voiceRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonVoiceFocus() {
            val req = synchronized(bridgeLock) {
                val existing = voiceRequest
                voiceRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun requestRingtoneFocus(onFocusChange: (Int) -> Unit): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(bridgeLock) {
                val existing = ringtoneRequest
                ringtoneRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            synchronized(bridgeLock) {
                ringtoneRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (ringtoneRequest === req) {
                        ringtoneRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    if (ringtoneRequest === req) {
                        ringtoneRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonRingtoneFocus() {
            val req = synchronized(bridgeLock) {
                val existing = ringtoneRequest
                ringtoneRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun requestTonePreviewFocus(onFocusChange: (Int) -> Unit): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(bridgeLock) {
                val existing = tonePreviewRequest
                tonePreviewRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            synchronized(bridgeLock) {
                tonePreviewRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (tonePreviewRequest === req) {
                        tonePreviewRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    if (tonePreviewRequest === req) {
                        tonePreviewRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonTonePreviewFocus() {
            val req = synchronized(bridgeLock) {
                val existing = tonePreviewRequest
                tonePreviewRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun requestUiChimeFocus(): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(bridgeLock) {
                val existing = uiChimeRequest
                uiChimeRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { /* transient UI chime */ }
                .build()
            synchronized(bridgeLock) {
                uiChimeRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (uiChimeRequest === req) {
                        uiChimeRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    if (uiChimeRequest === req) {
                        uiChimeRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonUiChimeFocus() {
            val req = synchronized(bridgeLock) {
                val existing = uiChimeRequest
                uiChimeRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }

        override fun requestMediaFocus(onFocusChange: (Int) -> Unit): Int {
            val am = audioManager ?: return AudioManager.AUDIOFOCUS_REQUEST_FAILED
            val previous = synchronized(bridgeLock) {
                val existing = mediaRequest
                mediaRequest = null
                existing
            }
            if (previous != null) {
                val _ = am.abandonAudioFocusRequest(previous)
            }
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
            synchronized(bridgeLock) {
                mediaRequest = req
            }
            val result = try {
                am.requestAudioFocus(req)
            } catch (t: Throwable) {
                synchronized(bridgeLock) {
                    if (mediaRequest === req) {
                        mediaRequest = null
                    }
                }
                throw t
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(bridgeLock) {
                    if (mediaRequest === req) {
                        mediaRequest = null
                    }
                }
            }
            return result
        }

        override fun abandonMediaFocus() {
            val req = synchronized(bridgeLock) {
                val existing = mediaRequest
                mediaRequest = null
                existing
            } ?: return
            val _ = audioManager?.abandonAudioFocusRequest(req)
        }
    }

    companion object {
        /** Volume multiplier applied to parcel streams while ducked for voice, ringtone, tone preview, or external transient ducking. */
        const val DUCK_VOLUME_MULTIPLIER: Float = 0.2f
    }
}
