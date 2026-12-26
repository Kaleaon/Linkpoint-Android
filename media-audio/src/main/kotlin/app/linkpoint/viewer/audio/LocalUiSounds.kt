package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.SoundPool
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveUiAudioProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class UiSoundCategory {
    CHAT,
    IM_AND_GROUPS,
    INVENTORY_AND_COMMERCE,
    WORLD_EVENTS,
    CAMERA_AND_UI,
}

enum class UiSoundEffect(val category: UiSoundCategory) {
    IM_RECEIVED(UiSoundCategory.IM_AND_GROUPS),
    CHAT_MESSAGE(UiSoundCategory.CHAT),
    GROUP_NOTICE(UiSoundCategory.IM_AND_GROUPS),
    OFFER_RECEIVED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    PAYMENT(UiSoundCategory.INVENTORY_AND_COMMERCE),
    INVENTORY_UNPACKED(UiSoundCategory.INVENTORY_AND_COMMERCE),
    TELEPORT(UiSoundCategory.WORLD_EVENTS),
    SNAPSHOT_SHUTTER(UiSoundCategory.CAMERA_AND_UI),
    FRIEND_ONLINE(UiSoundCategory.WORLD_EVENTS),
    ALERT(UiSoundCategory.WORLD_EVENTS),
    KEYWORD_ALERT(UiSoundCategory.WORLD_EVENTS),
}

/**
 * Adapter around Android's [SoundPool] for deterministic JVM testing without native audio bindings.
 */
interface UiSoundPoolHandle {
    fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit)
    fun load(path: String): Int
    fun unload(sampleId: Int): Boolean
    fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int
    fun stop(streamId: Int)
    fun release()
}

/**
 * Adapter around Android's system-delegated [Ringtone] playback for custom foreground notification
 * tones, enabling deterministic JVM unit testing without native media bindings.
 */
interface UiCustomTonePlayer {
    fun setVolume(leftVolume: Float, rightVolume: Float)
    fun setOnCompletionListener(listener: () -> Unit)
    fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean)
    fun prepare(uri: String)
    fun start()
    fun isPlaying(): Boolean = true
    fun stop()
    fun release()
}

/**
 * Pure, JVM-testable rate limiter preventing rapid interaction audio bursts (especially
 * slider scrubs) from clipping or saturating the low-latency playback pool.
 */
