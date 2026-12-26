package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.net.toUri
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Host-owned controller for on-demand notification tone previews in Sound settings.
 *
 * Enforces [SystemAudioPolicyGate] (OS Silent, Vibrate, DND, and call/communication modes),
 * suppresses playback during active voice calls or incoming call ringing, coordinates transient
 * preview audio focus via [AppAudioFocusCoordinator], and stops cleanly when paused, backgrounded,
 * launching the system ringtone picker, or preempted by voice/ringtone focus.
 */
class NotificationTonePreviewController internal constructor(
    private val scope: CoroutineScope,
    private val policyGate: SystemAudioPolicyGate,
    private val audioFocusCoordinator: AppAudioFocusCoordinator,
    private val isAppInForeground: () -> Boolean,
    private val isVoiceOrRingingActive: () -> Boolean,
    private val bridge: TonePreviewPlayerBridge,
    private val pollIntervalMs: Long = DEFAULT_COMPLETION_POLL_INTERVAL_MS,
    private val maxPreviewDurationMs: Long = DEFAULT_MAX_PREVIEW_DURATION_MS,
    private val ioDispatcher: CoroutineContext = EmptyCoroutineContext,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        policyGate: SystemAudioPolicyGate,
        audioFocusCoordinator: AppAudioFocusCoordinator,
        isAppInForeground: () -> Boolean,
        isVoiceOrRingingActive: () -> Boolean,
    ) : this(
        scope = scope,
        policyGate = policyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = isAppInForeground,
        isVoiceOrRingingActive = isVoiceOrRingingActive,
        bridge = AndroidTonePreviewPlayerBridge(context.applicationContext),
        ioDispatcher = Dispatchers.IO,
    )

    private val lock = Any()
    private val audioWorkQueue = SerializedAudioWorkQueue(
        scope = scope,
        dispatcher = ioDispatcher,
        runUndispatchedWhenEmpty = ioDispatcher === EmptyCoroutineContext,
    )
    private var previewGeneration: Long = 0L
    private var activeFocusOwner: Any? = null
    private var activePlaybackToken: Long? = null
    private var completionJob: Job? = null
    private var deferredPreviewJob: Job? = null
    private var focusAcquired: Boolean = false

    private val _isPreviewing = MutableStateFlow(false)

    /** True while a notification tone preview is actively playing. */
    val isPreviewing: StateFlow<Boolean> = _isPreviewing.asStateFlow()

    /**
     * Stops any active preview, validates foreground, voice/ringing, and OS policy gates, acquires
     * transient tone preview focus from [AppAudioFocusCoordinator], and plays [uriString] (falling
     * back to the default notification tone if null or unresolvable).
     */
    fun preview(
        uriString: String?,
        ringtoneType: Int = RingtoneManager.TYPE_NOTIFICATION,
    ): Boolean {
        stop()

        if (Prefs.isSilentNotificationTone(uriString)) return false
        if (!isAppInForeground()) return false
        if (isVoiceOrRingingActive()) return false
        if (!policyGate.allowsTonePreview()) {
            if (
                !policyGate.policyState.value.isCacheWarm &&
                !audioFocusCoordinator.isVoiceFocusActive &&
                !audioFocusCoordinator.isRingtoneFocusActive
            ) {
                return deferPreviewWhilePolicyCold(uriString, ringtoneType)
            }
            return false
        }
        return startPreviewNow(uriString, ringtoneType)
    }

    private fun deferPreviewWhilePolicyCold(
        uriString: String?,
        ringtoneType: Int,
    ): Boolean {
        val startFocusRev = audioFocusCoordinator.voiceOrRingtoneFocusRevision.value
        val gen = synchronized(lock) {
            ++previewGeneration
        }
        val job = scope.launch {
            val shouldReplay = withTimeoutOrNull(DEFAULT_COLD_START_REPLAY_WINDOW_MS) {
                combine(
                    policyGate.policyState,
                    audioFocusCoordinator.voiceOrRingtoneFocusRevision,
                ) { policy, focusRev ->
                    policy.isCacheWarm to focusRev
                }.first { (warm, focusRev) ->
                    focusRev != startFocusRev || warm
                }.let { (warm, focusRev) ->
                    warm && focusRev == startFocusRev
                }
            } ?: false
            if (!shouldReplay) {
                synchronized(lock) {
                    if (previewGeneration == gen) {
                        deferredPreviewJob = null
                    }
                }
                return@launch
            }
            val stillCurrent = synchronized(lock) {
                if (previewGeneration == gen) {
                    deferredPreviewJob = null
                    true
                } else {
                    false
                }
            }
            if (!stillCurrent) return@launch
            if (Prefs.isSilentNotificationTone(uriString)) return@launch
            if (!isAppInForeground()) return@launch
            if (isVoiceOrRingingActive()) return@launch
            if (audioFocusCoordinator.isVoiceFocusActive || audioFocusCoordinator.isRingtoneFocusActive) return@launch
            if (!policyGate.allowsTonePreview()) return@launch
            val _ = startPreviewNow(uriString, ringtoneType)
        }
        val cancelImmediately = synchronized(lock) {
            if (previewGeneration != gen) {
                true
            } else {
                deferredPreviewJob = job
                false
            }
        }
        if (cancelImmediately) {
            job.cancel()
            return false
        }
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (deferredPreviewJob === job) {
                    deferredPreviewJob = null
                }
            }
        }
        return true
    }

    private fun startPreviewNow(
        uriString: String?,
        ringtoneType: Int,
    ): Boolean {
        val attemptFocusOwner = Any()
        val gen = synchronized(lock) {
            val nextGen = ++previewGeneration
            activeFocusOwner = attemptFocusOwner
            activePlaybackToken = nextGen
            focusAcquired = false
            _isPreviewing.value = true
            nextGen
        }

        val startMode = if (ioDispatcher === EmptyCoroutineContext) {
            CoroutineStart.UNDISPATCHED
        } else {
            CoroutineStart.DEFAULT
        }
        audioWorkQueue.enqueue {
            if (synchronized(lock) { previewGeneration != gen }) return@enqueue

            val focusResult = audioFocusCoordinator.requestTonePreviewFocus(
                owner = attemptFocusOwner,
                onAudioBecomingNoisy = { stopIfGeneration(gen, externalLoss = false) },
            ) { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> stopIfGeneration(gen, externalLoss = true)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stopIfGeneration(gen, externalLoss = false, transientExternalLoss = true)
                }
            }
            if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                synchronized(lock) {
                    if (previewGeneration == gen) {
                        activeFocusOwner = null
                        activePlaybackToken = null
                        focusAcquired = false
                        _isPreviewing.value = false
                    }
                }
                return@enqueue
            }

            val stillCurrentAfterFocus = synchronized(lock) {
                if (previewGeneration == gen) {
                    focusAcquired = true
                    true
                } else {
                    false
                }
            }
            if (!stillCurrentAfterFocus) {
                audioFocusCoordinator.abandonTonePreviewFocus(attemptFocusOwner)
                return@enqueue
            }

            val didStart = runCatching { bridge.play(gen, uriString, ringtoneType) }.getOrDefault(false)
            val stillCurrentAfterPlay = synchronized(lock) {
                if (didStart && previewGeneration == gen) {
                    _isPreviewing.value = true
                    true
                } else {
                    if (previewGeneration == gen) {
                        focusAcquired = false
                        activeFocusOwner = null
                        activePlaybackToken = null
                        completionJob = null
                        _isPreviewing.value = false
                    }
                    false
                }
            }
            if (!stillCurrentAfterPlay) {
                audioFocusCoordinator.abandonTonePreviewFocus(attemptFocusOwner)
                if (didStart) {
                    val _ = runCatching { bridge.stop(gen) }
                }
                return@enqueue
            }

            val job = scope.launch(context = ioDispatcher, start = startMode) {
                var elapsedMs = 0L
                while (isActive && elapsedMs < maxPreviewDurationMs) {
                    delay(pollIntervalMs)
                    elapsedMs += pollIntervalMs
                    val active = synchronized(lock) {
                        previewGeneration == gen && _isPreviewing.value
                    }
                    if (!active) return@launch
                    val playing = try {
                        bridge.isPlaying(gen)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (!playing) {
                        stopIfGeneration(gen)
                        return@launch
                    }
                }
                stopIfGeneration(gen)
            }

            val stillCurrentForPoll = synchronized(lock) {
                if (previewGeneration == gen && activePlaybackToken == gen) {
                    completionJob = job
                    true
                } else {
                    false
                }
            }
            if (!stillCurrentForPoll) {
                job.cancel()
            }
        }

        return synchronized(lock) {
            previewGeneration == gen && activePlaybackToken == gen && _isPreviewing.value
        }
    }

    /**
     * Immediately stops active preview playback and releases tone preview focus when Android OS
     * audio policy transitions to a blocked state (Silent, Vibrate, DND, or non-normal call mode).
     */
    fun onSystemAudioPolicyChanged() {
        if (!policyGate.policyState.value.isCacheWarm) {
            stopInternal(
                expectedGen = null,
                externalLoss = false,
                transientExternalLoss = false,
                cancelDeferred = false,
            )
            return
        }
        if (!policyGate.allowsTonePreview(refreshIfCold = false)) {
            stop()
        }
    }

    /** Stops any active preview playback and releases tone preview focus immediately. Idempotent. */
    fun stop() {
        stopInternal(
            expectedGen = null,
            externalLoss = false,
            transientExternalLoss = false,
            cancelDeferred = true,
        )
    }

    /** Releases active playback and focus on host shutdown. */
    fun release() = stop()

    private fun stopIfGeneration(
        gen: Long,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
    ) {
        stopInternal(
            expectedGen = gen,
            externalLoss = externalLoss,
            transientExternalLoss = transientExternalLoss,
            cancelDeferred = true,
        )
    }

    private fun stopInternal(
        expectedGen: Long?,
        externalLoss: Boolean,
        transientExternalLoss: Boolean,
        cancelDeferred: Boolean = true,
    ) {
        val jobToCancel: Job?
        val deferredToCancel: Job?
        val tokenToStop: Long?
        val ownerToAbandon: Any?
        synchronized(lock) {
            if (expectedGen != null && previewGeneration != expectedGen) return
            val active = _isPreviewing.value || focusAcquired || completionJob != null || activePlaybackToken != null
            tokenToStop = if (active) activePlaybackToken else null
            ownerToAbandon = if (focusAcquired) activeFocusOwner else null
            jobToCancel = completionJob
            completionJob = null
            activeFocusOwner = null
            activePlaybackToken = null
            focusAcquired = false
            if (cancelDeferred) {
                deferredToCancel = deferredPreviewJob
                deferredPreviewJob = null
                previewGeneration++
            } else {
                deferredToCancel = null
                if (active) {
                    previewGeneration++
                }
            }
            _isPreviewing.value = false
        }
        deferredToCancel?.cancel()
        jobToCancel?.cancel()
        if (tokenToStop != null || ownerToAbandon != null) {
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                if (tokenToStop != null) {
                    val _ = runCatching { bridge.stop(tokenToStop) }
                }
                if (ownerToAbandon != null) {
                    audioFocusCoordinator.abandonTonePreviewFocus(
                        owner = ownerToAbandon,
                        externalLoss = externalLoss,
                        transientExternalLoss = transientExternalLoss,
                    )
                }
            }
        }
    }

    internal interface TonePreviewPlayerBridge {
        fun play(
            token: Long,
            uriString: String?,
        ): Boolean
        fun play(
            token: Long,
            uriString: String?,
            ringtoneType: Int,
        ): Boolean = play(token, uriString)
        fun stop(token: Long)
        fun isPlaying(token: Long): Boolean
    }

    private class AndroidTonePreviewPlayerBridge(
        appContext: Context,
    ) : TonePreviewPlayerBridge {
        private val player = ManagedAndroidRingtonePlayer(appContext)

        override fun play(
            token: Long,
            uriString: String?,
        ): Boolean = play(token, uriString, RingtoneManager.TYPE_NOTIFICATION)

        override fun play(
            token: Long,
            uriString: String?,
            ringtoneType: Int,
        ): Boolean = player.play(
            token = token,
            uriString = uriString,
            ringtoneType = ringtoneType,
            looping = false,
            reuseExistingToken = false,
        )

        override fun stop(token: Long) = player.stop(token)

        override fun isPlaying(token: Long): Boolean = player.isPlaying(token)
    }

    companion object {
        internal const val DEFAULT_COMPLETION_POLL_INTERVAL_MS: Long = 200L
        internal const val DEFAULT_MAX_PREVIEW_DURATION_MS: Long = 10_000L
        internal const val DEFAULT_COLD_START_REPLAY_WINDOW_MS: Long = 350L
    }
}

