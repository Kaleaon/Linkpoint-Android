package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.uiPackAudioThemeEnabled
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveUiAudioProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.EnumMap
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin procedural local UI & viewer feedback sound engine.
 *
 * Synthesizes each [UiSoundEffect] and pack-aware [UiInteractionSound] once at unit gain into a
 * 44.1 kHz 16-bit mono WAV cached in an app-private directory, loads it into a dedicated UI-only
 * [SoundPool], and plays cues non-blockingly with per-effect cooldown/rate throttling, a concurrent
 * stream cap, dynamic [AudioSettings.effectiveCategoryVolume] / [AudioSettings.effectiveUiVolume] /
 * [AudioSettings.effectiveUiInteractionVolume] scaling (independent of world master mute), and
 * [UiAudioPolicyCoordinator] gating for foreground state, voice/call suppression, OS ringer/DND
 * preferences, and transient audio focus.
 */
class LocalUiSounds constructor(
    internal val scope: CoroutineScope,
    internal val settings: StateFlow<AudioSettings>,
    internal val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "linkpoint_ui_sounds"),
    internal val policyCoordinator: UiAudioPolicyCoordinator? = null,
    private val poolFactory: () -> UiSoundPoolHandle = ::createAndroidUiSoundPool,
    internal val clockMs: () -> Long = SystemClock::elapsedRealtime,
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    internal val synthesizer: (UiSoundEffect) -> ShortArray = ::synthesize,
    private val interactionSink: ((ShortArray, Float) -> Unit)? = null,
    private val eventSink: ((UiSoundEffect, Float) -> Unit)? = null,
    private val notificationToneProvider: (BackgroundNotificationChannel) -> String? = { null },
    internal val customTonePlayerFactory: (() -> UiCustomTonePlayer)? = null,
    private val soundAssetPlayer: UiSoundAssetPlayer? = null,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        settings: StateFlow<AudioSettings>,
        cacheDir: File = File(context.cacheDir, "ui_sounds"),
        isAppInForeground: () -> Boolean,
        isVoiceActive: () -> Boolean,
        policyGate: SystemAudioPolicyGate = SystemAudioPolicyGate(context),
        audioFocusCoordinator: AppAudioFocusCoordinator = AppAudioFocusCoordinator(context),
        notificationToneProvider: (BackgroundNotificationChannel) -> String? = { null },
        soundFetcher: SoundFetcher? = null,
        stagedSoundDirProvider: (() -> File)? = null,
    ) : this(
        scope = scope,
        settings = settings,
        cacheDir = cacheDir,
        policyCoordinator = UiAudioPolicyCoordinator(
            context = context,
            isAppInForeground = isAppInForeground,
            isVoiceActive = isVoiceActive,
            policyGate = policyGate,
            audioFocusCoordinator = audioFocusCoordinator,
        ),
        poolFactory = ::createAndroidUiSoundPool,
        clockMs = SystemClock::elapsedRealtime,
        ioDispatcher = Dispatchers.IO,
        synthesizer = ::synthesize,
        notificationToneProvider = notificationToneProvider,
        customTonePlayerFactory = { AndroidUiCustomTonePlayer(context.applicationContext) },
        soundAssetPlayer = soundFetcher?.let { fetcher ->
            AndroidUiSoundAssetPlayer(
                scope = scope,
                sounds = fetcher,
                stagedDirProvider = stagedSoundDirProvider ?: { File(cacheDir, "sl_assets") },
            )
        },
    )

    internal data class ActiveStream(
        val streamId: Int,
        val endTimeMs: Long,
        val bypassDnd: Boolean = false,
        val isInteraction: Boolean = false,
    )

    internal class InFlightToken(
        val bypassDnd: Boolean,
        val isInteraction: Boolean = false,
        var active: Boolean = true,
    )

    internal sealed interface AlertSlotReservation {
        data object Denied : AlertSlotReservation
        data class Reserved(val evictedStreamId: Int? = null) : AlertSlotReservation
    }

    internal data class PlayDispatch(
        val pool: UiSoundPoolHandle,
        val effect: UiSoundEffect,
        val cooldownBucket: UiSoundCooldownBucket,
        val sampleId: Int,
        val volume: Float,
        val userInitiated: Boolean,
        val bypassDnd: Boolean,
        val nowMs: Long,
        val previousLastPlayedMs: Long?,
        val backgroundGeneration: Long,
        val nonBypassGeneration: Long,
        val inFlightToken: InFlightToken,
        val evictedStreamId: Int? = null,
    )

    internal data class PendingEffectPlay(
        val userInitiated: Boolean,
        val cooldownBucket: UiSoundCooldownBucket,
        val bypassDnd: Boolean = false,
    )

    internal data class CueCacheKey(
        val profile: UiAudioProfile,
        val sound: UiInteractionSound,
    )

    private sealed interface DeferredColdStartCue {
        data class Effect(
            val effect: UiSoundEffect,
            val userInitiated: Boolean,
            val channel: BackgroundNotificationChannel?,
            val cooldownBucket: UiSoundCooldownBucket,
            val bypassDnd: Boolean,
        ) : DeferredColdStartCue

        data class Interaction(
            val sound: UiInteractionSound,
            val navChrome: NavChrome,
            val userInitiated: Boolean,
        ) : DeferredColdStartCue
    }

    internal data class DeferredReplay(val token: Long, val deadlineMs: Long)

    internal data class InteractionPlayDispatch(
        val pool: UiSoundPoolHandle,
        val key: CueCacheKey,
        val sampleId: Int,
        val volume: Float,
        val userInitiated: Boolean,
        val nowMs: Long,
        val backgroundGeneration: Long,
        val nonBypassGeneration: Long,
        val inFlightToken: InFlightToken,
    )

    internal class FocusReleaseEntry(
        val job: Job,
        val lease: UiAudioPolicyCoordinator.FocusLease,
        val bypassDnd: Boolean,
    )

    internal class CustomToneLoad(
        val job: Job,
        val bypassDnd: Boolean,
    )

    internal class ActiveCustomTone(
        val id: Long,
        val player: UiCustomTonePlayer,
        val lease: UiAudioPolicyCoordinator.FocusLease?,
        val bypassDnd: Boolean = false,
        var timeoutJob: Job? = null,
        val cleanedUp: AtomicBoolean = AtomicBoolean(false),
    )

    internal val lock = Any()
    internal val audioWorkQueue = SerializedAudioWorkQueue(
        scope = scope,
        dispatcher = ioDispatcher,
    )
    internal var pool: UiSoundPoolHandle? = null
    internal var released = false
    internal var inFlightPlays = 0
    internal var backgroundGeneration = 0L
    internal var nonBypassGeneration = 0L
    internal var activeInteractionProfile: UiAudioProfile? = null
    internal var customToneSeq = 0L
    internal var activeCustomTone: ActiveCustomTone? = null
    internal var customToneLoad: CustomToneLoad? = null
    private var deferredColdStartCue: DeferredColdStartCue? = null
    private var deferredColdStartToken: Long = 0L
    private var deferredColdStartJob: Job? = null

    internal val sampleIds = EnumMap<UiSoundEffect, Int>(UiSoundEffect::class.java)
    internal val sampleToEffect = HashMap<Int, UiSoundEffect>()
    internal val interactionSampleIds = HashMap<CueCacheKey, Int>()
    internal val sampleToInteraction = HashMap<Int, CueCacheKey>()
    internal val readySamples = HashSet<Int>()
    internal val failedLoadSamples = HashSet<Int>()
    internal val pendingUnloadSamples = HashSet<Int>()
    internal val loadingEffects = EnumSet.noneOf(UiSoundEffect::class.java)
    internal val pendingEffects = EnumMap<UiSoundEffect, PendingEffectPlay>(UiSoundEffect::class.java)
    internal val loadingInteractions = HashSet<CueCacheKey>()
    internal val pendingInteractions = HashMap<CueCacheKey, Boolean>()
    internal val lastPlayedMs = EnumMap<UiSoundCooldownBucket, Long>(UiSoundCooldownBucket::class.java)
    internal val activeStreams = ArrayList<ActiveStream>(MAX_UI_STREAMS)

    // Reserved for eviction but still playing natively until the serialized worker stops them.
    internal val pendingInteractionStops = LinkedHashSet<Int>()
    internal val inFlightTokens = ArrayList<InFlightToken>(MAX_UI_STREAMS)
    internal val focusReleaseJobs = HashSet<FocusReleaseEntry>()
    internal val cueCache = ConcurrentHashMap<CueCacheKey, ShortArray>()
    private val rateLimiter = UiInteractionRateLimiter()
    internal val cacheIoLock = Any()

    @Volatile
    internal var cachePruned = false

    private val focusPreemptionStopHandler: () -> Unit = {
        stopInternal(invalidatePolicyCache = false, abandonFocus = false)
    }

    init {
        policyCoordinator?.registerStopCallback(focusPreemptionStopHandler)
    }

    fun play(
        effect: UiSoundEffect,
        userInitiated: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        bypassDnd: Boolean = false,
    ): Boolean = playInternal(effect, userInitiated, channel, cooldownBucket, bypassDnd, replay = null)

    private fun playInternal(
        effect: UiSoundEffect,
        userInitiated: Boolean,
        channel: BackgroundNotificationChannel?,
        cooldownBucket: UiSoundCooldownBucket,
        bypassDnd: Boolean,
        replay: DeferredReplay?,
    ): Boolean {
        val effectiveChannel = channel ?: notificationChannelFor(effect)
        val rawTone = effectiveChannel?.let { notificationToneProvider(it) }
        val effectiveState = UiSoundRowEffectiveState.resolve(
            effect = effect,
            settings = settings.value,
            notificationToneUri = rawTone,
        )
        if (effectiveState.isSuppressedBySilentChannelTone) return false
        val normalizedTone = effectiveState.normalizedNotificationToneUri

        val vol = resolveEffectVolume(effect, userInitiated)
        if (!isAllowedByPolicy(effect, vol, userInitiated, bypassDnd = bypassDnd)) {
            val coordinator = policyCoordinator
            if (replay == null && coordinator != null && coordinator.canDeferWhilePolicyCold(vol)) {
                return scheduleDeferredColdStartCue(
                    DeferredColdStartCue.Effect(
                        effect = effect,
                        userInitiated = userInitiated,
                        channel = channel,
                        cooldownBucket = cooldownBucket,
                        bypassDnd = bypassDnd,
                    ),
                )
            }
            return false
        }
        if (replay == null) cancelDeferredColdStartCue()
        val sink = eventSink
        if (sink != null) {
            val nowMs = clockMs()
            if (synchronized(lock) { !canAdmitReplayLocked(replay, nowMs) }) return false
            sink(effect, vol)
            return true
        }

        val customUuid = effectiveState.customSoundUuid
        if (customUuid != null && soundAssetPlayer != null) {
            if (dispatchSlSoundAsset(customUuid, effect, normalizedTone, cooldownBucket, vol, userInitiated, bypassDnd, replay)) {
                return true
            }
        }
        return playFallbackToneOrProcedural(effect, normalizedTone, cooldownBucket, vol, userInitiated, bypassDnd, replay)
    }

    private fun playFallbackToneOrProcedural(
        effect: UiSoundEffect,
        normalizedTone: String?,
        cooldownBucket: UiSoundCooldownBucket,
        vol: Float,
        userInitiated: Boolean,
        bypassDnd: Boolean,
        replay: DeferredReplay?,
        bypassCooldown: Boolean = false,
    ): Boolean {
        if (Prefs.isSilentNotificationTone(normalizedTone)) return false
        if (normalizedTone != null && customTonePlayerFactory != null) {
            return dispatchCustomTone(normalizedTone, effect, cooldownBucket, vol, userInitiated, bypassDnd, replay)
        }
        return playProcedural(effect, cooldownBucket, vol, userInitiated, bypassCooldown, bypassDnd, replay)
    }

    private fun dispatchSlSoundAsset(
        soundId: java.util.UUID,
        effect: UiSoundEffect,
        normalizedTone: String?,
        cooldownBucket: UiSoundCooldownBucket,
        volume: Float,
        userInitiated: Boolean,
        bypassDnd: Boolean,
        replay: DeferredReplay?,
    ): Boolean {
        val player = soundAssetPlayer ?: return false
        val nowMs = clockMs()
        val prevLast = synchronized(lock) {
            if (!canAdmitReplayLocked(replay, nowMs)) return false
            val prev = lastPlayedMs[cooldownBucket]
            if (prev != null && nowMs - prev < cooldownMsFor(effect)) return false
            lastPlayedMs[cooldownBucket] = nowMs
            prev
        }
        return player.tryPlayWithFocus(
            soundId = soundId,
            effect = effect,
            volume = volume,
            userInitiated = userInitiated,
            bypassDnd = bypassDnd,
            policyCoordinator = policyCoordinator,
            onFallback = {
                synchronized(lock) { val _ = lastPlayedMs.remove(cooldownBucket) }
                val _ = playFallbackToneOrProcedural(effect, normalizedTone, cooldownBucket, volume, userInitiated, bypassDnd, replay = null, bypassCooldown = true)
            },
            onDeniedOrNotStarted = { synchronized(lock) { rollbackCooldownLocked(cooldownBucket, nowMs, prevLast) } },
        )
    }

    /** Preloads configured custom Second Life UI sound UUIDs into disk and memory caches off-thread. */
    fun preloadConfiguredSounds(cfg: AudioSettings = settings.value) {
        soundAssetPlayer?.preload(cfg.customUiSoundUuids.values)
    }

    internal fun playProcedural(
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        volume: Float,
        userInitiated: Boolean,
        bypassCooldown: Boolean,
        bypassDnd: Boolean = false,
        replay: DeferredReplay? = null,
    ): Boolean {
        val nowMs = clockMs()
        var playDispatch: PlayDispatch? = null
        var shouldStage = false

        synchronized(lock) {
            if (!canAdmitReplayLocked(replay, nowMs)) return false
            if (!bypassCooldown) {
                val prev = lastPlayedMs[cooldownBucket]
                if (prev != null && nowMs - prev < cooldownMsFor(effect)) return false
            }

            pruneExpiredStreamsLocked(nowMs)
            val existingSample = sampleIds[effect]
            val activePool = pool
            if (existingSample != null && existingSample in readySamples && activePool != null) {
                val reservation = reserveAlertStreamSlotLocked() as? AlertSlotReservation.Reserved
                    ?: return false
                val prevLastPlayedMs = lastPlayedMs[cooldownBucket]
                lastPlayedMs[cooldownBucket] = nowMs
                val token = registerInFlightTokenLocked(bypassDnd = bypassDnd)
                playDispatch = PlayDispatch(
                    pool = activePool,
                    effect = effect,
                    cooldownBucket = cooldownBucket,
                    sampleId = existingSample,
                    volume = volume,
                    userInitiated = userInitiated,
                    bypassDnd = bypassDnd,
                    nowMs = nowMs,
                    previousLastPlayedMs = prevLastPlayedMs,
                    backgroundGeneration = backgroundGeneration,
                    nonBypassGeneration = nonBypassGeneration,
                    inFlightToken = token,
                    evictedStreamId = reservation.evictedStreamId,
                )
            } else {
                val prevPending = pendingEffects[effect]
                pendingEffects[effect] = PendingEffectPlay(
                    userInitiated = (prevPending?.userInitiated == true) || userInitiated,
                    cooldownBucket = cooldownBucket,
                    bypassDnd = (prevPending?.bypassDnd == true) || bypassDnd,
                )
                if (existingSample == null && loadingEffects.add(effect)) {
                    shouldStage = true
                }
            }
        }

        val dispatch = playDispatch
        if (dispatch != null) {
            enqueueEvictionCleanup(dispatch)
            audioWorkQueue.enqueue {
                val _ = executePlayUnlocked(dispatch)
            }
            return true
        }
        if (shouldStage) {
            stageAndLoadAsync(effect)
        }
        return true
    }

    /**
     * Auditions a cue from Sound settings using [AudioSettings.effectiveUiVolume] so residents can
     * preview a chime even while its category is temporarily muted.
     */
    fun playPreview(effect: UiSoundEffect) {
        val _ = play(effect, userInitiated = true)
    }

    internal fun resolveEffectVolume(
        effect: UiSoundEffect,
        userInitiated: Boolean,
    ): Float = if (userInitiated) {
        settings.value.effectiveUiVolume
    } else {
        settings.value.effectiveEffectVolume(effect)
    }

    /**
     * Dispatches a cached, pack-aware UI interaction or layout transition cue respecting
     * [AudioSettings.effectiveUiInteractionVolume], [AudioSettings.uiPackAudioThemeEnabled],
     * [UiAudioPolicyCoordinator] gates, and rate-limiting.
     */
    fun playInteraction(
        sound: UiInteractionSound,
        navChrome: NavChrome,
        userInitiated: Boolean = false,
    ) {
        playInteractionInternal(
            sound = sound,
            navChrome = navChrome,
            userInitiated = userInitiated,
            checkRateLimiter = true,
        )
    }

    private fun playInteractionInternal(
        sound: UiInteractionSound,
        navChrome: NavChrome,
        userInitiated: Boolean,
        checkRateLimiter: Boolean,
        replay: DeferredReplay? = null,
    ) {
        val cfg = settings.value
        val vol = cfg.effectiveUiInteractionVolume
        if (vol <= MIN_AUDIBLE_VOLUME) return
        val nowMs = clockMs()
        if (checkRateLimiter && !rateLimiter.shouldEmit(sound, nowMs)) return
        if (!isInteractionAllowedByPolicy(vol, userInitiated)) {
            val coordinator = policyCoordinator
            if (replay == null && coordinator != null && coordinator.canDeferWhilePolicyCold(vol)) {
                val _ = scheduleDeferredColdStartCue(
                    DeferredColdStartCue.Interaction(
                        sound = sound,
                        navChrome = navChrome,
                        userInitiated = userInitiated,
                    ),
                )
            }
            return
        }
        if (replay == null) cancelDeferredColdStartCue()
        val profile = resolveUiAudioProfile(navChrome, cfg.uiPackAudioThemeEnabled)
        val sink = interactionSink
        if (sink != null) {
            val pcm = getOrSynthesizeInteractionPcm(sound, profile)
            val admissionMs = clockMs()
            if (synchronized(lock) { !canAdmitReplayLocked(replay, admissionMs) }) return
            sink(pcm, vol)
            return
        }

        val key = CueCacheKey(profile, sound)
        var playDispatch: InteractionPlayDispatch? = null
        var shouldStage = false
        var poolForUnload: UiSoundPoolHandle? = null
        var samplesToUnload: List<Int> = emptyList()
        val admissionMs = clockMs()
        synchronized(lock) {
            if (!canAdmitReplayLocked(replay, admissionMs)) return
            val prevProfile = activeInteractionProfile
            if (prevProfile != null && prevProfile != profile) {
                poolForUnload = pool
                samplesToUnload = evictInactiveInteractionProfileLocked(profile)
            }
            activeInteractionProfile = profile

            pruneExpiredStreamsLocked(nowMs)
            val existingSample = interactionSampleIds[key]
            val activePool = pool
            if (existingSample != null && existingSample in readySamples && activePool != null) {
                if (!hasInteractionStreamCapacityLocked()) {
                    // Still unload evicted samples outside lock below.
                } else {
                    val token = registerInFlightTokenLocked(bypassDnd = false, isInteraction = true)
                    playDispatch = InteractionPlayDispatch(
                        pool = activePool,
                        key = key,
                        sampleId = existingSample,
                        volume = vol,
                        userInitiated = userInitiated,
                        nowMs = nowMs,
                        backgroundGeneration = backgroundGeneration,
                        nonBypassGeneration = nonBypassGeneration,
                        inFlightToken = token,
                    )
                }
            } else {
                pendingInteractions[key] = (pendingInteractions[key] == true) || userInitiated
                if (existingSample == null && loadingInteractions.add(key)) {
                    shouldStage = true
                }
            }
        }

        if ((poolForUnload != null && samplesToUnload.isNotEmpty()) || playDispatch != null) {
            val unloadPool = poolForUnload
            val unloadIds = samplesToUnload
            val interactionDispatch = playDispatch
            audioWorkQueue.enqueue {
                if (unloadPool != null && unloadIds.isNotEmpty()) {
                    for (sampleId in unloadIds) {
                        val _ = runCatching { unloadPool.unload(sampleId) }
                    }
                }
                interactionDispatch?.let { executeInteractionPlayUnlocked(it) }
            }
        }
        if (shouldStage) {
            stageAndLoadInteractionAsync(key)
        }
    }

    fun getOrSynthesizeInteractionPcm(
        sound: UiInteractionSound,
        profile: UiAudioProfile,
    ): ShortArray = cueCache.computeIfAbsent(CueCacheKey(profile, sound)) {
        synthesizeInteractionPcm(sound, profile)
    }

    fun interactionCueCacheSize(): Int = cueCache.size

    /**
     * Immediately stops active UI chimes and custom tones and releases UI chime focus when
     * Android OS audio policy transitions to a blocked state (Silent, Vibrate, DND, or
     * non-normal call mode), without invalidating cached policy state.
     */
    fun onSystemAudioPolicyChanged() {
        val coordinator = policyCoordinator ?: return
        if (!coordinator.isPolicyCacheWarm) {
            stopInternal(invalidatePolicyCache = false, cancelDeferredColdStart = false)
            return
        }
        if (coordinator.allowsActiveUiChime(bypassDnd = false, refreshIfCold = false)) return
        if (coordinator.allowsActiveUiChime(bypassDnd = true, refreshIfCold = false)) {
            stopNonBypassPlayback()
            return
        }
        stop()
    }

    private fun scheduleDeferredColdStartCue(cue: DeferredColdStartCue): Boolean {
        val coordinator = policyCoordinator ?: return false
        val token: Long
        val previousJob: Job?
        val startFocusRev = coordinator.voiceOrRingtoneFocusRevision.value
        val deadlineMs = clockMs() + DEFAULT_COLD_START_REPLAY_WINDOW_MS
        synchronized(lock) {
            if (released) return false
            previousJob = deferredColdStartJob
            deferredColdStartJob = null
            token = ++deferredColdStartToken
            deferredColdStartCue = cue
        }
        previousJob?.cancel()

        val job = scope.launch {
            val shouldReplay = withTimeoutOrNull(DEFAULT_COLD_START_REPLAY_WINDOW_MS) {
                combine(
                    coordinator.policyState,
                    coordinator.voiceOrRingtoneFocusRevision,
                ) { policy, focusRev ->
                    policy.isCacheWarm to focusRev
                }.first { (warm, focusRev) ->
                    focusRev != startFocusRev || warm
                }.let { (warm, focusRev) ->
                    warm && focusRev == startFocusRev
                }
            } ?: false
            if (!shouldReplay) {
                clearDeferredColdStartCueIfToken(token)
                return@launch
            }
            replayDeferredColdStartCue(DeferredReplay(token, deadlineMs))
        }
        val cancelImmediately = synchronized(lock) {
            if (released || deferredColdStartToken != token) {
                true
            } else {
                deferredColdStartJob = job
                false
            }
        }
        if (cancelImmediately) {
            job.cancel()
            return false
        }
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (deferredColdStartJob === job) {
                    deferredColdStartJob = null
                }
            }
        }
        return true
    }

    // Admission is checked while holding the same lock used by stop, replacement and
    // the actual dispatch machinery.  No policy, provider, or playback IPC is done here.
    internal fun canAdmitReplayLocked(replay: DeferredReplay?, nowMs: Long): Boolean = !released && (
        replay == null ||
            (deferredColdStartToken == replay.token && deferredColdStartCue != null && nowMs <= replay.deadlineMs)
        )

    private fun replayDeferredColdStartCue(replay: DeferredReplay) {
        val nowMs = clockMs()
        val cue = synchronized(lock) {
            if (canAdmitReplayLocked(replay, nowMs)) deferredColdStartCue else null
        }
        try {
            when (cue) {
                is DeferredColdStartCue.Effect -> {
                    val _ = playInternal(
                        effect = cue.effect,
                        userInitiated = cue.userInitiated,
                        channel = cue.channel,
                        cooldownBucket = cue.cooldownBucket,
                        bypassDnd = cue.bypassDnd,
                        replay = replay,
                    )
                }

                is DeferredColdStartCue.Interaction -> {
                    playInteractionInternal(
                        sound = cue.sound,
                        navChrome = cue.navChrome,
                        userInitiated = cue.userInitiated,
                        checkRateLimiter = false,
                        replay = replay,
                    )
                }

                null -> Unit
            }
        } finally {
            // Keep the token and cue live through dispatch admission so stop/newer cues
            // can invalidate them even during the out-of-lock policy/URI lookup.
            clearDeferredColdStartCueIfToken(replay.token)
        }
    }

    private fun clearDeferredColdStartCueIfToken(token: Long) {
        synchronized(lock) {
            if (deferredColdStartToken == token) {
                deferredColdStartCue = null
                deferredColdStartJob = null
            }
        }
    }

    private fun cancelDeferredColdStartCue() {
        val jobToCancel = synchronized(lock) {
            val existingJob = deferredColdStartJob
            if (existingJob != null || deferredColdStartCue != null) {
                deferredColdStartToken++
                deferredColdStartCue = null
                deferredColdStartJob = null
            }
            existingJob
        }
        jobToCancel?.cancel()
    }

    private fun stopNonBypassPlayback() {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val focusReleasesToCancel: List<FocusReleaseEntry>
        val customToneToStop: ActiveCustomTone?
        val customLoadToCancel: Job?
        val deferredJobToCancel: Job?
        synchronized(lock) {
            nonBypassGeneration++
            invalidateInFlightTokensLocked(nonBypassOnly = true)
            activePool = pool
            val currentDeferred = deferredColdStartCue
            val keepDeferred = currentDeferred is DeferredColdStartCue.Effect && currentDeferred.bypassDnd
            if (!keepDeferred && (currentDeferred != null || deferredColdStartJob != null)) {
                deferredColdStartToken++
                deferredColdStartCue = null
                deferredJobToCancel = deferredColdStartJob
                deferredColdStartJob = null
            } else {
                deferredJobToCancel = null
            }

            val stoppedStreams = ArrayList<Int>()
            val streamIterator = activeStreams.iterator()
            while (streamIterator.hasNext()) {
                val stream = streamIterator.next()
                if (!stream.bypassDnd) {
                    val _ = stoppedStreams.add(stream.streamId)
                    streamIterator.remove()
                }
            }
            val _ = stoppedStreams.addAll(pendingInteractionStops)
            pendingInteractionStops.clear()
            streamsToStop = stoppedStreams

            val _ = pendingEffects.values.removeAll { !it.bypassDnd }
            pendingInteractions.clear()

            val removedFocusReleases = ArrayList<FocusReleaseEntry>()
            val focusIterator = focusReleaseJobs.iterator()
            while (focusIterator.hasNext()) {
                val entry = focusIterator.next()
                if (!entry.bypassDnd) {
                    val _ = removedFocusReleases.add(entry)
                    focusIterator.remove()
                }
            }
            focusReleasesToCancel = removedFocusReleases

            val currentTone = activeCustomTone
            if (currentTone != null && !currentTone.bypassDnd) {
                activeCustomTone = null
                customToneToStop = currentTone
            } else {
                customToneToStop = null
            }

            val currentLoad = customToneLoad
            if (currentLoad != null && !currentLoad.bypassDnd) {
                customToneLoad = null
                customLoadToCancel = currentLoad.job
            } else {
                customLoadToCancel = null
            }
        }

        deferredJobToCancel?.cancel()
        customLoadToCancel?.cancel()
        for (entry in focusReleasesToCancel) {
            entry.job.cancel()
        }
        if (customToneToStop != null || focusReleasesToCancel.isNotEmpty() || (activePool != null && streamsToStop.isNotEmpty())) {
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                customToneToStop?.let { tone ->
                    releaseCustomToneUnlocked(tone)
                }
                for (entry in focusReleasesToCancel) {
                    policyCoordinator?.releaseFocusLease(entry.lease)
                }
                if (activePool != null) {
                    for (streamId in streamsToStop) {
                        val _ = runCatching { activePool.stop(streamId) }
                    }
                }
            }
        }
    }

    /**
     * Stops active UI chimes and custom tones, cancels pending loads and focus-release timers,
     * and clears active chime focus leases without invalidating cached OS audio policy state.
     */
    fun stop() {
        stopInternal(invalidatePolicyCache = false)
    }

    /**
     * Notifies the player that [AudioSettings] changed, stopping active UI chimes, custom tones,
     * pending loads, and audio focus leases immediately when UI audio becomes disabled or inaudible.
     */
    fun onSettingsChanged(settings: AudioSettings) {
        val isReleased = synchronized(lock) { released }
        if (isReleased) return
        if (!settings.effectiveUiOn || settings.effectiveUiVolume <= MIN_AUDIBLE_VOLUME) {
            stop()
        }
    }

    /** Wait for already queued audio IPC, including asynchronous focus abandonment. */
    suspend fun awaitQueuedAudioWork() {
        val barrier = CompletableDeferred<Unit>()
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            val _ = barrier.complete(Unit)
        }
        barrier.await()
    }

    /**
     * Stops active UI chimes, cancels pending playbacks and focus-release timers, and abandons
     * transient audio focus immediately when the app transitions to the background.
     */
    fun onAppBackgrounded() {
        stopInternal(invalidatePolicyCache = true)
    }

    private fun stopInternal(
        invalidatePolicyCache: Boolean,
        abandonFocus: Boolean = true,
        cancelDeferredColdStart: Boolean = true,
    ) {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val jobsToCancel: List<Job>
        val customToneToStop: ActiveCustomTone?
        val customLoadToCancel: Job?
        val deferredJobToCancel: Job?
        synchronized(lock) {
            backgroundGeneration++
            customToneSeq++
            invalidateInFlightTokensLocked(nonBypassOnly = false)
            activePool = pool
            streamsToStop = activeStreams.map { it.streamId } + pendingInteractionStops
            activeStreams.clear()
            pendingInteractionStops.clear()
            pendingEffects.clear()
            pendingInteractions.clear()
            jobsToCancel = focusReleaseJobs.map { it.job }
            focusReleaseJobs.clear()
            customToneToStop = activeCustomTone
            activeCustomTone = null
            customLoadToCancel = customToneLoad?.job
            customToneLoad = null
            if (cancelDeferredColdStart) {
                deferredColdStartToken++
                deferredColdStartCue = null
                deferredJobToCancel = deferredColdStartJob
                deferredColdStartJob = null
            } else {
                deferredJobToCancel = null
            }
        }

        deferredJobToCancel?.cancel()
        customLoadToCancel?.cancel()
        soundAssetPlayer?.stop()
        for (job in jobsToCancel) {
            job.cancel()
        }
        val hasPoolStops = activePool != null && streamsToStop.isNotEmpty()
        if (customToneToStop != null || hasPoolStops || abandonFocus) {
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                customToneToStop?.let { tone ->
                    releaseCustomToneUnlocked(tone, releaseLease = abandonFocus)
                }
                if (activePool != null) {
                    for (streamId in streamsToStop) {
                        val _ = runCatching { activePool.stop(streamId) }
                    }
                }
                if (abandonFocus) {
                    if (invalidatePolicyCache) {
                        policyCoordinator?.abandonFocusOnBackground()
                    } else {
                        policyCoordinator?.abandonFocus()
                    }
                }
            }
        }
    }

    /**
     * Stops active UI streams, abandons any held focus, releases the dedicated [SoundPool], and
     * ignores any subsequent [play] or [playInteraction] calls. Safe to call multiple times.
     */
    fun release() {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val jobsToCancel: List<Job>
        val customToneToStop: ActiveCustomTone?
        val customLoadToCancel: Job?
        val deferredJobToCancel: Job?
        synchronized(lock) {
            if (released) return
            released = true
            backgroundGeneration++
            customToneSeq++
            deferredColdStartToken++
            deferredColdStartCue = null
            deferredJobToCancel = deferredColdStartJob
            deferredColdStartJob = null
            invalidateInFlightTokensLocked(nonBypassOnly = false)
            activePool = pool
            pool = null
            streamsToStop = activeStreams.map { it.streamId } + pendingInteractionStops
            activeStreams.clear()
            pendingInteractionStops.clear()
            jobsToCancel = focusReleaseJobs.map { it.job }
            focusReleaseJobs.clear()
            customToneToStop = activeCustomTone
            activeCustomTone = null
            customLoadToCancel = customToneLoad?.job
            customToneLoad = null
            sampleIds.clear()
            sampleToEffect.clear()
            interactionSampleIds.clear()
            sampleToInteraction.clear()
            readySamples.clear()
            failedLoadSamples.clear()
            pendingUnloadSamples.clear()
            loadingEffects.clear()
            pendingEffects.clear()
            loadingInteractions.clear()
            pendingInteractions.clear()
            lastPlayedMs.clear()
            activeInteractionProfile = null
            cueCache.clear()
        }

        deferredJobToCancel?.cancel()
        customLoadToCancel?.cancel()
        for (job in jobsToCancel) {
            job.cancel()
        }
        policyCoordinator?.unregisterStopCallback(focusPreemptionStopHandler)
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            customToneToStop?.let { tone ->
                releaseCustomToneUnlocked(tone)
            }
            if (activePool != null) {
                for (streamId in streamsToStop) {
                    val _ = runCatching { activePool.stop(streamId) }
                }
                val _ = runCatching { activePool.release() }
            }
            policyCoordinator?.abandonFocusOnBackground()
        }
    }

    /** Returns the total bytes currently occupied by cached WAV files in [cacheDir]. */
    fun cachedWavBytesUsed(): Long = cachedWavBytesUsedInternal()

    /**
     * Releases idle [SoundPool] resources and in-memory PCM caches under memory pressure.
     * When [aggressive] is true, also sweeps stale temporary/wrong-version files and idle cached
     * WAV files on [ioDispatcher] so they are re-synthesized cleanly on next playback.
     */
    fun trimMemory(aggressive: Boolean) = trimMemoryInternal(aggressive)

    /**
     * Safely resets cached [SoundPool] references and in-memory PCM caches, then deletes up to
     * [bytesToFree] bytes of cached WAV files (oldest first) from [cacheDir] so future cues
     * re-synthesize cleanly on demand.
     */
    fun reclaimCachedWavs(bytesToFree: Long): PurgeResult = reclaimCachedWavsInternal(bytesToFree)

    fun isAllowedByPolicy(
        effect: UiSoundEffect,
        volume: Float,
        userInitiated: Boolean,
        bypassDnd: Boolean = false,
    ): Boolean = if (policyCoordinator != null) {
        policyCoordinator.canPlay(effect, volume, userInitiated, bypassDnd = bypassDnd)
    } else {
        volume > MIN_AUDIBLE_VOLUME
    }

    fun isInteractionAllowedByPolicy(
        volume: Float,
        userInitiated: Boolean,
    ): Boolean = if (policyCoordinator != null) {
        policyCoordinator.canPlayInteraction(volume, userInitiated)
    } else {
        volume > MIN_AUDIBLE_VOLUME
    }

    internal fun ensurePool(): UiSoundPoolHandle? {
        synchronized(lock) {
            if (released) return null
            pool?.let { return it }
        }

        val created = poolFactory()
        created.setOnLoadCompleteListener { sampleId, status -> onLoadComplete(sampleId, status) }

        var duplicateToRelease: UiSoundPoolHandle? = null
        val chosen: UiSoundPoolHandle?
        synchronized(lock) {
            when {
                released -> {
                    duplicateToRelease = created
                    chosen = null
                }

                pool != null -> {
                    duplicateToRelease = created
                    chosen = pool
                }

                else -> {
                    pool = created
                    chosen = created
                }
            }
        }
        duplicateToRelease?.takeIf { it !== chosen }?.let { unused ->
            val _ = runCatching { unused.release() }
        }
        return chosen
    }

    fun synthesize(effect: UiSoundEffect, volume: Float): ShortArray {
        val gain = (volume * UNIT_BASE_GAIN).coerceIn(0f, 0.7f)
        return LocalUiSoundSynthesizer.synthesizeWithGain(effect, gain)
    }

    internal fun preparePendingPlayLocked(
        activePool: UiSoundPoolHandle,
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        sampleId: Int,
        userInitiated: Boolean,
        bypassDnd: Boolean = false,
    ): PlayDispatch? {
        val vol = resolveEffectVolume(effect, userInitiated)
        if (vol <= MIN_AUDIBLE_VOLUME) return null
        val nowMs = clockMs()
        val prev = lastPlayedMs[cooldownBucket]
        if (prev != null && nowMs - prev < cooldownMsFor(effect)) return null
        pruneExpiredStreamsLocked(nowMs)
        val reservation = reserveAlertStreamSlotLocked() as? AlertSlotReservation.Reserved
            ?: return null
        val prevLastPlayedMs = lastPlayedMs[cooldownBucket]
        lastPlayedMs[cooldownBucket] = nowMs
        val token = registerInFlightTokenLocked(bypassDnd = bypassDnd)
        return PlayDispatch(
            pool = activePool,
            effect = effect,
            cooldownBucket = cooldownBucket,
            sampleId = sampleId,
            volume = vol,
            userInitiated = userInitiated,
            bypassDnd = bypassDnd,
            nowMs = nowMs,
            previousLastPlayedMs = prevLastPlayedMs,
            backgroundGeneration = backgroundGeneration,
            nonBypassGeneration = nonBypassGeneration,
            inFlightToken = token,
            evictedStreamId = reservation.evictedStreamId,
        )
    }

    internal fun preparePendingInteractionPlayLocked(
        activePool: UiSoundPoolHandle,
        key: CueCacheKey,
        sampleId: Int,
        userInitiated: Boolean,
    ): InteractionPlayDispatch? {
        val vol = settings.value.effectiveUiInteractionVolume
        if (vol <= MIN_AUDIBLE_VOLUME) return null
        val nowMs = clockMs()
        pruneExpiredStreamsLocked(nowMs)
        if (!hasInteractionStreamCapacityLocked()) return null
        val token = registerInFlightTokenLocked(bypassDnd = false, isInteraction = true)
        return InteractionPlayDispatch(
            pool = activePool,
            key = key,
            sampleId = sampleId,
            volume = vol,
            userInitiated = userInitiated,
            nowMs = nowMs,
            backgroundGeneration = backgroundGeneration,
            nonBypassGeneration = nonBypassGeneration,
            inFlightToken = token,
        )
    }

    private fun activeInteractionStreamCountLocked(): Int = activeStreams.count { it.isInteraction } + inFlightTokens.count { it.active && it.isInteraction }

    private fun hasInteractionStreamCapacityLocked(): Boolean = activeStreams.size + inFlightPlays < MAX_UI_STREAMS &&
        activeInteractionStreamCountLocked() < MAX_INTERACTION_STREAMS

    private fun reserveAlertStreamSlotLocked(): AlertSlotReservation {
        if (activeStreams.size + inFlightPlays < MAX_UI_STREAMS) {
            return AlertSlotReservation.Reserved()
        }
        val activeInteractionIndex = activeStreams.indexOfFirst { it.isInteraction }
        if (activeInteractionIndex >= 0) {
            val evicted = activeStreams.removeAt(activeInteractionIndex)
            val _ = pendingInteractionStops.add(evicted.streamId)
            return AlertSlotReservation.Reserved(evictedStreamId = evicted.streamId)
        }
        val inFlightInteractionIndex = inFlightTokens.indexOfFirst { it.active && it.isInteraction }
        if (inFlightInteractionIndex >= 0) {
            val token = inFlightTokens.removeAt(inFlightInteractionIndex)
            token.active = false
            inFlightPlays = (inFlightPlays - 1).coerceAtLeast(0)
            return AlertSlotReservation.Reserved()
        }
        return AlertSlotReservation.Denied
    }

    private fun registerInFlightTokenLocked(
        bypassDnd: Boolean,
        isInteraction: Boolean = false,
    ): InFlightToken {
        val token = InFlightToken(bypassDnd = bypassDnd, isInteraction = isInteraction)
        val _ = inFlightTokens.add(token)
        inFlightPlays++
        return token
    }

    private fun releaseInFlightTokenLocked(token: InFlightToken) {
        if (token.active) {
            token.active = false
            val _ = inFlightTokens.remove(token)
            inFlightPlays = (inFlightPlays - 1).coerceAtLeast(0)
        }
    }

    internal fun invalidateInFlightTokensLocked(nonBypassOnly: Boolean) {
        val iterator = inFlightTokens.iterator()
        while (iterator.hasNext()) {
            val token = iterator.next()
            if (!nonBypassOnly || !token.bypassDnd) {
                if (token.active) {
                    token.active = false
                    inFlightPlays = (inFlightPlays - 1).coerceAtLeast(0)
                }
                iterator.remove()
            }
        }
    }

    internal fun rollbackCooldownLocked(dispatch: PlayDispatch) {
        rollbackCooldownLocked(
            cooldownBucket = dispatch.cooldownBucket,
            dispatchedAtMs = dispatch.nowMs,
            previousLastPlayedMs = dispatch.previousLastPlayedMs,
        )
    }

    internal fun rollbackCooldownLocked(
        cooldownBucket: UiSoundCooldownBucket,
        dispatchedAtMs: Long,
        previousLastPlayedMs: Long?,
    ) {
        if (lastPlayedMs[cooldownBucket] == dispatchedAtMs) {
            if (previousLastPlayedMs != null) {
                lastPlayedMs[cooldownBucket] = previousLastPlayedMs
            } else {
                val _ = lastPlayedMs.remove(cooldownBucket)
            }
        }
    }

    internal fun enqueueEvictionCleanup(dispatch: PlayDispatch) {
        if (dispatch.evictedStreamId == null) return
        // Cleanup must outlive the alert that reserved the slot (focus failure, stop, scope cancellation).
        audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
            drainInteractionStopsUnlocked(dispatch.pool)
        }
    }

    private fun drainInteractionStopsUnlocked(activePool: UiSoundPoolHandle) {
        val stops = synchronized(lock) {
            if (pool !== activePool) return
            pendingInteractionStops.toList().also { pendingInteractionStops.clear() }
        }
        for (streamId in stops) {
            val _ = runCatching { activePool.stop(streamId) }
        }
    }

    internal fun executePlayUnlocked(dispatch: PlayDispatch): Boolean {
        drainInteractionStopsUnlocked(dispatch.pool)
        val staleBeforeFocus = synchronized(lock) {
            if (
                released ||
                dispatch.backgroundGeneration != backgroundGeneration ||
                (!dispatch.bypassDnd && dispatch.nonBypassGeneration != nonBypassGeneration)
            ) {
                releaseInFlightTokenLocked(dispatch.inFlightToken)
                rollbackCooldownLocked(dispatch)
                true
            } else {
                false
            }
        }
        if (staleBeforeFocus) return false

        val lease = if (policyCoordinator != null) {
            policyCoordinator.acquireFocusLease(
                dispatch.effect,
                dispatch.volume,
                dispatch.userInitiated,
                bypassDnd = dispatch.bypassDnd,
            )
                ?: run {
                    synchronized(lock) {
                        releaseInFlightTokenLocked(dispatch.inFlightToken)
                        rollbackCooldownLocked(dispatch)
                    }
                    return false
                }
        } else {
            null
        }

        val staleAfterFocus = synchronized(lock) {
            if (
                released ||
                dispatch.backgroundGeneration != backgroundGeneration ||
                (!dispatch.bypassDnd && dispatch.nonBypassGeneration != nonBypassGeneration)
            ) {
                releaseInFlightTokenLocked(dispatch.inFlightToken)
                rollbackCooldownLocked(dispatch)
                true
            } else {
                false
            }
        }
        if (staleAfterFocus) {
            lease?.let { policyCoordinator?.releaseFocusLease(it) }
            return false
        }

        // Another alert may have reserved an eviction while focus was being obtained.
        drainInteractionStopsUnlocked(dispatch.pool)

        val streamId = runCatching {
            dispatch.pool.play(dispatch.sampleId, dispatch.volume, dispatch.volume)
        }.getOrElse { err ->
            val _ = Log.w(TAG, "UI SoundPool play failed for ${dispatch.effect}: ${err.message}")
            0
        }

        var stopOrphanStream = false
        var releaseLeaseNow = false
        var accepted = false
        synchronized(lock) {
            releaseInFlightTokenLocked(dispatch.inFlightToken)
            if (streamId <= 0) {
                rollbackCooldownLocked(dispatch)
                releaseLeaseNow = lease != null
            } else if (
                released ||
                dispatch.backgroundGeneration != backgroundGeneration ||
                (!dispatch.bypassDnd && dispatch.nonBypassGeneration != nonBypassGeneration)
            ) {
                rollbackCooldownLocked(dispatch)
                stopOrphanStream = true
                releaseLeaseNow = lease != null
            } else {
                accepted = true
                lastPlayedMs[dispatch.cooldownBucket] = dispatch.nowMs
                val _ = activeStreams.add(
                    ActiveStream(
                        streamId = streamId,
                        endTimeMs = dispatch.nowMs + durationMsFor(dispatch.effect),
                        bypassDnd = dispatch.bypassDnd,
                    ),
                )
            }
        }

        if (stopOrphanStream) {
            val _ = runCatching { dispatch.pool.stop(streamId) }
        }
        if (releaseLeaseNow && lease != null) {
            policyCoordinator?.releaseFocusLease(lease)
            return false
        }
        if (lease != null && streamId > 0) {
            scheduleFocusLeaseRelease(dispatch, lease)
        }
        return accepted
    }

    internal fun executeInteractionPlayUnlocked(dispatch: InteractionPlayDispatch) {
        drainInteractionStopsUnlocked(dispatch.pool)
        val staleBeforePlay = synchronized(lock) {
            if (
                !dispatch.inFlightToken.active ||
                released ||
                dispatch.backgroundGeneration != backgroundGeneration ||
                dispatch.nonBypassGeneration != nonBypassGeneration
            ) {
                releaseInFlightTokenLocked(dispatch.inFlightToken)
                true
            } else {
                false
            }
        }
        if (staleBeforePlay) return

        if (!isInteractionAllowedByPolicy(dispatch.volume, dispatch.userInitiated)) {
            synchronized(lock) {
                releaseInFlightTokenLocked(dispatch.inFlightToken)
            }
            return
        }

        val streamId = runCatching {
            dispatch.pool.play(dispatch.sampleId, dispatch.volume, dispatch.volume)
        }.getOrElse { err ->
            val _ = Log.w(
                TAG,
                "UI SoundPool play failed for interaction ${dispatch.key.sound} (${dispatch.key.profile}): ${err.message}",
            )
            0
        }

        var stopOrphanStream = false
        synchronized(lock) {
            val tokenWasActive = dispatch.inFlightToken.active
            releaseInFlightTokenLocked(dispatch.inFlightToken)
            if (streamId > 0) {
                if (
                    !tokenWasActive ||
                    released ||
                    dispatch.backgroundGeneration != backgroundGeneration ||
                    dispatch.nonBypassGeneration != nonBypassGeneration
                ) {
                    stopOrphanStream = true
                } else {
                    val _ = activeStreams.add(
                        ActiveStream(
                            streamId = streamId,
                            endTimeMs = dispatch.nowMs + interactionDurationMsFor(dispatch.key.sound),
                            isInteraction = true,
                        ),
                    )
                }
            }
        }

        if (stopOrphanStream) {
            val _ = runCatching { dispatch.pool.stop(streamId) }
        }
    }

    private fun scheduleFocusLeaseRelease(
        dispatch: PlayDispatch,
        lease: UiAudioPolicyCoordinator.FocusLease,
    ) {
        val releaseJob = scope.launch(ioDispatcher) {
            try {
                delay(durationMsFor(dispatch.effect) + TAIL_PADDING_MS)
            } finally {
                audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                    policyCoordinator?.releaseFocusLease(lease)
                }
            }
        }
        val entry = FocusReleaseEntry(
            job = releaseJob,
            lease = lease,
            bypassDnd = dispatch.bypassDnd,
        )
        val cancelImmediately = synchronized(lock) {
            if (released ||
                dispatch.backgroundGeneration != backgroundGeneration ||
                (!dispatch.bypassDnd && dispatch.nonBypassGeneration != nonBypassGeneration)
            ) {
                true
            } else {
                val _ = focusReleaseJobs.add(entry)
                false
            }
        }
        if (cancelImmediately) {
            releaseJob.cancel()
            policyCoordinator?.releaseFocusLease(lease)
        } else {
            val _ = releaseJob.invokeOnCompletion {
                synchronized(lock) {
                    val _ = focusReleaseJobs.remove(entry)
                }
            }
        }
    }

    internal fun pruneExpiredStreamsLocked(nowMs: Long) {
        val _ = activeStreams.removeAll { it.endTimeMs <= nowMs }
    }

    private class AndroidUiSoundPoolHandle(
        private val delegate: SoundPool,
    ) : UiSoundPoolHandle {
        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
            delegate.setOnLoadCompleteListener { _, sampleId, status -> listener(sampleId, status) }
        }

        override fun load(path: String): Int = delegate.load(path, 1)

        override fun unload(sampleId: Int): Boolean = delegate.unload(sampleId)

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int = delegate.play(sampleId, leftVolume, rightVolume, 1, 0, 1f)

        override fun stop(streamId: Int) {
            delegate.stop(streamId)
        }

        override fun release() {
            delegate.release()
        }
    }

    companion object {
        const val TAG = "LocalUiSounds"
        const val SAMPLE_RATE = 44_100
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        const val WAV_HEADER_BYTES = 44
        const val MAX_UI_STREAMS = 3
        const val MAX_INTERACTION_STREAMS = 2
        const val MIN_AUDIBLE_VOLUME = 0.001f
        const val TAIL_PADDING_MS = 80L
        const val MAX_CUSTOM_TONE_DURATION_MS = 4_000L
        const val CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS = 100L
        const val DEFAULT_COLD_START_REPLAY_WINDOW_MS = 350L
        const val SYNTH_CACHE_VERSION = 1
        internal const val UNIT_BASE_GAIN = 0.45f

        /**
         * Maps notification-backed [UiSoundEffect]s to their default [BackgroundNotificationChannel].
         * Non-notification effects return `null` and always play procedural chimes via [SoundPool].
         */
        fun notificationChannelFor(effect: UiSoundEffect): BackgroundNotificationChannel? = LocalUiSoundSynthesizer.notificationChannelFor(effect)

        private fun createAndroidUiSoundPool(): UiSoundPoolHandle {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val soundPool = SoundPool.Builder()
                .setMaxStreams(MAX_UI_STREAMS)
                .setAudioAttributes(attrs)
                .build()
            return AndroidUiSoundPoolHandle(soundPool)
        }

        fun cooldownMsFor(effect: UiSoundEffect): Long = LocalUiSoundSynthesizer.cooldownMsFor(effect)

        fun durationMsFor(effect: UiSoundEffect): Long = LocalUiSoundSynthesizer.durationMsFor(effect)

        fun synthesize(effect: UiSoundEffect): ShortArray = LocalUiSoundSynthesizer.synthesize(effect)

        fun interactionDurationMsFor(sound: UiInteractionSound): Long = LocalUiSoundSynthesizer.interactionDurationMsFor(sound)

        fun isValidMonoWavFile(file: File): Boolean = LocalUiSoundSynthesizer.isValidMonoWavFile(file)

        fun encodeMonoWav(pcm: ShortArray): ByteArray = LocalUiSoundSynthesizer.encodeMonoWav(pcm)

        internal fun synthesizeInteractionPcm(
            sound: UiInteractionSound,
            profile: UiAudioProfile,
        ): ShortArray = LocalUiSoundSynthesizer.synthesizeInteractionPcm(sound, profile)
    }
}
