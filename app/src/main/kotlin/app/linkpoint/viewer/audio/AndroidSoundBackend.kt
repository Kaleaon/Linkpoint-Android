package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundFetcher
import java.io.File
import java.util.UUID

/**
 * Hybrid 3D spatial sound backend for Second Life Ogg Vorbis sound assets:
 *
 * - **Short sounds (<= 4.5s and <= 900 KB decoded PCM)**: Played via Android's low-latency
 *   [SoundPool] for instant one-shots, footsteps, clicks, and short gestures.
 * - **Long sounds (> 4.5s or > 900 KB decoded PCM — up to SL's 30s sound cap)**: Automatically
 *   played via pooled per-channel [MediaPlayer] instances with true left/right stereo panning and
 *   seamless looping, completely avoiding Android SoundPool's 1 MB decoded PCM truncation limit.
 */
class AndroidSoundBackend(context: Context, private val sounds: SoundFetcher) : SoundBackend {
    private val dir = File(context.cacheDir, "sounds").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val audioAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_STREAMS)
        .setAudioAttributes(audioAttrs)
        .build()

    /** Short sounds handed to SoundPool, LRU ordered. */
    private val samples = LinkedHashMap<UUID, Int>(32, 0.75f, true)
    private val readySamples = HashSet<Int>()
    /** Sounds that failed SoundPool load (e.g. exceeded PCM limit) and should route to MediaPlayer. */
    private val longSoundOverrides = HashSet<UUID>()

    private class Chan(val soundId: UUID, val loop: Boolean, var left: Float, var right: Float) {
        var stream = 0
        var finish: Runnable? = null
        var mediaPlayer: MediaPlayer? = null
    }

    private val channels = HashMap<Int, Chan>()

    /** Called (on any thread) when a one-shot has finished, so the scene can free the channel. */
    @Volatile var onFinished: (Int) -> Unit = {}

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            val finishedChannels = ArrayList<Int>(2)
            synchronized(lock) {
                if (status != 0) {
                    Log.w(TAG, "SoundPool could not load sample $sampleId (status $status); falling back to MediaPlayer")
                    val failedSoundId = samples.entries.firstOrNull { it.value == sampleId }?.key
                    if (failedSoundId != null) {
                        samples.remove(failedSoundId)
                        longSoundOverrides += failedSoundId
                        for ((channel, c) in channels.toMap()) {
                            if (c.stream == 0 && c.mediaPlayer == null && c.soundId == failedSoundId) {
                                startLongChannelLocked(channel, c, finishedChannels)
                            }
                        }
                    }
                } else {
                    readySamples += sampleId
                    for ((channel, c) in channels.toMap()) {
                        if (c.stream == 0 && c.mediaPlayer == null && samples[c.soundId] == sampleId) {
                            startPoolChannelLocked(channel, c, finishedChannels)
                        }
                    }
                }
            }
            for (ch in finishedChannels) onFinished(ch)
        }
    }

    override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
        val finishedChannels = ArrayList<Int>(1)
        synchronized(lock) {
            val c = Chan(soundId, loop, left, right)
            channels[channel] = c
            if (shouldUseLongPlayer(soundId)) {
                startLongChannelLocked(channel, c, finishedChannels)
            } else {
                val sample = sampleFor(soundId)
                if (sample == null) finishNowLocked(channel, c, finishedChannels)
                else if (sample in readySamples) startPoolChannelLocked(channel, c, finishedChannels)
            }
        }
        for (ch in finishedChannels) onFinished(ch)
    }

    override fun setVolume(channel: Int, left: Float, right: Float) {
        synchronized(lock) {
            val c = channels[channel] ?: return
            c.left = left
            c.right = right
            if (c.stream != 0) {
                pool.setVolume(c.stream, left, right)
            }
            c.mediaPlayer?.let { mp ->
                runCatching { mp.setVolume(left, right) }
            }
        }
    }

    override fun stop(channel: Int) {
        synchronized(lock) {
            val c = channels.remove(channel) ?: return
            stopChannelLocked(c)
        }
    }

    /** Stops everything and gives all native audio memory back; the backend cannot be used afterwards. */
    fun release() {
        synchronized(lock) {
            for (c in channels.values) stopChannelLocked(c)
            channels.clear()
            samples.clear()
            readySamples.clear()
            longSoundOverrides.clear()
            pool.release()
        }
    }

    private fun stopChannelLocked(c: Chan) {
        c.finish?.let { main.removeCallbacks(it) }
        c.finish = null
        if (c.stream != 0) {
            pool.stop(c.stream)
            c.stream = 0
        }
        c.mediaPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        c.mediaPlayer = null
    }

    private fun shouldUseLongPlayer(soundId: UUID): Boolean {
        if (soundId in longSoundOverrides) return true
        val data = sounds.peek(soundId) ?: return false
        val info = data.info
        val estPcmBytes = info.totalSamples * info.channels.coerceAtLeast(1) * 2L
        return info.durationMs > SOUNDPOOL_MAX_DURATION_MS || estPcmBytes > SOUNDPOOL_MAX_PCM_BYTES
    }

    private fun startPoolChannelLocked(channel: Int, c: Chan, finishedOut: MutableList<Int>) {
        val sample = samples[c.soundId] ?: return
        c.stream = pool.play(sample, c.left, c.right, 1, if (c.loop) -1 else 0, 1f)
        if (c.stream == 0) {
            Log.w(TAG, "SoundPool refused to play ${c.soundId}; retrying via MediaPlayer")
            startLongChannelLocked(channel, c, finishedOut)
            return
        }
        if (!c.loop) {
            val ms = (sounds.peek(c.soundId)?.info?.durationMs?.takeIf { it > 0L } ?: 3_000L) + 150L
            val r = Runnable {
                val finished = synchronized(lock) {
                    if (channels[channel] === c) {
                        channels.remove(channel)
                        true
                    } else {
                        false
                    }
                }
                if (finished) onFinished(channel)
            }
            c.finish = r
            main.postDelayed(r, ms)
        }
    }

    private fun startLongChannelLocked(channel: Int, c: Chan, finishedOut: MutableList<Int>) {
        val file = ensureDiskFile(c.soundId)
        if (file == null) {
            finishNowLocked(channel, c, finishedOut)
            return
        }
        // Cap concurrent MediaPlayer long-channels to avoid exhausting Android hardware audio codecs.
        val activeLongCount = channels.values.count { it.mediaPlayer != null }
        if (activeLongCount >= MAX_LONG_PLAYERS) {
            finishNowLocked(channel, c, finishedOut)
            return
        }
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(audioAttrs)
                setDataSource(file.absolutePath)
                isLooping = c.loop
                setVolume(c.left, c.right)
                setOnPreparedListener { readyPlayer ->
                    var failedChannel = false
                    synchronized(lock) {
                        if (channels[channel] !== c) {
                            runCatching { readyPlayer.release() }
                            return@synchronized
                        }
                        runCatching {
                            readyPlayer.setVolume(c.left, c.right)
                            readyPlayer.start()
                        }.onFailure {
                            channels.remove(channel)
                            stopChannelLocked(c)
                            failedChannel = true
                        }
                    }
                    if (failedChannel) onFinished(channel)
                }
                setOnCompletionListener {
                    if (!c.loop) {
                        val finished = synchronized(lock) {
                            if (channels[channel] === c) {
                                channels.remove(channel)
                                stopChannelLocked(c)
                                true
                            } else {
                                false
                            }
                        }
                        if (finished) onFinished(channel)
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "Long-sound MediaPlayer error $what/$extra for ${c.soundId}")
                    val finished = synchronized(lock) {
                        if (channels[channel] === c) {
                            channels.remove(channel)
                            stopChannelLocked(c)
                            true
                        } else {
                            false
                        }
                    }
                    if (finished) onFinished(channel)
                    true
                }
                prepareAsync()
            }
            c.mediaPlayer = mp
        } catch (e: Exception) {
            Log.w(TAG, "Could not start long sound ${c.soundId}: ${e.message}")
            finishNowLocked(channel, c, finishedOut)
        }
    }

    private fun finishNowLocked(channel: Int, expected: Chan, finishedOut: MutableList<Int>) {
        if (channels[channel] === expected) {
            channels.remove(channel)
            stopChannelLocked(expected)
            finishedOut += channel
        }
    }

    private fun ensureDiskFile(soundId: UUID): File? {
        val data = sounds.peek(soundId) ?: return null
        val file = File(dir, "$soundId.ogg")
        return try {
            if (!file.exists() || file.length() != data.bytes.size.toLong()) {
                file.writeBytes(data.bytes)
            }
            file
        } catch (e: Exception) {
            Log.w(TAG, "Could not cache sound $soundId to disk: ${e.message}")
            null
        }
    }

    /** The pool's id for [soundId], writing the file and starting the load the first time; null if the data is not available. */
    private fun sampleFor(soundId: UUID): Int? {
        samples[soundId]?.let { return it }
        val file = ensureDiskFile(soundId) ?: return null
        trim()
        return try {
            pool.load(file.absolutePath, 1).also { samples[soundId] = it }
        } catch (e: Exception) {
            Log.w(TAG, "Could not load sound $soundId: ${e.message}")
            null
        }
    }

    /** Keep the number of loaded samples bounded: unload the least recently used ones that are not playing. */
    private fun trim() {
        if (samples.size < MAX_SAMPLES) return
        val busy = channels.values.map { it.soundId }.toSet()
        val it = samples.entries.iterator()
        while (samples.size >= MAX_SAMPLES && it.hasNext()) {
            val (id, sample) = it.next()
            if (id in busy) continue
            pool.unload(sample)
            readySamples.remove(sample)
            it.remove()
            File(dir, "$id.ogg").delete()
        }
    }

    private companion object {
        const val TAG = "SoundBackend"
        const val MAX_STREAMS = 16
        const val MAX_SAMPLES = 48
        const val MAX_LONG_PLAYERS = 6
        const val SOUNDPOOL_MAX_DURATION_MS = 4_500L
        const val SOUNDPOOL_MAX_PCM_BYTES = 900_000L
    }
}
