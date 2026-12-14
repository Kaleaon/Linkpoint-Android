package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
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
 * Pure-Kotlin procedural local UI & viewer feedback sound engine.
 *
 * Synthesizes crisp 44.1 kHz 16-bit stereo PCM cues on demand via [AudioTrack] without requiring
 * bundled audio assets, respecting [AudioSettings.effectiveCategoryVolume] and gated through
 * [UiAudioPolicyCoordinator] for volume, foreground state, voice/call suppression, OS ringer/DND
 * preferences, and transient audio focus.
 */
class LocalUiSounds internal constructor(
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    private val policyCoordinator: UiAudioPolicyCoordinator,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val pcmPlayer: suspend (ShortArray) -> Unit = Companion::playStereoPcm,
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

    private val activeJobs: MutableSet<Job> = Collections.newSetFromMap(ConcurrentHashMap())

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
        if (!policyCoordinator.canPlay(effect, volume, userInitiated)) return
        val job = scope.launch(dispatcher) {
            val lease = policyCoordinator.acquireFocusLease(effect, volume, userInitiated) ?: return@launch
            try {
                val pcm = synthesize(effect, volume)
                pcmPlayer(pcm)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val _ = Log.w(TAG, "Local UI sound $effect failed: ${err.message}")
            } finally {
                policyCoordinator.releaseFocusLease(lease)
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
        policyCoordinator.abandonFocusOnBackground()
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

    private companion object {
        const val TAG = "LocalUiSounds"
        const val SAMPLE_RATE = 44_100
        const val TAIL_PADDING_MS = 80L

        suspend fun playStereoPcm(pcm: ShortArray) {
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
    }
}
