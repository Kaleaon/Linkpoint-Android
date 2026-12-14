package app.linkpoint.viewer.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground incoming-call ringtone controller backed by Android's [RingtoneManager] using
 * [AudioAttributes.USAGE_NOTIFICATION_RINGTONE].
 *
 * - Enforces [SystemAudioPolicyGate] (OS Silent, Vibrate, Do Not Disturb, and active call mode)
 *   before requesting ringtone focus or starting playback so parcel music is never ducked when
 *   ringing is suppressed.
 * - On API 28+ (`Build.VERSION_CODES.P`), uses native `Ringtone.isLooping = true`.
 * - On API 26–27, uses a coroutine replay fallback that restarts playback whenever the ringtone
 *   finishes a cycle while still active.
 * - Integrates with [AppAudioFocusCoordinator] so active ringing ducks parcel music/audio streams
 *   and restores them cleanly when ringing stops without accepting the call.
 */
class IncomingCallRingtoneController internal constructor(
    private val scope: CoroutineScope,
    private val audioFocusCoordinator: AppAudioFocusCoordinator?,
    private val bridge: RingtonePlayerBridge,
    private val policyGate: SystemAudioPolicyGate? = null,
    private val replayPollIntervalMs: Long = DEFAULT_REPLAY_POLL_INTERVAL_MS,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        audioFocusCoordinator: AppAudioFocusCoordinator? = null,
        policyGate: SystemAudioPolicyGate = SystemAudioPolicyGate(context),
    ) : this(
        scope = scope,
        audioFocusCoordinator = audioFocusCoordinator,
        bridge = AndroidRingtonePlayerBridge(context.applicationContext),
        policyGate = policyGate,
    )

    private val lock = Any()
    private var ringtoneGeneration: Long = 0L
    private var activeCallId: String? = null
    private var activeFocusOwner: Any? = null
    private var activePlaybackToken: Long? = null
    private var focusAcquired: Boolean = false
    private var replayJob: Job? = null

    private val _isRinging = MutableStateFlow(false)

    /** True while the foreground ringtone is actively playing for an incoming voice call. */
    val isRinging: StateFlow<Boolean> = _isRinging.asStateFlow()

    /**
     * Start looping the device ringtone for [callId]. Idempotent if already ringing for [callId].
     */
    fun start(callId: String) {
        if (policyGate != null && !policyGate.allowsIncomingRingtone()) {
            stop()
            return
        }

        val attemptFocusOwner = Any()
        val jobToCancel: Job?
        val previousTokenToStop: Long?
        val previousOwnerToAbandon: Any?
        val gen: Long
        synchronized(lock) {
            if (_isRinging.value && activeCallId == callId) return
            val hadActive = _isRinging.value || activeCallId != null || replayJob != null
            previousTokenToStop = if (hadActive) activePlaybackToken else null
            previousOwnerToAbandon = if (focusAcquired) activeFocusOwner else null
            jobToCancel = replayJob
            replayJob = null
            focusAcquired = false
            _isRinging.value = false
            gen = ++ringtoneGeneration
            activeCallId = callId
            activeFocusOwner = attemptFocusOwner
            activePlaybackToken = gen
        }
        jobToCancel?.cancel()
        if (previousTokenToStop != null) {
            val _ = runCatching { bridge.stop(previousTokenToStop) }
        }
        if (previousOwnerToAbandon != null) {
            audioFocusCoordinator?.abandonRingtoneFocus(previousOwnerToAbandon, externalLoss = false)
        }

        val focusResult = audioFocusCoordinator?.requestRingtoneFocus(attemptFocusOwner) { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> stopIfGeneration(gen, externalLoss = true)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stopIfGeneration(gen, externalLoss = false)
            }
        }
        if (focusResult != null && focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            synchronized(lock) {
                if (ringtoneGeneration == gen) {
                    activeCallId = null
                    activeFocusOwner = null
                    activePlaybackToken = null
                    focusAcquired = false
                    _isRinging.value = false
                }
            }
            return
        }

        val stillCurrentBeforePlay = synchronized(lock) {
            if (ringtoneGeneration == gen) {
                focusAcquired = focusResult != null
                true
            } else {
                false
            }
        }
        if (!stillCurrentBeforePlay) {
            if (focusResult != null) {
                audioFocusCoordinator.abandonRingtoneFocus(attemptFocusOwner, externalLoss = false)
            }
            return
        }

        val started = runCatching { bridge.play(gen) }.getOrDefault(false)
        if (!started) {
            val shouldAbandon = synchronized(lock) {
                if (ringtoneGeneration == gen) {
                    val held = focusAcquired
                    activeCallId = null
                    activeFocusOwner = null
                    activePlaybackToken = null
                    focusAcquired = false
                    _isRinging.value = false
                    held
                } else {
                    false
                }
            }
            if (shouldAbandon) {
                audioFocusCoordinator?.abandonRingtoneFocus(attemptFocusOwner, externalLoss = false)
            }
            return
        }

        var stoppedConcurrently = false
        synchronized(lock) {
            if (ringtoneGeneration != gen || activeCallId != callId) {
                stoppedConcurrently = true
            } else {
                _isRinging.value = true
                if (!bridge.isNativeLoopingSupported) {
                    replayJob = scope.launch {
                        while (isActive) {
                            delay(replayPollIntervalMs)
                            val stillActive = synchronized(lock) {
                                _isRinging.value && ringtoneGeneration == gen && activeCallId == callId
                            }
                            if (!stillActive) break
                            val playing = try {
                                bridge.isPlaying(gen)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                false
                            }
                            if (!playing) {
                                val stillActiveBeforeReplay = synchronized(lock) {
                                    _isRinging.value && ringtoneGeneration == gen && activeCallId == callId
                                }
                                if (!stillActiveBeforeReplay) break
                                try {
                                    val _ = bridge.play(gen)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }
        if (stoppedConcurrently) {
            val _ = runCatching { bridge.stop(gen) }
            audioFocusCoordinator?.abandonRingtoneFocus(attemptFocusOwner, externalLoss = false)
        }
    }

    /** Stop any active foreground ringtone playback and release ringtone audio focus. Idempotent. */
    fun stop() {
        val jobToCancel: Job?
        val tokenToStop: Long?
        val ownerToAbandon: Any?
        synchronized(lock) {
            val wasRinging = _isRinging.value || activeCallId != null || replayJob != null
            tokenToStop = if (wasRinging) activePlaybackToken else null
            ownerToAbandon = if (wasRinging) activeFocusOwner else null
            jobToCancel = replayJob
            replayJob = null
            activeCallId = null
            activeFocusOwner = null
            activePlaybackToken = null
            focusAcquired = false
            ringtoneGeneration++
            _isRinging.value = false
        }
        jobToCancel?.cancel()
        if (tokenToStop != null) {
            val _ = runCatching { bridge.stop(tokenToStop) }
        }
        if (ownerToAbandon != null) {
            audioFocusCoordinator?.abandonRingtoneFocus(ownerToAbandon, externalLoss = false)
        }
    }

    /** Cleanly stop playback and release resources on host shutdown. */
    fun release() = stop()

    private fun stopIfGeneration(
        gen: Long,
        externalLoss: Boolean = false,
    ) {
        val jobToCancel: Job?
        val tokenToStop: Long?
        val ownerToAbandon: Any?
        synchronized(lock) {
            if (ringtoneGeneration != gen) return
            val wasRinging = _isRinging.value || activeCallId != null || replayJob != null
            tokenToStop = if (wasRinging) activePlaybackToken else null
            ownerToAbandon = if (wasRinging) activeFocusOwner else null
            jobToCancel = replayJob
            replayJob = null
            activeCallId = null
            activeFocusOwner = null
            activePlaybackToken = null
            focusAcquired = false
            ringtoneGeneration++
            _isRinging.value = false
        }
        jobToCancel?.cancel()
        if (tokenToStop != null) {
            val _ = runCatching { bridge.stop(tokenToStop) }
        }
        if (ownerToAbandon != null) {
            audioFocusCoordinator?.abandonRingtoneFocus(ownerToAbandon, externalLoss = externalLoss)
        }
    }

    internal interface RingtonePlayerBridge {
        val isNativeLoopingSupported: Boolean
        fun play(token: Long): Boolean
        fun stop(token: Long)
        fun isPlaying(token: Long): Boolean
    }

    private class AndroidRingtonePlayerBridge(
        private val appContext: Context,
    ) : RingtonePlayerBridge {
        private val bridgeLock = Any()
        private val ringtones = LinkedHashMap<Long, Ringtone>()

        override val isNativeLoopingSupported: Boolean
            get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

        override fun play(token: Long): Boolean {
            val existing = synchronized(bridgeLock) { ringtones[token] }
            val ringtone = if (existing != null) {
                existing
            } else {
                val created = createRingtone() ?: return false
                synchronized(bridgeLock) {
                    val _ = ringtones.put(token, created)
                }
                created
            }
            if (!ringtone.isPlaying) {
                try {
                    ringtone.play()
                } catch (t: Throwable) {
                    synchronized(bridgeLock) {
                        if (ringtones[token] === ringtone) {
                            val _ = ringtones.remove(token)
                        }
                    }
                    throw t
                }
            }
            return true
        }

        override fun stop(token: Long) {
            val ringtone = synchronized(bridgeLock) {
                ringtones.remove(token)
            } ?: return
            if (ringtone.isPlaying) {
                ringtone.stop()
            }
        }

        override fun isPlaying(token: Long): Boolean {
            val ringtone = synchronized(bridgeLock) { ringtones[token] } ?: return false
            return ringtone.isPlaying
        }

        private fun createRingtone(): Ringtone? {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return null
            val ringtone = RingtoneManager.getRingtone(appContext, uri) ?: return null
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = true
            }
            return ringtone
        }
    }

    companion object {
        internal const val DEFAULT_REPLAY_POLL_INTERVAL_MS: Long = 400L
    }
}