class UiInteractionRateLimiter(
    private val sliderMinIntervalMs: Long = DEFAULT_SLIDER_MIN_INTERVAL_MS,
    private val sameCueMinIntervalMs: Long = DEFAULT_SAME_CUE_MIN_INTERVAL_MS,
) {
    private val lastEmitByCue = HashMap<UiInteractionSound, Long>()

    @Synchronized
    fun shouldEmit(sound: UiInteractionSound, nowMs: Long): Boolean {
        val minInterval = when (sound) {
            UiInteractionSound.SLIDER_DETENT -> sliderMinIntervalMs
            UiInteractionSound.LAYOUT_SWITCH -> 0L
            else -> sameCueMinIntervalMs
        }
        val prev = lastEmitByCue[sound]
        if (prev != null && minInterval > 0L && (nowMs - prev) < minInterval) {
            return false
        }
        lastEmitByCue[sound] = nowMs
        return true
    }

    companion object {
        const val DEFAULT_SLIDER_MIN_INTERVAL_MS = 35L
        const val DEFAULT_SAME_CUE_MIN_INTERVAL_MS = 18L
    }
}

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
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    private val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "linkpoint_ui_sounds"),
    private val policyCoordinator: UiAudioPolicyCoordinator? = null,
    private val poolFactory: () -> UiSoundPoolHandle = ::createAndroidUiSoundPool,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val synthesizer: (UiSoundEffect) -> ShortArray = ::synthesize,
    private val interactionSink: ((ShortArray, Float) -> Unit)? = null,
    private val eventSink: ((UiSoundEffect, Float) -> Unit)? = null,
    private val notificationToneProvider: (BackgroundNotificationChannel) -> String? = { null },
    private val customTonePlayerFactory: (() -> UiCustomTonePlayer)? = null,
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
    )

    private data class ActiveStream(
        val streamId: Int,
        val endTimeMs: Long,
        val bypassDnd: Boolean = false,
        val isInteraction: Boolean = false,
    )

    private class InFlightToken(
        val bypassDnd: Boolean,
        val isInteraction: Boolean = false,
        var active: Boolean = true,
    )

    private sealed interface AlertSlotReservation {
        data object Denied : AlertSlotReservation
        data class Reserved(val evictedStreamId: Int? = null) : AlertSlotReservation
    }

    private data class PlayDispatch(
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

    private data class PendingEffectPlay(
        val userInitiated: Boolean,
        val cooldownBucket: UiSoundCooldownBucket,
        val bypassDnd: Boolean = false,
    )

    private data class CueCacheKey(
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

    private data class InteractionPlayDispatch(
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

    private class FocusReleaseEntry(
        val job: Job,
        val lease: UiAudioPolicyCoordinator.FocusLease,
        val bypassDnd: Boolean,
    )

    private class CustomToneLoad(
        val job: Job,
        val bypassDnd: Boolean,
    )

    private class ActiveCustomTone(
        val id: Long,
        val player: UiCustomTonePlayer,
        val lease: UiAudioPolicyCoordinator.FocusLease?,
        val bypassDnd: Boolean = false,
        var timeoutJob: Job? = null,
        val cleanedUp: AtomicBoolean = AtomicBoolean(false),
    )

    private val lock = Any()
    private val audioWorkQueue = SerializedAudioWorkQueue(
        scope = scope,
        dispatcher = ioDispatcher,
    )
    private var pool: UiSoundPoolHandle? = null
    private var released = false
    private var inFlightPlays = 0
    private var backgroundGeneration = 0L
    private var nonBypassGeneration = 0L
    private var activeInteractionProfile: UiAudioProfile? = null
    private var customToneSeq = 0L
    private var activeCustomTone: ActiveCustomTone? = null
    private var customToneLoad: CustomToneLoad? = null
    private var deferredColdStartCue: DeferredColdStartCue? = null
    private var deferredColdStartToken: Long = 0L
    private var deferredColdStartJob: Job? = null

    private val sampleIds = EnumMap<UiSoundEffect, Int>(UiSoundEffect::class.java)
    private val sampleToEffect = HashMap<Int, UiSoundEffect>()
    private val interactionSampleIds = HashMap<CueCacheKey, Int>()
    private val sampleToInteraction = HashMap<Int, CueCacheKey>()
    private val readySamples = HashSet<Int>()
    private val failedLoadSamples = HashSet<Int>()
    private val pendingUnloadSamples = HashSet<Int>()
    private val loadingEffects = EnumSet.noneOf(UiSoundEffect::class.java)
    private val pendingEffects = EnumMap<UiSoundEffect, PendingEffectPlay>(UiSoundEffect::class.java)
    private val loadingInteractions = HashSet<CueCacheKey>()
    private val pendingInteractions = HashMap<CueCacheKey, Boolean>()
    private val lastPlayedMs = EnumMap<UiSoundCooldownBucket, Long>(UiSoundCooldownBucket::class.java)
    private val activeStreams = ArrayList<ActiveStream>(MAX_UI_STREAMS)

    // Reserved for eviction but still playing natively until the serialized worker stops them.
    private val pendingInteractionStops = LinkedHashSet<Int>()
    private val inFlightTokens = ArrayList<InFlightToken>(MAX_UI_STREAMS)
    private val focusReleaseJobs = HashSet<FocusReleaseEntry>()
    private val cueCache = ConcurrentHashMap<CueCacheKey, ShortArray>()
    private val rateLimiter = UiInteractionRateLimiter()
    private val cacheIoLock = Any()

    @Volatile
    private var cachePruned = false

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
    ): Boolean {
        val effectiveChannel = channel ?: notificationChannelFor(effect)
        val normalizedTone = effectiveChannel?.let {
            Prefs.normalizeNotificationToneUri(notificationToneProvider(it))
        }
        if (Prefs.isSilentNotificationTone(normalizedTone)) return false

        val vol = resolveEffectVolume(effect, userInitiated)
        if (!isAllowedByPolicy(effect, vol, userInitiated, bypassDnd = bypassDnd)) {
            val coordinator = policyCoordinator
            if (coordinator != null && coordinator.canDeferWhilePolicyCold(vol)) {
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
        cancelDeferredColdStartCue()
        val sink = eventSink
        if (sink != null) {
            if (synchronized(lock) { released }) return false
            sink(effect, vol)
            return true
        }

        if (normalizedTone != null && customTonePlayerFactory != null) {
            return dispatchCustomTone(
                uri = normalizedTone,
                effect = effect,
                cooldownBucket = cooldownBucket,
                volume = vol,
                userInitiated = userInitiated,
                bypassDnd = bypassDnd,
            )
        }

        return playProcedural(
            effect = effect,
            cooldownBucket = cooldownBucket,
            volume = vol,
            userInitiated = userInitiated,
            bypassCooldown = false,
            bypassDnd = bypassDnd,
        )
    }

    private fun playProcedural(
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        volume: Float,
        userInitiated: Boolean,
        bypassCooldown: Boolean,
        bypassDnd: Boolean = false,
    ): Boolean {
        val nowMs = clockMs()
        var playDispatch: PlayDispatch? = null
        var shouldStage = false

        synchronized(lock) {
            if (released) return false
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

    private fun dispatchCustomTone(
        uri: String,
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        volume: Float,
        userInitiated: Boolean,
        bypassDnd: Boolean = false,
    ): Boolean {
        val nowMs = clockMs()
        val previousLastPlayedMs: Long?
        val toneId: Long
        val bgGen: Long
        val nonBypassGen: Long
        val priorTone: ActiveCustomTone?
        val priorLoadJob: Job?
        synchronized(lock) {
            if (released) return false
            val prev = lastPlayedMs[cooldownBucket]
            if (prev != null && nowMs - prev < cooldownMsFor(effect)) return false
            previousLastPlayedMs = prev
            lastPlayedMs[cooldownBucket] = nowMs
            customToneSeq++
            toneId = customToneSeq
            bgGen = backgroundGeneration
            nonBypassGen = nonBypassGeneration
            priorTone = activeCustomTone
            activeCustomTone = null
            priorLoadJob = customToneLoad?.job
            customToneLoad = null
        }

        priorLoadJob?.cancel()
        priorTone?.let { tone ->
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                releaseCustomToneUnlocked(tone)
            }
        }

        val job = scope.launch(ioDispatcher) {
            playCustomToneAsync(
                toneId = toneId,
                uri = uri,
                effect = effect,
                cooldownBucket = cooldownBucket,
                volume = volume,
                userInitiated = userInitiated,
                bypassDnd = bypassDnd,
                dispatchedAtMs = nowMs,
                previousLastPlayedMs = previousLastPlayedMs,
                expectedBgGen = bgGen,
                expectedNonBypassGen = nonBypassGen,
            )
        }
        val cancelImmediately = synchronized(lock) {
            if (!released &&
                customToneSeq == toneId &&
                backgroundGeneration == bgGen &&
                (bypassDnd || nonBypassGeneration == nonBypassGen)
            ) {
                customToneLoad = CustomToneLoad(job = job, bypassDnd = bypassDnd)
                false
            } else {
                rollbackCooldownLocked(cooldownBucket, nowMs, previousLastPlayedMs)
                true
            }
        }
        if (cancelImmediately) {
            job.cancel()
        } else {
            val _ = job.invokeOnCompletion {
                synchronized(lock) {
                    if (customToneLoad?.job === job) {
                        customToneLoad = null
                    }
                }
            }
        }
        return !cancelImmediately
    }

    private fun isCustomToneCurrentLocked(
        toneId: Long,
        expectedBgGen: Long,
        bypassDnd: Boolean,
        expectedNonBypassGen: Long,
    ): Boolean = !released &&
        customToneSeq == toneId &&
        backgroundGeneration == expectedBgGen &&
        (bypassDnd || nonBypassGeneration == expectedNonBypassGen)

    private fun isCustomToneCurrent(
        toneId: Long,
        expectedBgGen: Long,
        bypassDnd: Boolean,
        expectedNonBypassGen: Long,
    ): Boolean = synchronized(lock) {
        isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
    }

    private fun playCustomToneAsync(
        toneId: Long,
        uri: String,
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        volume: Float,
        userInitiated: Boolean,
        bypassDnd: Boolean,
        dispatchedAtMs: Long,
        previousLastPlayedMs: Long?,
        expectedBgGen: Long,
        expectedNonBypassGen: Long,
    ) {
        val staleBeforeFocus = synchronized(lock) {
            if (!isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) {
                rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                true
            } else {
                false
            }
        }
        if (staleBeforeFocus) return

        val lease = if (policyCoordinator != null) {
            policyCoordinator.acquireFocusLease(effect, volume, userInitiated, bypassDnd = bypassDnd)
                ?: run {
                    synchronized(lock) {
                        rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                    }
                    return
                }
        } else {
            null
        }

        val staleAfterFocus = synchronized(lock) {
            if (!isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) {
                rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                true
            } else {
                false
            }
        }
        if (staleAfterFocus) {
            lease?.let { policyCoordinator?.releaseFocusLease(it) }
            return
        }

        val player = runCatching { customTonePlayerFactory?.invoke() }.getOrNull()
        if (player == null) {
            lease?.let { policyCoordinator?.releaseFocusLease(it) }
            fallbackToProceduralAfterCustomFailure(
                toneId = toneId,
                effect = effect,
                cooldownBucket = cooldownBucket,
                userInitiated = userInitiated,
                bypassDnd = bypassDnd,
                expectedBgGen = expectedBgGen,
                expectedNonBypassGen = expectedNonBypassGen,
            )
            return
        }

        val active = ActiveCustomTone(
            id = toneId,
            player = player,
            lease = lease,
            bypassDnd = bypassDnd,
        )
        val finished = AtomicBoolean(false)
        var started = false
        try {
            player.setVolume(volume, volume)
            player.setOnCompletionListener {
                if (finished.compareAndSet(false, true)) {
                    val detached = detachActiveCustomTone(expectedId = toneId)
                    audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                        detached?.let { releaseCustomToneUnlocked(it) }
                        releaseCustomToneUnlocked(active)
                    }
                }
            }
            player.setOnErrorListener { _, _ ->
                if (finished.compareAndSet(false, true)) {
                    val detached = detachActiveCustomTone(expectedId = toneId)
                    val shouldFallback = detached != null ||
                        isCustomToneCurrent(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
                    audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                        detached?.let { releaseCustomToneUnlocked(it) }
                        releaseCustomToneUnlocked(active)
                        if (shouldFallback) {
                            fallbackToProceduralAfterCustomFailure(
                                toneId = toneId,
                                effect = effect,
                                cooldownBucket = cooldownBucket,
                                userInitiated = userInitiated,
                                bypassDnd = bypassDnd,
                                expectedBgGen = expectedBgGen,
                                expectedNonBypassGen = expectedNonBypassGen,
                            )
                        }
                    }
                }
                true
            }
            player.prepare(uri)

            val abort = synchronized(lock) {
                if (finished.get() ||
                    !isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
                ) {
                    if (!finished.get()) {
                        rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                    }
                    true
                } else {
                    activeCustomTone = active
                    false
                }
            }
            if (abort) {
                finished.set(true)
                releaseCustomToneUnlocked(active)
                return
            }

            started = true
            player.start()
        } catch (ce: CancellationException) {
            finished.set(true)
            if (!started) {
                synchronized(lock) {
                    rollbackCooldownLocked(cooldownBucket, dispatchedAtMs, previousLastPlayedMs)
                }
            }
            val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
            releaseCustomToneUnlocked(active)
            throw ce
        } catch (err: Exception) {
            val _ = Log.w(TAG, "Custom foreground tone failed for $effect ($uri): ${err.message}")
            val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
            releaseCustomToneUnlocked(active)
            if (finished.compareAndSet(false, true)) {
                fallbackToProceduralAfterCustomFailure(
                    toneId = toneId,
                    effect = effect,
                    cooldownBucket = cooldownBucket,
                    userInitiated = userInitiated,
                    bypassDnd = bypassDnd,
                    expectedBgGen = expectedBgGen,
                    expectedNonBypassGen = expectedNonBypassGen,
                )
            }
            return
        }

        val timeoutJob = scope.launch(ioDispatcher) {
            var elapsedMs = 0L
            while (isActive && elapsedMs < MAX_CUSTOM_TONE_DURATION_MS) {
                val stepMs = minOf(CUSTOM_TONE_COMPLETION_POLL_INTERVAL_MS, MAX_CUSTOM_TONE_DURATION_MS - elapsedMs)
                delay(stepMs)
                elapsedMs += stepMs
                val stillActive = synchronized(lock) {
                    activeCustomTone?.id == toneId &&
                        isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
                }
                if (!stillActive) return@launch
                if (elapsedMs >= MAX_CUSTOM_TONE_DURATION_MS) break
                val playing = try {
                    player.isPlaying()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    false
                }
                if (!playing) {
                    val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
                    return@launch
                }
            }
            val _ = stopAndReleaseActiveCustomTone(expectedId = toneId)
        }
        val cancelTimeoutImmediately = synchronized(lock) {
            if (activeCustomTone?.id == toneId &&
                isCustomToneCurrentLocked(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)
            ) {
                active.timeoutJob = timeoutJob
                false
            } else {
                true
            }
        }
        if (cancelTimeoutImmediately) {
            timeoutJob.cancel()
        }
    }

    private fun fallbackToProceduralAfterCustomFailure(
        toneId: Long,
        effect: UiSoundEffect,
        cooldownBucket: UiSoundCooldownBucket,
        userInitiated: Boolean,
        bypassDnd: Boolean,
        expectedBgGen: Long,
        expectedNonBypassGen: Long,
    ) {
        if (!isCustomToneCurrent(toneId, expectedBgGen, bypassDnd, expectedNonBypassGen)) return
        val vol = resolveEffectVolume(effect, userInitiated)
        if (!isAllowedByPolicy(effect, vol, userInitiated, bypassDnd = bypassDnd)) return
        synchronized(lock) {
            if (released ||
                backgroundGeneration != expectedBgGen ||
                (!bypassDnd && nonBypassGeneration != expectedNonBypassGen)
            ) {
                return
            }
            val _ = lastPlayedMs.remove(cooldownBucket)
        }
        val _ = playProcedural(
            effect = effect,
            cooldownBucket = cooldownBucket,
            volume = vol,
            userInitiated = userInitiated,
            bypassCooldown = true,
            bypassDnd = bypassDnd,
        )
    }

    private fun detachActiveCustomTone(expectedId: Long? = null): ActiveCustomTone? = synchronized(lock) {
        val active = activeCustomTone
        if (active == null || (expectedId != null && active.id != expectedId)) {
            null
        } else {
            activeCustomTone = null
            active
        }
    }

    private fun stopAndReleaseActiveCustomTone(expectedId: Long? = null): Boolean {
        val current = detachActiveCustomTone(expectedId) ?: return false
        releaseCustomToneUnlocked(current)
        return true
    }

    private fun releaseCustomToneUnlocked(
        tone: ActiveCustomTone,
        releaseLease: Boolean = true,
    ) {
        if (!tone.cleanedUp.compareAndSet(false, true)) return
        tone.timeoutJob?.cancel()
        val _ = runCatching { tone.player.stop() }
        val _ = runCatching { tone.player.release() }
        if (releaseLease) {
            tone.lease?.let { policyCoordinator?.releaseFocusLease(it) }
        }
    }

    /**
     * Auditions a cue from Sound settings using [AudioSettings.effectiveUiVolume] so residents can
     * preview a chime even while its category is temporarily muted.
     */
    fun playPreview(effect: UiSoundEffect) {
        val _ = play(effect, userInitiated = true)
    }

    private fun resolveEffectVolume(
        effect: UiSoundEffect,
        userInitiated: Boolean,
    ): Float = if (userInitiated || effect == UiSoundEffect.KEYWORD_ALERT) {
        settings.value.effectiveUiVolume
    } else {
        settings.value.effectiveCategoryVolume(effect.category)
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
    ) {
        val cfg = settings.value
        val vol = cfg.effectiveUiInteractionVolume
        if (vol <= MIN_AUDIBLE_VOLUME) return
        val nowMs = clockMs()
        if (checkRateLimiter && !rateLimiter.shouldEmit(sound, nowMs)) return
        if (!isInteractionAllowedByPolicy(vol, userInitiated)) {
            val coordinator = policyCoordinator
            if (coordinator != null && coordinator.canDeferWhilePolicyCold(vol)) {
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
        cancelDeferredColdStartCue()
        val profile = resolveUiAudioProfile(navChrome, cfg.uiPackAudioThemeEnabled)
        val sink = interactionSink
        if (sink != null) {
            if (synchronized(lock) { released }) return
            val pcm = getOrSynthesizeInteractionPcm(sound, profile)
            sink(pcm, vol)
            return
        }

        val key = CueCacheKey(profile, sound)
        var playDispatch: InteractionPlayDispatch? = null
        var shouldStage = false
        var poolForUnload: UiSoundPoolHandle? = null
        var samplesToUnload: List<Int> = emptyList()
        synchronized(lock) {
            if (released) return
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

    private fun evictInactiveInteractionProfileLocked(newProfile: UiAudioProfile): List<Int> {
        val toUnload = ArrayList<Int>()
        val iterator = interactionSampleIds.entries.iterator()
        while (iterator.hasNext()) {
            val (key, sampleId) = iterator.next()
            if (key.profile != newProfile) {
                iterator.remove()
                val _ = sampleToInteraction.remove(sampleId)
                val _ = pendingInteractions.remove(key)
                if (readySamples.remove(sampleId)) {
                    val _ = toUnload.add(sampleId)
                } else {
                    val _ = pendingUnloadSamples.add(sampleId)
                }
            }
        }
        val _ = pendingInteractions.keys.removeAll { it.profile != newProfile }
        return toUnload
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
        if (coordinator.allowsActiveUiChime(bypassDnd = false)) return
        if (coordinator.allowsActiveUiChime(bypassDnd = true)) {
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
            replayDeferredColdStartCue(token = token)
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

    private fun replayDeferredColdStartCue(
        token: Long,
    ) {
        val cue = synchronized(lock) {
            if (released || deferredColdStartToken != token) {
                null
            } else {
                val pending = deferredColdStartCue
                deferredColdStartCue = null
                deferredColdStartJob = null
                pending
            }
        } ?: return

        when (cue) {
            is DeferredColdStartCue.Effect -> {
                val _ = play(
                    effect = cue.effect,
                    userInitiated = cue.userInitiated,
                    channel = cue.channel,
                    cooldownBucket = cue.cooldownBucket,
                    bypassDnd = cue.bypassDnd,
                )
            }

            is DeferredColdStartCue.Interaction -> {
                playInteractionInternal(
                    sound = cue.sound,
                    navChrome = cue.navChrome,
                    userInitiated = cue.userInitiated,
                    checkRateLimiter = false,
                )
            }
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
    fun cachedWavBytesUsed(): Long = synchronized(cacheIoLock) {
        if (!cacheDir.isDirectory) return@synchronized 0L
        var total = 0L
        for (file in cacheDir.listFiles().orEmpty()) {
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /**
     * Releases idle [SoundPool] resources and in-memory PCM caches under memory pressure.
     * When [aggressive] is true, also sweeps stale temporary/wrong-version files and idle cached
     * WAV files on [ioDispatcher] so they are re-synthesized cleanly on next playback.
     */
    fun trimMemory(aggressive: Boolean) {
        val releasedIdlePool = resetSoundPoolAndMemoryCaches(onlyWhenIdle = true)
        if (aggressive) {
            val _ = scope.launch(ioDispatcher) {
                if (synchronized(lock) { released }) return@launch
                if (releasedIdlePool) {
                    val _ = deleteCachedWavFiles(bytesToFree = Long.MAX_VALUE, staleOnly = false)
                } else {
                    val _ = deleteCachedWavFiles(bytesToFree = Long.MAX_VALUE, staleOnly = true)
                }
            }
        }
    }

    /**
     * Safely resets cached [SoundPool] references and in-memory PCM caches, then deletes up to
     * [bytesToFree] bytes of cached WAV files (oldest first) from [cacheDir] so future cues
     * re-synthesize cleanly on demand.
     */
    fun reclaimCachedWavs(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val _ = resetSoundPoolAndMemoryCaches(onlyWhenIdle = false)
        return deleteCachedWavFiles(bytesToFree = bytesToFree, staleOnly = false)
    }

    /**
     * Clears [cueCache] and resets/releases the [SoundPool] without marking this instance
     * permanently [released], allowing future cues to re-create the pool and re-synthesize WAVs
     * on demand. When [onlyWhenIdle] is true, preserves an actively playing or loading pool and
     * returns `false`.
     */
    private fun resetSoundPoolAndMemoryCaches(onlyWhenIdle: Boolean): Boolean {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val focusReleasesToCancel: List<FocusReleaseEntry>
        synchronized(lock) {
            if (released) return false
            cueCache.clear()
            if (onlyWhenIdle) {
                pruneExpiredStreamsLocked(clockMs())
                val busy = activeStreams.isNotEmpty() ||
                    pendingInteractionStops.isNotEmpty() ||
                    inFlightPlays > 0 ||
                    pendingEffects.isNotEmpty() ||
                    pendingInteractions.isNotEmpty() ||
                    loadingEffects.isNotEmpty() ||
                    loadingInteractions.isNotEmpty()
                if (busy) return false
            }
            backgroundGeneration++
            invalidateInFlightTokensLocked(nonBypassOnly = false)
            activePool = pool
            pool = null
            streamsToStop = activeStreams.map { it.streamId } + pendingInteractionStops
            activeStreams.clear()
            pendingInteractionStops.clear()
            focusReleasesToCancel = focusReleaseJobs.toList()
            focusReleaseJobs.clear()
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
            activeInteractionProfile = null
        }
        for (entry in focusReleasesToCancel) {
            entry.job.cancel()
        }
        if (activePool != null || focusReleasesToCancel.isNotEmpty()) {
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                if (activePool != null) {
                    for (streamId in streamsToStop) {
                        val _ = runCatching { activePool.stop(streamId) }
                    }
                    val _ = runCatching { activePool.release() }
                }
                for (entry in focusReleasesToCancel) {
                    policyCoordinator?.releaseFocusLease(entry.lease)
                }
            }
        }
        return true
    }

    private fun deleteCachedWavFiles(
        bytesToFree: Long,
        staleOnly: Boolean,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(cacheIoLock) {
            if (!cacheDir.isDirectory) return@synchronized PurgeResult()
            val versionSuffix = "_v$SYNTH_CACHE_VERSION.wav"
            val candidates = cacheDir.listFiles()
                .orEmpty()
                .filter { it.isFile }
                .sortedBy { it.lastModified() }
            var filesRemoved = 0
            var bytesFreed = 0L
            for (file in candidates) {
                if (bytesFreed >= bytesToFree) break
                if (staleOnly) {
                    val name = file.name
                    val isStaleTmp = name.endsWith(".tmp")
                    val isStaleOrInvalidWav = name.endsWith(".wav") && (!name.endsWith(versionSuffix) || !isValidMonoWavFile(file))
                    if (!isStaleTmp && !isStaleOrInvalidWav) continue
                }
                val size = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += size
                }
            }
            if (!staleOnly && filesRemoved > 0) {
                cachePruned = false
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }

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

    private fun stageAndLoadAsync(effect: UiSoundEffect) {
        val _ = scope.launch(ioDispatcher) {
            try {
                if (synchronized(lock) { released }) return@launch

                val wavFile = writeCueWav(effect)
                val activePool = ensurePool() ?: return@launch
                if (synchronized(lock) { released }) return@launch

                val sampleId = activePool.load(wavFile.absolutePath)
                var playDispatch: PlayDispatch? = null
                synchronized(lock) {
                    val _ = loadingEffects.remove(effect)
                    if (released || pool !== activePool) {
                        val _ = pendingEffects.remove(effect)
                        return@synchronized
                    }
                    if (sampleId <= 0) {
                        val _ = Log.w(TAG, "SoundPool.load returned $sampleId for $effect")
                        val _ = pendingEffects.remove(effect)
                        return@synchronized
                    }
                    if (failedLoadSamples.remove(sampleId)) {
                        val _ = readySamples.remove(sampleId)
                        val _ = pendingEffects.remove(effect)
                        return@synchronized
                    }
                    sampleIds[effect] = sampleId
                    sampleToEffect[sampleId] = effect
                    if (sampleId in readySamples) {
                        val pending = pendingEffects.remove(effect)
                        if (pending != null) {
                            playDispatch = preparePendingPlayLocked(
                                activePool = activePool,
                                effect = effect,
                                cooldownBucket = pending.cooldownBucket,
                                sampleId = sampleId,
                                userInitiated = pending.userInitiated,
                                bypassDnd = pending.bypassDnd,
                            )
                        }
                    }
                }
                playDispatch?.let { dispatch ->
                    audioWorkQueue.enqueue {
                        val _ = executePlayUnlocked(dispatch)
                    }
                }
            } catch (ce: CancellationException) {
                synchronized(lock) {
                    val _ = loadingEffects.remove(effect)
                    val _ = pendingEffects.remove(effect)
                }
                throw ce
            } catch (err: Exception) {
                val _ = Log.w(TAG, "Local UI sound $effect failed to load: ${err.message}")
                synchronized(lock) {
                    val _ = loadingEffects.remove(effect)
                    val _ = pendingEffects.remove(effect)
                }
            }
        }
    }

    private fun ensurePool(): UiSoundPoolHandle? {
        synchronized(lock) {
            if (released) return null
            pool?.let { return it }
        }

        val created = poolFactory()
        created.setOnLoadCompleteListener(::onLoadComplete)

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
        return synthesizeWithGain(effect, gain)
    }

    private fun stageAndLoadInteractionAsync(key: CueCacheKey) {
        val _ = scope.launch(ioDispatcher) {
            try {
                if (synchronized(lock) { released }) return@launch

                val wavFile = writeInteractionWav(key)
                val activePool = ensurePool() ?: return@launch
                if (synchronized(lock) { released }) return@launch

                val sampleId = activePool.load(wavFile.absolutePath)
                var playDispatch: InteractionPlayDispatch? = null
                var staleSampleToUnload: Int? = null
                synchronized(lock) {
                    val _ = loadingInteractions.remove(key)
                    if (released || pool !== activePool) {
                        val _ = pendingInteractions.remove(key)
                        return@synchronized
                    }
                    if (sampleId <= 0) {
                        val _ = Log.w(TAG, "SoundPool.load returned $sampleId for interaction $key")
                        val _ = pendingInteractions.remove(key)
                        return@synchronized
                    }
                    if (failedLoadSamples.remove(sampleId)) {
                        val _ = readySamples.remove(sampleId)
                        val _ = pendingInteractions.remove(key)
                        return@synchronized
                    }
                    val currentProfile = activeInteractionProfile
                    if (currentProfile != null && key.profile != currentProfile) {
                        val _ = pendingInteractions.remove(key)
                        if (readySamples.remove(sampleId)) {
                            staleSampleToUnload = sampleId
                        } else {
                            val _ = pendingUnloadSamples.add(sampleId)
                        }
                        return@synchronized
                    }
                    interactionSampleIds[key] = sampleId
                    sampleToInteraction[sampleId] = key
                    if (sampleId in readySamples) {
                        val pendingUserInitiated = pendingInteractions.remove(key)
                        if (pendingUserInitiated != null) {
                            playDispatch = preparePendingInteractionPlayLocked(
                                activePool = activePool,
                                key = key,
                                sampleId = sampleId,
                                userInitiated = pendingUserInitiated,
                            )
                        }
                    }
                }
                if (staleSampleToUnload != null || playDispatch != null) {
                    val unloadId = staleSampleToUnload
                    val interactionDispatch = playDispatch
                    audioWorkQueue.enqueue {
                        unloadId?.let { id ->
                            val _ = runCatching { activePool.unload(id) }
                        }
                        interactionDispatch?.let { executeInteractionPlayUnlocked(it) }
                    }
                }
            } catch (ce: CancellationException) {
                synchronized(lock) {
                    val _ = loadingInteractions.remove(key)
                    val _ = pendingInteractions.remove(key)
                }
                throw ce
            } catch (err: Exception) {
                val _ = Log.w(TAG, "UI interaction sound ${key.sound} (${key.profile}) failed to load: ${err.message}")
                synchronized(lock) {
                    val _ = loadingInteractions.remove(key)
                    val _ = pendingInteractions.remove(key)
                }
            }
        }
    }

    private fun onLoadComplete(sampleId: Int, status: Int) {
        var playDispatch: PlayDispatch? = null
        var interactionDispatch: InteractionPlayDispatch? = null
        var poolToUnload: UiSoundPoolHandle? = null
        var sampleToUnload: Int? = null
        synchronized(lock) {
            if (released) return
            if (pendingUnloadSamples.remove(sampleId)) {
                if (status == 0) {
                    poolToUnload = pool
                    sampleToUnload = sampleId
                }
                return@synchronized
            }
            if (status != 0) {
                val _ = Log.w(TAG, "UI SoundPool load failed for sample $sampleId (status $status)")
                val failedEffect = sampleToEffect.remove(sampleId)
                val failedInteraction = sampleToInteraction.remove(sampleId)
                if (failedEffect != null) {
                    val _ = sampleIds.remove(failedEffect)
                    val _ = readySamples.remove(sampleId)
                    val _ = pendingEffects.remove(failedEffect)
                }
                if (failedInteraction != null) {
                    val _ = interactionSampleIds.remove(failedInteraction)
                    val _ = readySamples.remove(sampleId)
                    val _ = pendingInteractions.remove(failedInteraction)
                }
                if (failedEffect == null && failedInteraction == null) {
                    val _ = failedLoadSamples.add(sampleId)
                }
                return
            }

            val _ = readySamples.add(sampleId)
            val activePool = pool ?: return
            val effect = sampleToEffect[sampleId]
            if (effect != null) {
                val pending = pendingEffects.remove(effect)
                if (pending != null) {
                    playDispatch = preparePendingPlayLocked(
                        activePool = activePool,
                        effect = effect,
                        cooldownBucket = pending.cooldownBucket,
                        sampleId = sampleId,
                        userInitiated = pending.userInitiated,
                        bypassDnd = pending.bypassDnd,
                    )
                }
                return@synchronized
            }
            val interactionKey = sampleToInteraction[sampleId] ?: return
            val pendingUserInitiated = pendingInteractions.remove(interactionKey)
            if (pendingUserInitiated != null) {
                interactionDispatch = preparePendingInteractionPlayLocked(
                    activePool = activePool,
                    key = interactionKey,
                    sampleId = sampleId,
                    userInitiated = pendingUserInitiated,
                )
            }
        }

        val unloadPool = poolToUnload
        val unloadId = sampleToUnload
        if (unloadPool != null && unloadId != null) {
            audioWorkQueue.enqueue(allowAfterScopeCancel = true) {
                val _ = runCatching { unloadPool.unload(unloadId) }
            }
            return
        }
        val pendingPlay = playDispatch
        val pendingInteraction = interactionDispatch
        if (pendingPlay != null || pendingInteraction != null) {
            pendingPlay?.let(::enqueueEvictionCleanup)
            audioWorkQueue.enqueue {
                val _ = pendingPlay?.let { executePlayUnlocked(it) }
                pendingInteraction?.let { executeInteractionPlayUnlocked(it) }
            }
        }
    }

    private fun preparePendingPlayLocked(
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

    private fun preparePendingInteractionPlayLocked(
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

    private fun invalidateInFlightTokensLocked(nonBypassOnly: Boolean) {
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

    private fun rollbackCooldownLocked(dispatch: PlayDispatch) {
        rollbackCooldownLocked(
            cooldownBucket = dispatch.cooldownBucket,
            dispatchedAtMs = dispatch.nowMs,
            previousLastPlayedMs = dispatch.previousLastPlayedMs,
        )
    }

    private fun rollbackCooldownLocked(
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

    private fun enqueueEvictionCleanup(dispatch: PlayDispatch) {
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

    private fun executePlayUnlocked(dispatch: PlayDispatch): Boolean {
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

    private fun executeInteractionPlayUnlocked(dispatch: InteractionPlayDispatch) {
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

    private fun pruneExpiredStreamsLocked(nowMs: Long) {
        val _ = activeStreams.removeAll { it.endTimeMs <= nowMs }
    }

    private fun pruneCacheOnce() {
        if (cachePruned) return
        synchronized(cacheIoLock) {
            if (cachePruned) return
            if (cacheDir.isDirectory) {
                val versionSuffix = "_v$SYNTH_CACHE_VERSION.wav"
                val files = cacheDir.listFiles()
                if (files != null) {
                    for (file in files) {
                        if (!file.isFile) continue
                        val name = file.name
                        val isStaleTmp = name.endsWith(".tmp")
                        val isStaleOrInvalidWav = name.endsWith(".wav") && (!name.endsWith(versionSuffix) || !isValidMonoWavFile(file))
                        if (isStaleTmp || isStaleOrInvalidWav) {
                            val _ = file.delete()
                        }
                    }
                }
            }
            cachePruned = true
        }
    }

    private fun writeCueWav(effect: UiSoundEffect): File {
        pruneCacheOnce()
        val fileName = "${effect.name.lowercase(Locale.US)}_v$SYNTH_CACHE_VERSION.wav"
        val existing = File(cacheDir, fileName)
        if (isValidMonoWavFile(existing)) {
            return existing
        }
        val pcm = synthesizer(effect)
        return synchronized(cacheIoLock) {
            pruneCacheOnce()
            writeWavFile(
                fileName = fileName,
                pcm = pcm,
            )
        }
    }

    private fun writeInteractionWav(key: CueCacheKey): File {
        pruneCacheOnce()
        val fileName = "interaction_${key.profile.name.lowercase(Locale.US)}_${key.sound.name.lowercase(Locale.US)}_v$SYNTH_CACHE_VERSION.wav"
        val existing = File(cacheDir, fileName)
        if (isValidMonoWavFile(existing)) {
            return existing
        }
        val pcm = synthesizeInteractionPcm(key.sound, key.profile)
        return synchronized(cacheIoLock) {
            pruneCacheOnce()
            writeWavFile(
                fileName = fileName,
                pcm = pcm,
            )
        }
    }

    private fun writeWavFile(fileName: String, pcm: ShortArray): File {
        if (!cacheDir.exists() && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
            error("Unable to create UI sounds cache directory: ${cacheDir.absolutePath}")
        }
        val wavBytes = encodeMonoWav(pcm)
        val target = File(cacheDir, fileName)
        val tmp = File(cacheDir, "$fileName.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(wavBytes)
            if (!tmp.renameTo(target)) {
                val _ = target.delete()
                if (!tmp.renameTo(target)) {
                    val _ = tmp.delete()
                    error("Unable to move UI sound WAV into place: ${target.absolutePath}")
                }
            }
            return target
        } catch (err: Exception) {
            val _ = tmp.delete()
            throw err
        }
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

    internal class AndroidUiCustomTonePlayer internal constructor(
        private val context: Context,
        private val isUriReadable: (Context, Uri) -> Boolean = NotificationToneUriValidator::isReadable,
        private val ringtoneLookup: (Context, Uri) -> Ringtone? = { ctx, uri ->
            RingtoneManager.getRingtone(ctx, uri)
        },
    ) : UiCustomTonePlayer {
        private val appContext = context.applicationContext ?: context

        @Volatile
        private var ringtone: Ringtone? = null
        private var volume: Float = 1f

        override fun setVolume(leftVolume: Float, rightVolume: Float) {
            val scalar = ((leftVolume + rightVolume) * 0.5f).coerceIn(0f, 1f)
            volume = scalar
            val _ = runCatching { ringtone?.volume = scalar }
        }

        override fun setOnCompletionListener(listener: () -> Unit) {
            // Ringtone does not expose a completion callback; LocalUiSounds polls isPlaying().
        }

        override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Boolean) {
            // Ringtone surfaces resolution/playback errors synchronously via exceptions or null lookup.
        }

        override fun prepare(uri: String) {
            val normalized = Prefs.normalizeNotificationToneUri(uri)
            if (normalized == null || Prefs.isSilentNotificationTone(normalized)) {
                throw IllegalArgumentException("Invalid or silent custom tone URI: $uri")
            }
            val parsedUri = normalized.toUri()
            if (!isUriReadable(appContext, parsedUri)) {
                throw SecurityException("Custom tone URI is not readable: $uri")
            }
            val resolved = ringtoneLookup(appContext, parsedUri)
                ?: throw IllegalStateException("RingtoneManager returned null for URI: $uri")
            resolved.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            resolved.isLooping = false
            resolved.volume = volume
            ringtone = resolved
        }

        override fun start() {
            val active = ringtone ?: throw IllegalStateException("Ringtone not prepared")
            active.play()
        }

        override fun isPlaying(): Boolean = runCatching { ringtone?.isPlaying == true }.getOrDefault(false)

        override fun stop() {
            val active = ringtone ?: return
            val _ = runCatching { active.stop() }
        }

        override fun release() {
            val active = ringtone
            ringtone = null
            if (active != null) {
                val _ = runCatching { active.stop() }
            }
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
        private const val UNIT_BASE_GAIN = 0.45f

        /**
         * Maps notification-backed [UiSoundEffect]s to their default [BackgroundNotificationChannel].
         * Non-notification effects return `null` and always play procedural chimes via [SoundPool].
         */
        fun notificationChannelFor(effect: UiSoundEffect): BackgroundNotificationChannel? = when (effect) {
            UiSoundEffect.IM_RECEIVED -> BackgroundNotificationChannel.PRIVATE_IM

            UiSoundEffect.GROUP_NOTICE -> BackgroundNotificationChannel.GROUP_CHAT

            UiSoundEffect.CHAT_MESSAGE -> BackgroundNotificationChannel.LOCAL_CHAT

            UiSoundEffect.OFFER_RECEIVED -> BackgroundNotificationChannel.INVENTORY_OFFERS

            UiSoundEffect.FRIEND_ONLINE,
            UiSoundEffect.ALERT,
            -> BackgroundNotificationChannel.WORLD_ALERTS

            UiSoundEffect.KEYWORD_ALERT -> BackgroundNotificationChannel.KEYWORD_ALERTS

            UiSoundEffect.PAYMENT,
            UiSoundEffect.INVENTORY_UNPACKED,
            UiSoundEffect.TELEPORT,
            UiSoundEffect.SNAPSHOT_SHUTTER,
            -> null
        }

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

        fun cooldownMsFor(effect: UiSoundEffect): Long = when (effect) {
            UiSoundEffect.CHAT_MESSAGE -> 150L
            UiSoundEffect.SNAPSHOT_SHUTTER -> 150L
            UiSoundEffect.IM_RECEIVED -> 200L
            UiSoundEffect.GROUP_NOTICE -> 200L
            UiSoundEffect.OFFER_RECEIVED -> 200L
            UiSoundEffect.PAYMENT -> 200L
            UiSoundEffect.INVENTORY_UNPACKED -> 250L
            UiSoundEffect.FRIEND_ONLINE -> 250L
            UiSoundEffect.ALERT -> 250L
            UiSoundEffect.KEYWORD_ALERT -> 200L
            UiSoundEffect.TELEPORT -> 300L
        }

        fun durationMsFor(effect: UiSoundEffect): Long = when (effect) {
            UiSoundEffect.IM_RECEIVED -> 290L
            UiSoundEffect.CHAT_MESSAGE -> 45L
            UiSoundEffect.GROUP_NOTICE -> 260L
            UiSoundEffect.OFFER_RECEIVED -> 280L
            UiSoundEffect.PAYMENT -> 205L
            UiSoundEffect.INVENTORY_UNPACKED -> 340L
            UiSoundEffect.TELEPORT -> 420L
            UiSoundEffect.SNAPSHOT_SHUTTER -> 75L
            UiSoundEffect.FRIEND_ONLINE -> 230L
            UiSoundEffect.ALERT -> 160L
            UiSoundEffect.KEYWORD_ALERT -> 240L
        }

        fun synthesize(effect: UiSoundEffect): ShortArray = synthesizeWithGain(effect, UNIT_BASE_GAIN)

        private fun synthesizeWithGain(effect: UiSoundEffect, gain: Float): ShortArray = when (effect) {
            UiSoundEffect.IM_RECEIVED -> twoToneChime(587.33, 880.0, 0.11, 0.18, gain)
            UiSoundEffect.CHAT_MESSAGE -> singleTone(740.0, 0.045, gain * 0.55f, decay = 48.0)
            UiSoundEffect.GROUP_NOTICE -> twoToneChime(659.25, 987.77, 0.10, 0.16, gain * 0.85f)
            UiSoundEffect.OFFER_RECEIVED -> chordSweep(doubleArrayOf(523.25, 659.25, 783.99), 0.28, gain * 0.85f)
            UiSoundEffect.PAYMENT -> twoToneChime(1046.50, 1567.98, 0.065, 0.14, gain * 0.8f)
            UiSoundEffect.INVENTORY_UNPACKED -> chordSweep(doubleArrayOf(440.0, 554.37, 659.25, 880.0), 0.34, gain * 0.8f)
            UiSoundEffect.TELEPORT -> chordSweep(doubleArrayOf(392.0, 493.88, 587.33, 783.99), 0.42, gain * 0.75f)
            UiSoundEffect.SNAPSHOT_SHUTTER -> shutterClick(gain)
            UiSoundEffect.FRIEND_ONLINE -> twoToneChime(523.25, 659.25, 0.09, 0.14, gain * 0.8f)
            UiSoundEffect.ALERT -> singleTone(260.0, 0.16, gain * 0.85f, decay = 12.0)
            UiSoundEffect.KEYWORD_ALERT -> twoToneChime(880.0, 1318.51, 0.09, 0.15, gain * 0.9f)
        }

        fun interactionDurationMsFor(sound: UiInteractionSound): Long = when (sound) {
            UiInteractionSound.BUTTON_TAP -> 24L
            UiInteractionSound.TOGGLE_ON -> 52L
            UiInteractionSound.TOGGLE_OFF -> 50L
            UiInteractionSound.SELECTION_TICK -> 18L
            UiInteractionSound.SLIDER_DETENT -> 14L
            UiInteractionSound.TAB_SWITCH -> 56L
            UiInteractionSound.DRAWER_OPEN -> 72L
            UiInteractionSound.DRAWER_CLOSE -> 64L
            UiInteractionSound.LAYOUT_SWITCH -> 125L
        }

        fun isValidMonoWavFile(file: File): Boolean {
            if (!file.isFile) return false
            val fileLength = file.length()
            if (fileLength <= WAV_HEADER_BYTES) return false
            val header = ByteArray(WAV_HEADER_BYTES)
            val bytesRead = runCatching {
                FileInputStream(file).use { input ->
                    var total = 0
                    while (total < WAV_HEADER_BYTES) {
                        val read = input.read(header, total, WAV_HEADER_BYTES - total)
                        if (read <= 0) break
                        total += read
                    }
                    total
                }
            }.getOrDefault(0)
            if (bytesRead != WAV_HEADER_BYTES) return false

            val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            if (header[0] != 'R'.code.toByte() || header[1] != 'I'.code.toByte() ||
                header[2] != 'F'.code.toByte() || header[3] != 'F'.code.toByte()
            ) {
                return false
            }
            if (header[8] != 'W'.code.toByte() || header[9] != 'A'.code.toByte() ||
                header[10] != 'V'.code.toByte() || header[11] != 'E'.code.toByte()
            ) {
                return false
            }
            if (header[12] != 'f'.code.toByte() || header[13] != 'm'.code.toByte() ||
                header[14] != 't'.code.toByte() || header[15] != ' '.code.toByte()
            ) {
                return false
            }
            if (header[36] != 'd'.code.toByte() || header[37] != 'a'.code.toByte() ||
                header[38] != 't'.code.toByte() || header[39] != 'a'.code.toByte()
            ) {
                return false
            }
            val subchunk1Size = buf.getInt(16)
            val audioFormat = buf.getShort(20).toInt()
            val channels = buf.getShort(22).toInt()
            val sampleRate = buf.getInt(24)
            val byteRate = buf.getInt(28)
            val blockAlign = buf.getShort(32).toInt()
            val bitsPerSample = buf.getShort(34).toInt()
            val dataSize = buf.getInt(40)
            val chunkSize = buf.getInt(4)
            val expectedBlockAlign = CHANNELS * (BITS_PER_SAMPLE / 8)
            val expectedByteRate = SAMPLE_RATE * expectedBlockAlign
            return subchunk1Size == 16 &&
                audioFormat == 1 &&
                channels == CHANNELS &&
                sampleRate == SAMPLE_RATE &&
                byteRate == expectedByteRate &&
                blockAlign == expectedBlockAlign &&
                bitsPerSample == BITS_PER_SAMPLE &&
                dataSize > 0 &&
                chunkSize == 36 + dataSize &&
                fileLength == WAV_HEADER_BYTES.toLong() + dataSize.toLong()
        }

        fun encodeMonoWav(pcm: ShortArray): ByteArray {
            val dataSize = pcm.size * 2
            val totalChunkSize = 36 + dataSize
            val byteRate = SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8)
            val blockAlign = CHANNELS * (BITS_PER_SAMPLE / 8)
            val out = ByteArray(WAV_HEADER_BYTES + dataSize)

            // RIFF header
            out[0] = 'R'.code.toByte()
            out[1] = 'I'.code.toByte()
            out[2] = 'F'.code.toByte()
            out[3] = 'F'.code.toByte()
            writeIntLe(out, 4, totalChunkSize)
            out[8] = 'W'.code.toByte()
            out[9] = 'A'.code.toByte()
            out[10] = 'V'.code.toByte()
            out[11] = 'E'.code.toByte()

            // fmt sub-chunk
            out[12] = 'f'.code.toByte()
            out[13] = 'm'.code.toByte()
            out[14] = 't'.code.toByte()
            out[15] = ' '.code.toByte()
            writeIntLe(out, 16, 16)
            writeShortLe(out, 20, 1) // PCM
            writeShortLe(out, 22, CHANNELS)
            writeIntLe(out, 24, SAMPLE_RATE)
            writeIntLe(out, 28, byteRate)
            writeShortLe(out, 32, blockAlign)
            writeShortLe(out, 34, BITS_PER_SAMPLE)

            // data sub-chunk
            out[36] = 'd'.code.toByte()
            out[37] = 'a'.code.toByte()
            out[38] = 't'.code.toByte()
            out[39] = 'a'.code.toByte()
            writeIntLe(out, 40, dataSize)

            var offset = WAV_HEADER_BYTES
            for (sample in pcm) {
                val s = sample.toInt()
                out[offset++] = (s and 0xFF).toByte()
                out[offset++] = ((s ushr 8) and 0xFF).toByte()
            }
            return out
        }

        private fun writeIntLe(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        private fun writeShortLe(buf: ByteArray, offset: Int, value: Int) {
            buf[offset] = (value and 0xFF).toByte()
            buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        }

        private fun singleTone(freqHz: Double, durSec: Double, gain: Float, decay: Double = 22.0): ShortArray {
            val frames = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(1)
            val out = ShortArray(frames)
            for (i in 0 until frames) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = exp(-decay * t) * minOf(1.0, t / 0.004)
                val s = (sin(2.0 * PI * freqHz * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                out[i] = s
            }
            return out
        }

        private fun twoToneChime(f1: Double, f2: Double, d1: Double, d2: Double, gain: Float): ShortArray {
            val n1 = (SAMPLE_RATE * d1).toInt()
            val n2 = (SAMPLE_RATE * d2).toInt()
            val out = ShortArray(n1 + n2)
            for (i in 0 until n1) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = exp(-14.0 * t) * minOf(1.0, t / 0.005)
                val s = (sin(2.0 * PI * f1 * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                out[i] = s
            }
            for (i in 0 until n2) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = exp(-12.0 * t) * minOf(1.0, t / 0.005)
                val s = (sin(2.0 * PI * f2 * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                out[n1 + i] = s
            }
            return out
        }

        private fun chordSweep(freqs: DoubleArray, durSec: Double, gain: Float): ShortArray {
            val frames = (SAMPLE_RATE * durSec).toInt()
            val out = ShortArray(frames)
            for (i in 0 until frames) {
                val t = i.toDouble() / SAMPLE_RATE
                val env = exp(-4.8 * t) * minOf(1.0, t / 0.015)
                var sum = 0.0
                for (k in freqs.indices) {
                    val onset = k * 0.035
                    if (t >= onset) {
                        val lt = t - onset
                        sum += sin(2.0 * PI * freqs[k] * lt) * exp(-4.0 * lt)
                    }
                }
                val s = ((sum / freqs.size) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                out[i] = s
            }
            return out
        }

        private fun shutterClick(gain: Float): ShortArray {
            val frames = (SAMPLE_RATE * 0.075).toInt()
            val out = ShortArray(frames)
            var rng = 0x5A17C311
            for (i in 0 until frames) {
                val t = i.toDouble() / SAMPLE_RATE
                rng = rng * 1664525 + 1013904223
                val noise = ((rng ushr 16) and 0xFFFF) / 32768.0 - 1.0
                val click1 = exp(-180.0 * t)
                val click2 = if (t > 0.032) exp(-160.0 * (t - 0.032)) else 0.0
                val s = (noise * (click1 + click2 * 0.8) * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                out[i] = s
            }
            return out
        }

        /**
         * Pure, deterministic procedural synthesizer for pack-aware UI interaction cues.
         * Output is normalized mono 16-bit PCM scaled dynamically by [SoundPool.play].
         */
        internal fun synthesizeInteractionPcm(
            sound: UiInteractionSound,
            profile: UiAudioProfile,
        ): ShortArray = when (sound) {
            UiInteractionSound.BUTTON_TAP -> synthesizeStepCue(
                profile = profile,
                baseFreqHz = profileBaseFreq(profile, 660.0),
                endFreqHz = profileBaseFreq(profile, 610.0),
                durSec = 0.024,
                gain = 0.30f,
                decay = 95.0,
            )

            UiInteractionSound.TOGGLE_ON -> synthesizeDualCue(
                profile = profile,
                f1 = profileBaseFreq(profile, 520.0),
                f2 = profileBaseFreq(profile, 780.0),
                d1 = 0.020,
                d2 = 0.032,
                gain = 0.32f,
            )

            UiInteractionSound.TOGGLE_OFF -> synthesizeDualCue(
                profile = profile,
                f1 = profileBaseFreq(profile, 720.0),
                f2 = profileBaseFreq(profile, 460.0),
                d1 = 0.020,
                d2 = 0.030,
                gain = 0.28f,
            )

            UiInteractionSound.SELECTION_TICK -> synthesizeStepCue(
                profile = profile,
                baseFreqHz = profileBaseFreq(profile, 920.0),
                endFreqHz = profileBaseFreq(profile, 980.0),
                durSec = 0.018,
                gain = 0.24f,
                decay = 130.0,
            )

            UiInteractionSound.SLIDER_DETENT -> synthesizeStepCue(
                profile = profile,
                baseFreqHz = profileBaseFreq(profile, 1080.0),
                endFreqHz = profileBaseFreq(profile, 1020.0),
                durSec = 0.014,
                gain = 0.18f,
                decay = 170.0,
            )

            UiInteractionSound.TAB_SWITCH -> synthesizeDualCue(
                profile = profile,
                f1 = profileBaseFreq(profile, 587.33),
                f2 = profileBaseFreq(profile, 740.0),
                d1 = 0.022,
                d2 = 0.034,
                gain = 0.30f,
            )

            UiInteractionSound.DRAWER_OPEN -> synthesizeStepCue(
                profile = profile,
                baseFreqHz = profileBaseFreq(profile, 440.0),
                endFreqHz = profileBaseFreq(profile, 680.0),
                durSec = 0.072,
                gain = 0.32f,
                decay = 36.0,
            )

            UiInteractionSound.DRAWER_CLOSE -> synthesizeStepCue(
                profile = profile,
                baseFreqHz = profileBaseFreq(profile, 640.0),
                endFreqHz = profileBaseFreq(profile, 390.0),
                durSec = 0.064,
                gain = 0.28f,
                decay = 42.0,
            )

            UiInteractionSound.LAYOUT_SWITCH -> synthesizePackSignature(profile)
        }

        private fun profileBaseFreq(profile: UiAudioProfile, neutralHz: Double): Double = when (profile) {
            UiAudioProfile.RETRO_CONSOLE -> neutralHz * 0.86
            UiAudioProfile.TACTICAL_SCIFI -> neutralHz * 1.18
            UiAudioProfile.GLASS_AND_AQUA -> neutralHz * 1.28
            UiAudioProfile.MINIMAL_EDITORIAL -> neutralHz * 0.78
            UiAudioProfile.NEUTRAL -> neutralHz
        }

        private fun sampleOscillator(profile: UiAudioProfile, phaseRad: Double): Double = when (profile) {
            // Band-limited pulse/square feel for CRT & classic desktop consoles.
            UiAudioProfile.RETRO_CONSOLE -> {
                sin(phaseRad) * 0.70 + sin(3.0 * phaseRad) * 0.22 + sin(5.0 * phaseRad) * 0.08
            }

            // Crisp telemetry sine + bright second harmonic for LCARS / Stargate / HUDs.
            UiAudioProfile.TACTICAL_SCIFI -> {
                sin(phaseRad) * 0.76 + sin(2.0 * phaseRad) * 0.18 + sin(3.0 * phaseRad) * 0.06
            }

            // Crystalline bell-like shimmer for Liquid Glass / Aqua / Aero.
            UiAudioProfile.GLASS_AND_AQUA -> {
                sin(phaseRad) * 0.68 + sin(2.0 * phaseRad) * 0.20 + sin(2.76 * phaseRad) * 0.12
            }

            // Warm damped percussive fundamental for Swiss Grid / Press / Editorial.
            UiAudioProfile.MINIMAL_EDITORIAL -> {
                sin(phaseRad) * 0.88 + sin(1.5 * phaseRad) * 0.12
            }

            // Clean neutral reference sine.
            UiAudioProfile.NEUTRAL -> sin(phaseRad)
        }

        private fun synthesizeStepCue(
            profile: UiAudioProfile,
            baseFreqHz: Double,
            endFreqHz: Double,
            durSec: Double,
            gain: Float,
            decay: Double,
        ): ShortArray {
            val frames = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(1)
            val out = ShortArray(frames)
            var phase = 0.0
            for (i in 0 until frames) {
                val t = i.toDouble() / SAMPLE_RATE
                val progress = i.toDouble() / frames
                val freq = baseFreqHz + (endFreqHz - baseFreqHz) * progress
                phase += 2.0 * PI * freq / SAMPLE_RATE
                val attack = minOf(1.0, t / 0.002)
                val release = minOf(1.0, (durSec - t) / 0.004).coerceAtLeast(0.0)
                val env = exp(-decay * t) * attack * release
                val sample = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                    .toInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[i] = sample
            }
            return out
        }

        private fun synthesizeDualCue(
            profile: UiAudioProfile,
            f1: Double,
            f2: Double,
            d1: Double,
            d2: Double,
            gain: Float,
        ): ShortArray {
            val n1 = (SAMPLE_RATE * d1).toInt().coerceAtLeast(1)
            val n2 = (SAMPLE_RATE * d2).toInt().coerceAtLeast(1)
            val out = ShortArray(n1 + n2)
            var phase = 0.0
            for (i in 0 until n1) {
                val t = i.toDouble() / SAMPLE_RATE
                phase += 2.0 * PI * f1 / SAMPLE_RATE
                val env = exp(-55.0 * t) * minOf(1.0, t / 0.002)
                val s = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                    .toInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[i] = s
            }
            phase = 0.0
            for (i in 0 until n2) {
                val t = i.toDouble() / SAMPLE_RATE
                phase += 2.0 * PI * f2 / SAMPLE_RATE
                val env = exp(-48.0 * t) * minOf(1.0, t / 0.002)
                val s = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                    .toInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[n1 + i] = s
            }
            return out
        }

        private fun synthesizePackSignature(profile: UiAudioProfile): ShortArray {
            val notes = when (profile) {
                UiAudioProfile.RETRO_CONSOLE -> doubleArrayOf(392.0, 523.25, 659.25)
                UiAudioProfile.TACTICAL_SCIFI -> doubleArrayOf(587.33, 880.0, 1174.66)
                UiAudioProfile.GLASS_AND_AQUA -> doubleArrayOf(523.25, 659.25, 987.77)
                UiAudioProfile.MINIMAL_EDITORIAL -> doubleArrayOf(330.0, 440.0, 523.25)
                UiAudioProfile.NEUTRAL -> doubleArrayOf(440.0, 554.37, 659.25)
            }
            val durSec = 0.125
            val frames = (SAMPLE_RATE * durSec).toInt()
            val out = ShortArray(frames)
            for (i in 0 until frames) {
                val t = i.toDouble() / SAMPLE_RATE
                val masterEnv = exp(-12.0 * t) * minOf(1.0, t / 0.004)
                var sum = 0.0
                for (k in notes.indices) {
                    val onset = k * 0.026
                    if (t >= onset) {
                        val lt = t - onset
                        val noteEnv = exp(-24.0 * lt) * minOf(1.0, lt / 0.003)
                        sum += sampleOscillator(profile, 2.0 * PI * notes[k] * lt) * noteEnv
                    }
                }
                val s = ((sum / notes.size) * masterEnv * 0.36f * 32767.0)
                    .toInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[i] = s
            }
            return out
        }
    }
}
