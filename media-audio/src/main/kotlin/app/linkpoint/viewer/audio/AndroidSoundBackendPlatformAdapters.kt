package app.linkpoint.viewer.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import app.linkpoint.core.audio.BinauralHrtfMixer

private const val STEREO_FRAME_BYTES = 4 // 2 channels * 16-bit PCM
private const val TARGET_BUFFER_FRAMES = BinauralHrtfMixer.BLOCK_FRAMES * 4 // 1024 frames ~= 23.2 ms (< 50 ms)
private const val TARGET_BUFFER_BYTES = TARGET_BUFFER_FRAMES * STEREO_FRAME_BYTES

internal class AndroidAudioTrackSink(audioAttrs: AudioAttributes) : AndroidSoundBackend.StereoAudioSink {
    private val minBufBytes = AudioTrack.getMinBufferSize(
        BinauralHrtfMixer.SAMPLE_RATE_HZ,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_16BIT,
    ).coerceAtLeast(TARGET_BUFFER_BYTES)

    private val blockBytes = BinauralHrtfMixer.BLOCK_FRAMES * STEREO_FRAME_BYTES
    private val chosenBytes = ((maxOf(minBufBytes, TARGET_BUFFER_BYTES) + blockBytes - 1) / blockBytes) * blockBytes

    override val bufferFrames: Int = chosenBytes / STEREO_FRAME_BYTES

    private val track = AudioTrack.Builder()
        .setAudioAttributes(audioAttrs)
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(BinauralHrtfMixer.SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build(),
        )
        .setBufferSizeInBytes(chosenBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .build()

    init {
        check(track.state == AudioTrack.STATE_INITIALIZED) {
            "AudioTrack failed to initialize (state=${track.state}, bufferBytes=$chosenBytes)"
        }
    }

    override fun play() {
        track.play()
    }

    override fun pauseAndFlush() {
        val _ = runCatching { track.pause() }
        val _ = runCatching { track.flush() }
    }

    override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int = track.write(pcm16Interleaved, offset, count, AudioTrack.WRITE_BLOCKING)

    override fun stopAndRelease() {
        val _ = runCatching { track.pause() }
        val _ = runCatching { track.flush() }
        val _ = runCatching { track.stop() }
        val _ = runCatching { track.release() }
    }
}

internal class AndroidPoolHandle(private val delegate: SoundPool) : AndroidSoundBackend.PoolHandle {
    override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
        delegate.setOnLoadCompleteListener { _, sampleId, status -> listener(sampleId, status) }
    }

    override fun load(path: String): Int = delegate.load(path, 1)

    override fun unload(sampleId: Int) {
        delegate.unload(sampleId)
    }

    override fun play(sampleId: Int, left: Float, right: Float, loop: Boolean): Int = delegate.play(sampleId, left, right, 1, if (loop) -1 else 0, 1f)

    override fun setVolume(streamId: Int, left: Float, right: Float) {
        delegate.setVolume(streamId, left, right)
    }

    override fun setRate(streamId: Int, rate: Float) {
        val safeRate = if (rate.isFinite()) {
            rate.coerceIn(
                app.linkpoint.core.audio.SpatialAudio.MIN_PITCH_RATIO,
                app.linkpoint.core.audio.SpatialAudio.MAX_PITCH_RATIO,
            )
        } else {
            1f
        }
        delegate.setRate(streamId, safeRate)
    }

    override fun setLoop(streamId: Int, loop: Boolean) {
        delegate.setLoop(streamId, if (loop) -1 else 0)
    }

    override fun stop(streamId: Int) {
        delegate.stop(streamId)
    }

    override fun release() {
        delegate.release()
    }
}

internal class AndroidPlayerHandle(audioAttrs: AudioAttributes) : AndroidSoundBackend.PlayerHandle {
    private val delegate = MediaPlayer().apply {
        setAudioAttributes(audioAttrs)
    }

    override fun setDataSource(path: String) {
        delegate.setDataSource(path)
    }

    override fun setLooping(loop: Boolean) {
        delegate.isLooping = loop
    }

    override fun setVolume(left: Float, right: Float) {
        delegate.setVolume(left, right)
    }

    override fun setOnPreparedListener(listener: () -> Unit) {
        delegate.setOnPreparedListener { listener() }
    }

    override fun setOnCompletionListener(listener: () -> Unit) {
        delegate.setOnCompletionListener { listener() }
    }

    override fun setOnErrorListener(listener: (what: Int, extra: Int) -> Unit) {
        delegate.setOnErrorListener { _, what, extra ->
            listener(what, extra)
            true
        }
    }

    override fun prepareAsync() {
        delegate.prepareAsync()
    }

    override fun start() {
        delegate.start()
    }

    override fun stopResetRelease() {
        val _ = runCatching { if (delegate.isPlaying) delegate.stop() }
        val _ = runCatching { delegate.reset() }
        val _ = runCatching { delegate.release() }
    }
}

internal class HandlerThreadCallbackScheduler : AndroidSoundBackend.CallbackScheduler {
    private val lock = Any()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var shutDown = false

    private fun ensureHandler(): Handler? = synchronized(lock) {
        if (shutDown) return null
        handler ?: run {
            val createdThread = HandlerThread("SoundBackendCallbacks").apply {
                isDaemon = true
                start()
            }
            val createdHandler = Handler(createdThread.looper)
            thread = createdThread
            handler = createdHandler
            createdHandler
        }
    }

    override fun post(action: Runnable) {
        val _ = ensureHandler()?.post(action)
    }

    override fun postDelayed(action: Runnable, delayMs: Long) {
        val _ = ensureHandler()?.postDelayed(action, delayMs)
    }

    override fun removeCallbacks(action: Runnable) {
        val currentHandler = synchronized(lock) { handler }
        currentHandler?.removeCallbacks(action)
    }

    override fun shutdown() {
        val currentThread = synchronized(lock) {
            if (shutDown) return
            shutDown = true
            val existing = thread
            thread = null
            handler = null
            existing
        }
        val _ = currentThread?.quitSafely()
    }
}
