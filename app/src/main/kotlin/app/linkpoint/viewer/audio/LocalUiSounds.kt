package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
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
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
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
    STEREO_TEST(UiSoundCategory.CAMERA_AND_UI),
}

/**
 * Pure, JVM-testable rate limiter preventing rapid interaction audio bursts (especially
 * slider scrubs) from clipping or saturating the low-latency playback pool.
 */
internal class UiInteractionRateLimiter(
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
 * Synthesizes crisp 44.1 kHz 16-bit stereo PCM cues without requiring bundled audio assets,
 * respecting [AudioSettings.effectiveCategoryVolume], caching pack-aware UI interaction cues and
 * dispatching them through a reusable low-latency [AudioTrack] pool so taps never allocate a new
 * [AudioTrack], while gating playback through
 * [UiAudioPolicyCoordinator] for volume, foreground state, voice/call suppression, OS ringer/DND
 * preferences, and transient audio focus.
 */
class LocalUiSounds internal constructor(
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    private val policyCoordinator: UiAudioPolicyCoordinator? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val pcmPlayer: suspend (ShortArray) -> Unit = Companion::playStereoPcm,
    private val clockMs: () -> Long = SystemClock::uptimeMillis,
    private val interactionSink: ((ShortArray, Float) -> Unit)? = null,
    private val eventSink: ((UiSoundEffect, Float) -> Unit)? = null,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        settings: StateFlow<AudioSettings>,
        isAppInForeground: () -> Boolean,
        isVoiceActive: () -> Boolean,
    ) : this(
        scope = scope,
        settings = settings,
        policyCoordinator = UiAudioPolicyCoordinator(
            context = context,
            isAppInForeground = isAppInForeground,
            isVoiceActive = isVoiceActive,
        ),
    )

    private data class CueCacheKey(
        val profile: UiAudioProfile,
        val sound: UiInteractionSound,
    )

    private class PooledTrackSlot {
        var track: AudioTrack? = null
    }

    private val activeJobs: MutableSet<Job> = Collections.newSetFromMap(ConcurrentHashMap())
    private val cueCache = ConcurrentHashMap<CueCacheKey, ShortArray>()
    private val rateLimiter = UiInteractionRateLimiter()
    private val poolSlots = Array(INTERACTION_POOL_SIZE) { PooledTrackSlot() }
    private val nextPoolIndex = AtomicInteger(0)

    fun play(
        effect: UiSoundEffect,
        userInitiated: Boolean = false,
    ) {
        val vol = if (userInitiated) {
            settings.value.effectiveUiVolume
        } else {
            settings.value.effectiveCategoryVolume(effect.category)
        }
        playWithVolume(effect, vol, userInitiated)
    }

    /**
     * Auditions a cue from Sound settings using [AudioSettings.effectiveUiVolume] so residents can
     * preview a chime even while its category is temporarily muted.
     */
    fun playPreview(effect: UiSoundEffect) {
        play(effect, userInitiated = true)
    }

    private fun playWithVolume(
        effect: UiSoundEffect,
        volume: Float,
        userInitiated: Boolean,
    ) {
        val coordinator = policyCoordinator
        if (coordinator != null) {
            if (!coordinator.canPlay(effect, volume, userInitiated)) return
        } else if (volume <= UiAudioPolicyCoordinator.MIN_VOLUME) {
            return
        }
        val sink = eventSink
        if (sink != null) {
            sink(effect, volume)
            return
        }
        val job = scope.launch(dispatcher) {
            val lease = if (coordinator != null) {
                coordinator.acquireFocusLease(effect, volume, userInitiated) ?: return@launch
            } else {
                null
            }
            try {
                val pcm = synthesize(effect, volume)
                pcmPlayer(pcm)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val _ = Log.w(TAG, "Local UI sound $effect failed: ${err.message}")
            } finally {
                if (coordinator != null && lease != null) {
                    coordinator.releaseFocusLease(lease)
                }
            }
        }
        val _ = activeJobs.add(job)
        val _ = job.invokeOnCompletion {
            val _ = activeJobs.remove(job)
        }
    }

    /**
     * Cancels any in-flight UI chimes and abandons transient audio focus immediately when the app
     * transitions to the background.
     */
    fun onAppBackgrounded() {
        val snapshot = activeJobs.toList()
        for (job in snapshot) {
            job.cancel()
        }
        policyCoordinator?.abandonFocusOnBackground()
    }

    /**
     * Dispatches a cached, pack-aware UI interaction or layout transition cue respecting
     * [AudioSettings.effectiveUiInteractionVolume], [AudioSettings.uiPackAudioThemeEnabled],
     * [UiAudioPolicyCoordinator] gates, and rate-limiting.
     */
    fun playInteraction(
        sound: UiInteractionSound,
        navChrome: NavChrome,
    ) {
        val cfg = settings.value
        val vol = cfg.effectiveUiInteractionVolume
        val coordinator = policyCoordinator
        if (coordinator != null) {
            if (!coordinator.canPlay(UiSoundEffect.CHAT_MESSAGE, vol, userInitiated = false)) return
        } else if (vol <= UiAudioPolicyCoordinator.MIN_VOLUME) {
            return
        }
        if (!rateLimiter.shouldEmit(sound, clockMs())) return
        val profile = resolveUiAudioProfile(navChrome, cfg.uiPackAudioThemeEnabled)
        val pcm = getOrSynthesizeInteractionPcm(sound, profile)
        val sink = interactionSink
        if (sink != null) {
            sink(pcm, vol)
            return
        }
        val job = scope.launch(dispatcher) {
            try {
                playPooledInteractionPcm(pcm, vol)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val _ = Log.w(TAG, "UI interaction sound $sound ($profile) failed: ${err.message}")
            }
        }
        val _ = activeJobs.add(job)
        val _ = job.invokeOnCompletion {
            val _ = activeJobs.remove(job)
        }
    }

    internal fun getOrSynthesizeInteractionPcm(
        sound: UiInteractionSound,
        profile: UiAudioProfile,
    ): ShortArray = cueCache.computeIfAbsent(CueCacheKey(profile, sound)) {
        synthesizeInteractionPcm(sound, profile)
    }

    fun release() {
        for (slot in poolSlots) {
            synchronized(slot) {
                val track = slot.track
                slot.track = null
                if (track != null) {
                    val _ = runCatching { track.stop() }
                    val _ = runCatching { track.release() }
                }
            }
        }
    }

    private fun playPooledInteractionPcm(pcm: ShortArray, volume: Float) {
        val idx = (nextPoolIndex.getAndIncrement() and Int.MAX_VALUE) % poolSlots.size
        val slot = poolSlots[idx]
        synchronized(slot) {
            val track = ensurePoolTrack(slot) ?: return
            val clampedVol = volume.coerceIn(0f, 1f)
            val _ = track.setVolume(clampedVol)
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
                track.flush()
            }
            track.play()
            val _ = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    private fun ensurePoolTrack(slot: PooledTrackSlot): AudioTrack? {
        val existing = slot.track
        if (existing != null && existing.state == AudioTrack.STATE_INITIALIZED) {
            return existing
        }
        if (existing != null) {
            val _ = runCatching { existing.release() }
            slot.track = null
        }
        val minBytes = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(0)
        val bufferBytes = maxOf(minBytes, INTERACTION_POOL_BUFFER_BYTES)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val created = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferBytes)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            val _ = runCatching { created.release() }
            return null
        }
        slot.track = created
        return created
    }

    internal fun synthesize(effect: UiSoundEffect, volume: Float): ShortArray {
        val gain = (volume * 0.45f).coerceIn(0f, 0.7f)
        return when (effect) {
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
            UiSoundEffect.STEREO_TEST -> stereoPanTest(gain)
        }
    }

    private fun singleTone(freqHz: Double, durSec: Double, gain: Float, decay: Double = 22.0): ShortArray {
        val frames = (SAMPLE_RATE * durSec).toInt().coerceAtLeast(1)
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-decay * t) * minOf(1.0, t / 0.004)
            val s = (sin(2.0 * PI * freqHz * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun twoToneChime(f1: Double, f2: Double, d1: Double, d2: Double, gain: Float): ShortArray {
        val n1 = (SAMPLE_RATE * d1).toInt()
        val n2 = (SAMPLE_RATE * d2).toInt()
        val out = ShortArray((n1 + n2) * 2)
        for (i in 0 until n1) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-14.0 * t) * minOf(1.0, t / 0.005)
            val s = (sin(2.0 * PI * f1 * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        for (i in 0 until n2) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-12.0 * t) * minOf(1.0, t / 0.005)
            val s = (sin(2.0 * PI * f2 * t) * env * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            val idx = (n1 + i) * 2
            out[idx] = s
            out[idx + 1] = s
        }
        return out
    }

    private fun chordSweep(freqs: DoubleArray, durSec: Double, gain: Float): ShortArray {
        val frames = (SAMPLE_RATE * durSec).toInt()
        val out = ShortArray(frames * 2)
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
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    private fun shutterClick(gain: Float): ShortArray {
        val frames = (SAMPLE_RATE * 0.075).toInt()
        val out = ShortArray(frames * 2)
        var rng = 0x5A17C311
        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            rng = rng * 1664525 + 1013904223
            val noise = ((rng ushr 16) and 0xFFFF) / 32768.0 - 1.0
            val click1 = exp(-180.0 * t)
            val click2 = if (t > 0.032) exp(-160.0 * (t - 0.032)) else 0.0
            val s = (noise * (click1 + click2 * 0.8) * gain * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    /** Plays a warm tone that pans cleanly from Left -> Center -> Right so users can verify stereo spatial audio. */
    private fun stereoPanTest(gain: Float): ShortArray {
        val frames = (SAMPLE_RATE * 0.70).toInt()
        val out = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / frames
            val freq = 440.0 + 220.0 * progress
            val env = minOf(1.0, t / 0.02) * minOf(1.0, (0.70 - t) / 0.08)
            val wave = sin(2.0 * PI * freq * t) * env * gain * 32767.0
            val leftW = (1.0 - progress).coerceIn(0.0, 1.0)
            val rightW = progress.coerceIn(0.0, 1.0)
            out[i * 2] = (wave * leftW).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (wave * rightW).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    companion object {
        private const val TAG = "LocalUiSounds"
        internal const val SAMPLE_RATE = 44_100
        private const val TAIL_PADDING_MS = 80L
        private const val INTERACTION_POOL_SIZE = 3
        private const val INTERACTION_POOL_BUFFER_BYTES = SAMPLE_RATE * 4 / 5 // 200 ms stereo 16-bit

        private suspend fun playStereoPcm(pcm: ShortArray) {
            val byteLen = pcm.size * 2
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(byteLen)
                .build()
            try {
                val written = track.write(pcm, 0, pcm.size)
                if (written <= 0) return
                track.play()
                val durationMs = (pcm.size / 2) * 1000L / SAMPLE_RATE
                delay(durationMs + TAIL_PADDING_MS)
            } finally {
                val _ = runCatching { track.stop() }
                val _ = runCatching { track.release() }
            }
        }

        /**
         * Pure, deterministic procedural synthesizer for pack-aware UI interaction cues.
         * Output is normalized stereo 16-bit PCM scaled for hardware [AudioTrack.setVolume].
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
            val out = ShortArray(frames * 2)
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
                out[i * 2] = sample
                out[i * 2 + 1] = sample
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
            val out = ShortArray((n1 + n2) * 2)
            var phase = 0.0
            for (i in 0 until n1) {
                val t = i.toDouble() / SAMPLE_RATE
                phase += 2.0 * PI * f1 / SAMPLE_RATE
                val env = exp(-55.0 * t) * minOf(1.0, t / 0.002)
                val s = (sampleOscillator(profile, phase) * env * gain * 32767.0)
                    .toInt()
                    .coerceIn(-32767, 32767)
                    .toShort()
                out[i * 2] = s
                out[i * 2 + 1] = s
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
                val idx = (n1 + i) * 2
                out[idx] = s
                out[idx + 1] = s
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
            val out = ShortArray(frames * 2)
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
                out[i * 2] = s
                out[i * 2 + 1] = s
            }
            return out
        }
    }
}