/**
 * Shared synchronized Android [Ringtone] lifecycle helper for tone previews and incoming call
 * ringtones. Tracks active playback tokens, guards creation/play races with a bounded canceled
 * token set, rolls back active entries on `play()` failures, and always invokes `Ringtone.stop()`
 * outside [bridgeLock].
 */
internal class ManagedAndroidRingtonePlayer internal constructor(
    private val ringtoneFactory: (uriString: String?, ringtoneType: Int, looping: Boolean) -> RingtoneHandle?,
) {
    constructor(appContext: Context) : this(
        ringtoneFactory = { uriString, ringtoneType, looping ->
            createAndroidRingtoneHandle(
                appContext = appContext.applicationContext,
                uriString = uriString,
                ringtoneType = ringtoneType,
                looping = looping,
            )
        },
    )

    internal interface RingtoneHandle {
        val isPlaying: Boolean
        fun play()
        fun stop()
    }

    private class AndroidRingtoneHandle(
        private val ringtone: Ringtone,
    ) : RingtoneHandle {
        override val isPlaying: Boolean
            get() = ringtone.isPlaying

        override fun play() {
            ringtone.play()
        }

        override fun stop() {
            ringtone.stop()
        }
    }

    private val bridgeLock = Any()
    private val ringtones = LinkedHashMap<Long, RingtoneHandle>()
    private val canceledTokens = LinkedHashSet<Long>()

    fun play(
        token: Long,
        uriString: String?,
        ringtoneType: Int,
        looping: Boolean,
        reuseExistingToken: Boolean,
    ): Boolean {
        val canceledBeforeCreate = synchronized(bridgeLock) {
            canceledTokens.remove(token)
        }
        if (canceledBeforeCreate) return false

        val existing = if (reuseExistingToken) {
            synchronized(bridgeLock) { ringtones[token] }
        } else {
            null
        }
        val ringtone = if (existing != null) {
            existing
        } else {
            if (Prefs.isSilentNotificationTone(uriString)) return false
            val created = ringtoneFactory(uriString, ringtoneType, looping) ?: return false
            val canceledDuringCreate = synchronized(bridgeLock) {
                if (canceledTokens.remove(token)) {
                    true
                } else {
                    val _ = ringtones.put(token, created)
                    false
                }
            }
            if (canceledDuringCreate) {
                val _ = runCatching { created.stop() }
                return false
            }
            created
        }

        val shouldCallPlay = !(reuseExistingToken && ringtone.isPlaying)
        if (shouldCallPlay) {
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

        val removedDuringPlay = synchronized(bridgeLock) { ringtones[token] !== ringtone }
        if (removedDuringPlay) {
            val _ = runCatching { ringtone.stop() }
            return false
        }
        return true
    }

    fun stop(token: Long) {
        val ringtone = synchronized(bridgeLock) {
            val existing = ringtones.remove(token)
            if (existing == null) {
                val _ = canceledTokens.add(token)
                while (canceledTokens.size > MAX_CANCELED_TOKENS) {
                    val oldest = canceledTokens.iterator().next()
                    val _ = canceledTokens.remove(oldest)
                }
            }
            existing
        } ?: return
        if (ringtone.isPlaying) {
            ringtone.stop()
        }
    }

    fun isPlaying(token: Long): Boolean {
        val ringtone = synchronized(bridgeLock) { ringtones[token] } ?: return false
        return ringtone.isPlaying
    }

    internal companion object {
        internal const val MAX_CANCELED_TOKENS: Int = 32

        internal fun createAndroidRingtoneHandle(
            appContext: Context,
            uriString: String?,
            ringtoneType: Int,
            looping: Boolean,
            ringtoneLookup: (Context, Uri) -> Ringtone? = { context, uri -> RingtoneManager.getRingtone(context, uri) },
        ): RingtoneHandle? {
            if (Prefs.isSilentNotificationTone(uriString)) return null
            val defaultUri = runCatching {
                RingtoneManager.getDefaultUri(ringtoneType)
            }.getOrNull() ?: runCatching {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }.getOrNull()
            val requestedUri = Prefs.normalizeNotificationToneUri(uriString)
                ?.let { raw -> runCatching { raw.toUri() }.getOrNull() }
                ?.takeIf { uri -> NotificationToneUriValidator.isReadable(appContext, uri) }
            val ringtone = runCatching {
                requestedUri?.let { ringtoneLookup(appContext, it) }
            }.getOrNull() ?: runCatching {
                defaultUri?.let { ringtoneLookup(appContext, it) }
            }.getOrNull() ?: return null

            val usage = if (ringtoneType == RingtoneManager.TYPE_RINGTONE) {
                AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            } else {
                AudioAttributes.USAGE_NOTIFICATION
            }
            ringtone.audioAttributes = AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (looping) {
                ringtone.isLooping = true
            }
            return AndroidRingtoneHandle(ringtone)
        }
    }
}
