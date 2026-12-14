package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.EnumMap
import java.util.EnumSet
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class UiSoundEffect {
    IM_RECEIVED,
    CHAT_MESSAGE,
    TELEPORT,
    SNAPSHOT_SHUTTER,
    FRIEND_ONLINE,
    ALERT,
    STEREO_TEST,
}

/**
 * Adapter around Android's [SoundPool] for deterministic JVM testing without native audio bindings.
 */
internal interface UiSoundPoolHandle {
    fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit)
    fun load(path: String): Int
    fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int
    fun stop(streamId: Int)
    fun release()
}

/**
 * Pure-Kotlin procedural local UI & viewer feedback sound engine.
 *
 * Synthesizes each [UiSoundEffect] once at unit gain into a 44.1 kHz 16-bit stereo WAV cached in
 * an app-private directory, loads it into a dedicated UI-only [SoundPool], and plays cues
 * non-blockingly with per-effect cooldown throttling, a concurrent stream cap, dynamic
 * [AudioSettings.effectiveUiVolume] scaling, and [UiAudioPolicyCoordinator] gating for foreground
 * state, voice/call suppression, OS ringer/DND preferences, and transient audio focus.
 */
class LocalUiSounds internal constructor(
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    private val cacheDir: File,
    private val policyCoordinator: UiAudioPolicyCoordinator? = null,
    private val poolFactory: () -> UiSoundPoolHandle = ::createAndroidUiSoundPool,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val synthesizer: (UiSoundEffect) -> ShortArray = ::synthesize,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        settings: StateFlow<AudioSettings>,
        cacheDir: File = File(context.cacheDir, "ui_sounds"),
        isAppInForeground: () -> Boolean,
        isVoiceActive: () -> Boolean,
    ) : this(
        scope = scope,
        settings = settings,
        cacheDir = cacheDir,
        policyCoordinator = UiAudioPolicyCoordinator(
            context = context,
            isAppInForeground = isAppInForeground,
            isVoiceActive = isVoiceActive,
        ),
        poolFactory = ::createAndroidUiSoundPool,
        clockMs = SystemClock::elapsedRealtime,
        ioDispatcher = Dispatchers.IO,
        synthesizer = ::synthesize,
    )

    private data class ActiveStream(
        val streamId: Int,
        val endTimeMs: Long,
    )

    private data class PlayDispatch(
        val pool: UiSoundPoolHandle,
        val effect: UiSoundEffect,
        val sampleId: Int,
        val volume: Float,
        val userInitiated: Boolean,
        val nowMs: Long,
        val backgroundGeneration: Long,
    )

    private val lock = Any()
    private var pool: UiSoundPoolHandle? = null
    private var released = false
    private var inFlightPlays = 0
    private var backgroundGeneration = 0L

    private val sampleIds = EnumMap<UiSoundEffect, Int>(UiSoundEffect::class.java)
    private val sampleToEffect = HashMap<Int, UiSoundEffect>()
    private val readySamples = HashSet<Int>()
    private val failedLoadSamples = HashSet<Int>()
    private val loadingEffects = EnumSet.noneOf(UiSoundEffect::class.java)
    private val pendingEffects = EnumMap<UiSoundEffect, Boolean>(UiSoundEffect::class.java)
    private val lastPlayedMs = EnumMap<UiSoundEffect, Long>(UiSoundEffect::class.java)
    private val activeStreams = ArrayList<ActiveStream>(MAX_UI_STREAMS)
    private val focusReleaseJobs = HashSet<Job>()

    fun play(
        effect: UiSoundEffect,
        userInitiated: Boolean = false,
    ) {
        val vol = settings.value.effectiveUiVolume
        if (!isAllowedByPolicy(effect, vol, userInitiated)) return

        val nowMs = clockMs()
        var playDispatch: PlayDispatch? = null
        var shouldStage = false

        synchronized(lock) {
            if (released) return
            val prev = lastPlayedMs[effect]
            if (prev != null && nowMs - prev < cooldownMsFor(effect)) return

            pruneExpiredStreamsLocked(nowMs)
            val existingSample = sampleIds[effect]
            val activePool = pool
            if (existingSample != null && existingSample in readySamples && activePool != null) {
                if (activeStreams.size + inFlightPlays >= MAX_UI_STREAMS) return
                inFlightPlays++
                playDispatch = PlayDispatch(
                    pool = activePool,
                    effect = effect,
                    sampleId = existingSample,
                    volume = vol,
                    userInitiated = userInitiated,
                    nowMs = nowMs,
                    backgroundGeneration = backgroundGeneration,
                )
            } else {
                pendingEffects[effect] = (pendingEffects[effect] == true) || userInitiated
                if (existingSample == null && loadingEffects.add(effect)) {
                    shouldStage = true
                }
            }
        }

        playDispatch?.let { executePlayUnlocked(it) }
        if (shouldStage) {
            stageAndLoadAsync(effect)
        }
    }

    /**
     * Stops active UI chimes, cancels pending playbacks and focus-release timers, and abandons
     * transient audio focus immediately when the app transitions to the background.
     */
    fun onAppBackgrounded() {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val jobsToCancel: List<Job>
        synchronized(lock) {
            backgroundGeneration++
            activePool = pool
            streamsToStop = activeStreams.map { it.streamId }
            activeStreams.clear()
            pendingEffects.clear()
            jobsToCancel = focusReleaseJobs.toList()
            focusReleaseJobs.clear()
        }

        for (job in jobsToCancel) {
            job.cancel()
        }
        if (activePool != null) {
            for (streamId in streamsToStop) {
                val _ = runCatching { activePool.stop(streamId) }
            }
        }
        policyCoordinator?.abandonFocusOnBackground()
    }

    /**
     * Stops active UI streams, abandons any held focus, releases the dedicated [SoundPool], and
     * ignores any subsequent [play] calls. Safe to call multiple times.
     */
    fun release() {
        val activePool: UiSoundPoolHandle?
        val streamsToStop: List<Int>
        val jobsToCancel: List<Job>
        synchronized(lock) {
            if (released) return
            released = true
            backgroundGeneration++
            activePool = pool
            pool = null
            streamsToStop = activeStreams.map { it.streamId }
            activeStreams.clear()
            jobsToCancel = focusReleaseJobs.toList()
            focusReleaseJobs.clear()
            sampleIds.clear()
            sampleToEffect.clear()
            readySamples.clear()
            failedLoadSamples.clear()
            loadingEffects.clear()
            pendingEffects.clear()
            lastPlayedMs.clear()
        }

        for (job in jobsToCancel) {
            job.cancel()
        }
        if (activePool != null) {
            for (streamId in streamsToStop) {
                val _ = runCatching { activePool.stop(streamId) }
            }
            val _ = runCatching { activePool.release() }
        }
        policyCoordinator?.abandonFocusOnBackground()
    }

    private fun isAllowedByPolicy(
        effect: UiSoundEffect,
        volume: Float,
        userInitiated: Boolean,
    ): Boolean = if (policyCoordinator != null) {
        policyCoordinator.canPlay(effect, volume, userInitiated)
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
                    if (released) {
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
                        val pendingUserInitiated = pendingEffects.remove(effect)
                        if (pendingUserInitiated != null) {
                            playDispatch = preparePendingPlayLocked(
                                activePool = activePool,
                                effect = effect,
                                sampleId = sampleId,
                                userInitiated = pendingUserInitiated,
                            )
                        }
                    }
                }
                playDispatch?.let { executePlayUnlocked(it) }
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
        duplicateToRelease?.let { unused ->
            val _ = runCatching { unused.release() }
        }
        return chosen
    }

    private fun onLoadComplete(sampleId: Int, status: Int) {
        var playDispatch: PlayDispatch? = null
        synchronized(lock) {
            if (released) return
            if (status != 0) {
                val _ = Log.w(TAG, "UI SoundPool load failed for sample $sampleId (status $status)")
                val failedEffect = sampleToEffect.remove(sampleId)
                if (failedEffect != null) {
                    val _ = sampleIds.remove(failedEffect)
                    val _ = readySamples.remove(sampleId)
                    val _ = pendingEffects.remove(failedEffect)
                } else {
                    val _ = failedLoadSamples.add(sampleId)
                }
                return
            }

            val _ = readySamples.add(sampleId)
            val effect = sampleToEffect[sampleId] ?: return
            val activePool = pool ?: return
            val pendingUserInitiated = pendingEffects.remove(effect)
            if (pendingUserInitiated != null) {
                playDispatch = preparePendingPlayLocked(
                    activePool = activePool,
                    effect = effect,
                    sampleId = sampleId,
                    userInitiated = pendingUserInitiated,
                )
            }
        }

        playDispatch?.let { executePlayUnlocked(it) }
    }

    private fun preparePendingPlayLocked(
        activePool: UiSoundPoolHandle,
        effect: UiSoundEffect,
        sampleId: Int,
        userInitiated: Boolean,
    ): PlayDispatch? {
        val vol = settings.value.effectiveUiVolume
        if (!isAllowedByPolicy(effect, vol, userInitiated)) return null
        val nowMs = clockMs()
        val prev = lastPlayedMs[effect]
        if (prev != null && nowMs - prev < cooldownMsFor(effect)) return null
        pruneExpiredStreamsLocked(nowMs)
        if (activeStreams.size + inFlightPlays >= MAX_UI_STREAMS) return null
        inFlightPlays++
        return PlayDispatch(
            pool = activePool,
            effect = effect,
            sampleId = sampleId,
            volume = vol,
            userInitiated = userInitiated,
            nowMs = nowMs,
            backgroundGeneration = backgroundGeneration,
        )
    }

    private fun executePlayUnlocked(dispatch: PlayDispatch) {
        val lease = if (policyCoordinator != null) {
            policyCoordinator.acquireFocusLease(dispatch.effect, dispatch.volume, dispatch.userInitiated)
                ?: run {
                    synchronized(lock) {
                        inFlightPlays = (inFlightPlays - 1).coerceAtLeast(0)
                    }
                    return
                }
        } else {
            null
        }

        val streamId = runCatching {
            dispatch.pool.play(dispatch.sampleId, dispatch.volume, dispatch.volume)
        }.getOrElse { err ->
            val _ = Log.w(TAG, "UI SoundPool play failed for ${dispatch.effect}: ${err.message}")
            0
        }

        var stopOrphanStream = false
        var releaseLeaseNow = false
        synchronized(lock) {
            inFlightPlays = (inFlightPlays - 1).coerceAtLeast(0)
            if (streamId <= 0) {
                releaseLeaseNow = lease != null
            } else if (released || dispatch.backgroundGeneration != backgroundGeneration) {
                stopOrphanStream = true
                releaseLeaseNow = lease != null
            } else {
                lastPlayedMs[dispatch.effect] = dispatch.nowMs
                val _ = activeStreams.add(
                    ActiveStream(
                        streamId = streamId,
                        endTimeMs = dispatch.nowMs + durationMsFor(dispatch.effect),
                    ),
                )
            }
        }

        if (stopOrphanStream) {
            val _ = runCatching { dispatch.pool.stop(streamId) }
        }
        if (releaseLeaseNow && lease != null) {
            policyCoordinator?.releaseFocusLease(lease)
            return
        }
        if (lease != null && streamId > 0) {
            scheduleFocusLeaseRelease(dispatch, lease)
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
                policyCoordinator?.releaseFocusLease(lease)
            }
        }
        val cancelImmediately = synchronized(lock) {
            if (released || dispatch.backgroundGeneration != backgroundGeneration) {
                true
            } else {
                val _ = focusReleaseJobs.add(releaseJob)
                false
            }
        }
        if (cancelImmediately) {
            releaseJob.cancel()
        } else {
            val _ = releaseJob.invokeOnCompletion {
                synchronized(lock) {
                    val _ = focusReleaseJobs.remove(releaseJob)
                }
            }
        }
    }

    private fun pruneExpiredStreamsLocked(nowMs: Long) {
        val _ = activeStreams.removeAll { it.endTimeMs <= nowMs }
    }

    private fun writeCueWav(effect: UiSoundEffect): File {
        if (!cacheDir.exists() && !cacheDir.mkdirs() && !cacheDir.isDirectory) {
            error("Unable to create UI sounds cache directory: ${cacheDir.absolutePath}")
        }
        val pcm = synthesizer(effect)
        val wavBytes = encodeStereoWav(pcm)
        val fileName = "${effect.name.lowercase(Locale.US)}.wav"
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

        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int = delegate.play(sampleId, leftVolume, rightVolume, 1, 0, 1f)

        override fun stop(streamId: Int) {
            delegate.stop(streamId)
        }

        override fun release() {
            delegate.release()
        }
    }

    internal companion object {
        const val TAG = "LocalUiSounds"
        const val SAMPLE_RATE = 44_100
        const val CHANNELS = 2
        const val BITS_PER_SAMPLE = 16
        const val WAV_HEADER_BYTES = 44
        const val MAX_UI_STREAMS = 3
        const val MIN_AUDIBLE_VOLUME = 0.001f
        const val TAIL_PADDING_MS = 80L
        private const val UNIT_BASE_GAIN = 0.45f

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

        internal fun cooldownMsFor(effect: UiSoundEffect): Long = when (effect) {
            UiSoundEffect.CHAT_MESSAGE -> 150L
            UiSoundEffect.SNAPSHOT_SHUTTER -> 150L
            UiSoundEffect.IM_RECEIVED -> 200L
            UiSoundEffect.FRIEND_ONLINE -> 250L
            UiSoundEffect.ALERT -> 250L
            UiSoundEffect.TELEPORT -> 300L
            UiSoundEffect.STEREO_TEST -> 300L
        }

        internal fun durationMsFor(effect: UiSoundEffect): Long = when (effect) {
            UiSoundEffect.IM_RECEIVED -> 290L
            UiSoundEffect.CHAT_MESSAGE -> 45L
            UiSoundEffect.TELEPORT -> 420L
            UiSoundEffect.SNAPSHOT_SHUTTER -> 75L
            UiSoundEffect.FRIEND_ONLINE -> 230L
            UiSoundEffect.ALERT -> 160L
            UiSoundEffect.STEREO_TEST -> 700L
        }

        internal fun synthesize(effect: UiSoundEffect): ShortArray {
            val gain = UNIT_BASE_GAIN
            return when (effect) {
                UiSoundEffect.IM_RECEIVED -> twoToneChime(587.33, 880.0, 0.11, 0.18, gain)
                UiSoundEffect.CHAT_MESSAGE -> singleTone(740.0, 0.045, gain * 0.55f, decay = 48.0)
                UiSoundEffect.TELEPORT -> chordSweep(doubleArrayOf(392.0, 493.88, 587.33, 783.99), 0.42, gain * 0.75f)
                UiSoundEffect.SNAPSHOT_SHUTTER -> shutterClick(gain)
                UiSoundEffect.FRIEND_ONLINE -> twoToneChime(523.25, 659.25, 0.09, 0.14, gain * 0.8f)
                UiSoundEffect.ALERT -> singleTone(260.0, 0.16, gain * 0.85f, decay = 12.0)
                UiSoundEffect.STEREO_TEST -> stereoPanTest(gain)
            }
        }

        internal fun encodeStereoWav(pcm: ShortArray): ByteArray {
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
    }
}
