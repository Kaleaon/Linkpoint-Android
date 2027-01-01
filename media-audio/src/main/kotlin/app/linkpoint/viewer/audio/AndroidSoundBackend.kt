package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import app.linkpoint.core.audio.AcousticEnvironmentState
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.ChannelSpatialState
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SpatialSourcePose
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

/**
 * 3D spatial sound backend for Second Life Ogg Vorbis sound assets.
 *
 * Primary path (binaural HRTF engine):
 * - Decodes cached `.ogg` assets to mono 44.1 kHz PCM buffers off-thread on [ioExecutor] with an
 *   in-memory LRU PCM cache (falling back to staged `.ogg` files after `SoundFetcher.trimMemory()`).
 * - Mixes up to 16 simultaneous 3D sources through [BinauralHrtfMixer] (Woodworth-Schlosberg ITD,
 *   Brown-Duda KEMAR head-shadow IIR, pinna elevation/front-back cues, and optional Android 13+
 *   [AndroidHeadTracker] orientation deltas) into a single low-latency stereo `AudioTrack`.
 * - Works on all headphones regardless of Android Spatializer support.
 *
 * Fallback path (legacy `SoundPool` + `MediaPlayer`):
 * - Used automatically if `AudioTrack` fails to initialize on a device, or when constructed via the
 *   legacy test constructor with [poolFactory]/[playerFactory].
 *
 * Concurrency & threading contract:
 * - [lock] guards ONLY in-memory state (channel maps, LRU sample/PCM tables, staging sets, release flag).
 * - [onFinished], disk writes (atomic `.tmp` -> `.ogg`), file deletions, PCM decodes, and
 *   `MediaPlayer`/`AudioTrack` teardowns NEVER run inside `synchronized(lock)`.
 * - Callbacks and timers never bind to the Android main looper.
 */
class AndroidSoundBackend private constructor(
    @Volatile internal var dir: File,
    internal val sounds: SoundFetcher,
    private val poolFactory: (() -> PoolHandle)?,
    private val playerFactory: (() -> PlayerHandle)?,
    internal val pcmDecoder: PcmDecoder?,
    internal val audioSinkFactory: (() -> StereoAudioSink)?,
    internal val headTrackerFactory: (((Float, Float, Float, Float) -> Unit) -> HeadTrackerHandle)?,
    internal val callbackScheduler: CallbackScheduler,
    internal val ioExecutor: ExecutorService,
    private val shutdownIoExecutorOnRelease: Boolean,
    internal val spatializerMonitor: SpatializerMonitor = UnsupportedSpatializerMonitor(),
    internal val spatialAudioEngine: SpatialAudioEngine = NoOpSpatialAudioEngine(),
    maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
    internal val maxStagedBytes: Long = DEFAULT_MAX_STAGED_BYTES,
    maxBinauralSources: Int = MAX_STREAMS,
) : SoundBackend {
    @Volatile
    private var totalMaxPcmCacheBytesLimit: Long = maxPcmCacheBytes.coerceAtLeast(MIN_PCM_CACHE_BYTES)

    @Volatile
    var maxPcmCacheBytesLimit: Long = partitionPcmCacheBudget(
        totalMaxPcmCacheBytes = maxPcmCacheBytes,
        hasSpatialEngine = spatialAudioEngine.maxVoices > 0,
    ).first

    @Volatile
    internal var maxSamplesLimit: Int = computeMaxSamplesLimit(totalMaxPcmCacheBytesLimit)
        private set

    val maxPcmCacheBytes: Long get() = totalMaxPcmCacheBytesLimit

    interface PoolHandle {
        fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit)
        fun load(path: String): Int
        fun unload(sampleId: Int)
        fun play(sampleId: Int, left: Float, right: Float, loop: Boolean): Int
        fun setVolume(streamId: Int, left: Float, right: Float)
        fun setRate(streamId: Int, rate: Float) = Unit
        fun setLoop(streamId: Int, loop: Boolean) = Unit
        fun stop(streamId: Int)
        fun release()
    }

    interface PlayerHandle {
        fun setDataSource(path: String)
        fun setLooping(loop: Boolean)
        fun setVolume(left: Float, right: Float)
        fun setOnPreparedListener(listener: () -> Unit)
        fun setOnCompletionListener(listener: () -> Unit)
        fun setOnErrorListener(listener: (what: Int, extra: Int) -> Unit)
        fun prepareAsync()
        fun start()
        fun stopResetRelease()
    }

    interface CallbackScheduler {
        fun post(action: Runnable)
        fun postDelayed(action: Runnable, delayMs: Long)
        fun removeCallbacks(action: Runnable)
        fun shutdown()
    }

    internal fun interface PcmDecoder {
        fun decode(bytes: ByteArray?, stagedFile: File?): FloatArray?
    }

    internal interface StereoAudioSink {
        val bufferFrames: Int
        fun play()
        fun pauseAndFlush()
        fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int
        fun stopAndRelease()
    }

    internal interface HeadTrackerHandle {
        fun start()
        fun recenter()
        fun stop()
    }

    /**
     * Non-blocking listener invoked on the `THREAD_PRIORITY_URGENT_AUDIO` binaural render loop
     * with each freshly mixed 256-frame 44.1 kHz 16-bit stereo PCM block before `sink.write`.
     * Implementations MUST NOT allocate or block.
     */
    fun interface PcmTapSink {
        fun onPcmBlock(
            pcm16Interleaved: ShortArray,
            offset: Int,
            sampleCount: Int,
        )
    }

    /** Production constructor: binaural HRTF mixer over a single stereo AudioTrack with optional API 33+ HeadTracker. */
    constructor(
        context: Context,
        sounds: SoundFetcher,
        cacheDir: File = File(context.cacheDir, "sounds"),
        maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
        headTrackingHub: HeadTrackingHub? = null,
        maxBinauralSources: Int = MAX_STREAMS,
    ) : this(
        context = context,
        dir = cacheDir,
        sounds = sounds,
        audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        spatializerMonitor = createPlatformSpatializerMonitor(context),
        spatialAudioEngine = createPlatformSpatialAudioEngine(
            maxPcmCacheBytes = partitionPcmCacheBudget(
                totalMaxPcmCacheBytes = maxPcmCacheBytes,
                hasSpatialEngine = true,
            ).second,
        ),
        maxPcmCacheBytes = maxPcmCacheBytes,
        headTrackingHub = headTrackingHub,
        maxBinauralSources = maxBinauralSources,
    )

    private constructor(
        context: Context,
        dir: File,
        sounds: SoundFetcher,
        audioAttrs: AudioAttributes,
        spatializerMonitor: SpatializerMonitor,
        spatialAudioEngine: SpatialAudioEngine,
        maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
        headTrackingHub: HeadTrackingHub? = null,
        maxBinauralSources: Int = MAX_STREAMS,
    ) : this(
        dir = dir,
        sounds = sounds,
        poolFactory = {
            AndroidPoolHandle(
                SoundPool.Builder()
                    .setMaxStreams(MAX_STREAMS)
                    .setAudioAttributes(audioAttrs)
                    .build(),
            )
        },
        playerFactory = { AndroidPlayerHandle(audioAttrs) },
        pcmDecoder = PcmDecoder { bytes, stagedFile -> OggVorbisPcmDecoder.decode(bytes, stagedFile) },
        audioSinkFactory = { AndroidAudioTrackSink(audioAttrs) },
        headTrackerFactory = { onDelta ->
            headTrackingHub?.asSoundBackendHandle(onDelta = onDelta)
                ?: AndroidHeadTracker(context.applicationContext, onDelta)
        },
        callbackScheduler = HandlerThreadCallbackScheduler(),
        ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "SoundBackendIO").apply { isDaemon = true }
        },
        shutdownIoExecutorOnRelease = true,
        spatializerMonitor = spatializerMonitor,
        spatialAudioEngine = spatialAudioEngine,
        maxPcmCacheBytes = maxPcmCacheBytes,
        maxBinauralSources = maxBinauralSources,
    )

    /** Legacy SoundPool/MediaPlayer constructor retained for fallback, spatializer, & lock-order unit tests. */
    constructor(
        dir: File,
        sounds: SoundFetcher,
        poolFactory: () -> PoolHandle,
        playerFactory: () -> PlayerHandle,
        callbackScheduler: CallbackScheduler,
        ioExecutor: ExecutorService,
        shutdownIoExecutorOnRelease: Boolean = true,
        spatializerMonitor: SpatializerMonitor = UnsupportedSpatializerMonitor(),
        spatialAudioEngine: SpatialAudioEngine = NoOpSpatialAudioEngine(),
        maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
        maxStagedBytes: Long = DEFAULT_MAX_STAGED_BYTES,
    ) : this(
        dir = dir,
        sounds = sounds,
        poolFactory = poolFactory,
        playerFactory = playerFactory,
        pcmDecoder = null,
        audioSinkFactory = null,
        headTrackerFactory = null,
        callbackScheduler = callbackScheduler,
        ioExecutor = ioExecutor,
        shutdownIoExecutorOnRelease = shutdownIoExecutorOnRelease,
        spatializerMonitor = spatializerMonitor,
        spatialAudioEngine = spatialAudioEngine,
        maxPcmCacheBytes = maxPcmCacheBytes,
        maxStagedBytes = maxStagedBytes,
    )

    /** Binaural HRTF constructor with injectable decoder, AudioTrack sink, and head tracker for unit tests. */
    internal constructor(
        dir: File,
        sounds: SoundFetcher,
        pcmDecoder: PcmDecoder,
        audioSinkFactory: () -> StereoAudioSink,
        headTrackerFactory: ((Float, Float, Float, Float) -> Unit) -> HeadTrackerHandle,
        callbackScheduler: CallbackScheduler,
        ioExecutor: ExecutorService,
        shutdownIoExecutorOnRelease: Boolean = true,
        spatializerMonitor: SpatializerMonitor = UnsupportedSpatializerMonitor(),
        spatialAudioEngine: SpatialAudioEngine = NoOpSpatialAudioEngine(),
        maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
        maxStagedBytes: Long = DEFAULT_MAX_STAGED_BYTES,
        maxBinauralSources: Int = MAX_STREAMS,
    ) : this(
        dir = dir,
        sounds = sounds,
        poolFactory = null,
        playerFactory = null,
        pcmDecoder = pcmDecoder,
        audioSinkFactory = audioSinkFactory,
        headTrackerFactory = headTrackerFactory,
        callbackScheduler = callbackScheduler,
        ioExecutor = ioExecutor,
        shutdownIoExecutorOnRelease = shutdownIoExecutorOnRelease,
        spatializerMonitor = spatializerMonitor,
        spatialAudioEngine = spatialAudioEngine,
        maxPcmCacheBytes = maxPcmCacheBytes,
        maxStagedBytes = maxStagedBytes,
        maxBinauralSources = maxBinauralSources,
    )

    internal val lock = Any()
    private val isOnIoExecutorThread = ThreadLocal<Boolean>()

    @Volatile private var lastIoWorkerThread: Thread? = null
    internal val renderWakeLock = ReentrantLock()
    internal val renderWakeCondition = renderWakeLock.newCondition()
    internal val renderStopped = AtomicBoolean(false)
    internal val renderSuspended = AtomicBoolean(false)
    internal val renderSinkPaused = AtomicBoolean(false)
    internal val pcmTapSink = AtomicReference<PcmTapSink?>(null)
    internal val renderThreadParked = AtomicBoolean(false)
    internal val renderThreadIdleParked = AtomicBoolean(false)
    internal val renderLoopIterations = AtomicInteger(0)

    @Volatile internal var onRenderThreadParked: (() -> Unit)? = null

    @Volatile internal var onRenderThreadIdleParked: (() -> Unit)? = null

    @Volatile internal var onSinkRecoveryBackoff: ((Long) -> Unit)? = null

    @Volatile internal var binauralEnabled = pcmDecoder != null && audioSinkFactory != null

    @Volatile internal var pool: PoolHandle? = null
    internal var released = false
    internal var suspended = false
    internal var binauralEngineStartAttempted = false
    internal var legacyPoolInitRequested = false
    internal var gridGeneration = 0L
    internal var pendingClearGeneration: Long? = null

    // ---- Binaural HRTF engine state ----
    internal val mixer: BinauralHrtfMixer? = if (binauralEnabled) {
        BinauralHrtfMixer(
            sampleRateHz = BinauralHrtfMixer.SAMPLE_RATE_HZ,
            // Reserve bounded slot capacity once; the current device tier limits active mixing,
            // not how far the user can increase the source limit later.
            maxSources = MAX_STREAMS,
        ).also {
            it.setActiveSourceLimit(maxBinauralSources.coerceIn(1, MAX_STREAMS))
        }
    } else {
        null
    }
    internal var headTracker: HeadTrackerHandle? = null
    internal var audioSink: StereoAudioSink? = null
    internal var renderThread: Thread? = null

    /** Decoded mono 44.1 kHz PCM buffers, LRU ordered. */
    internal val pcmCache = LinkedHashMap<UUID, FloatArray>(32, 0.75f, true)
    internal var pcmCacheBytes = 0L

    /** Sound IDs currently being decoded to mono PCM on [ioExecutor]. */
    internal val decodingPcm = HashSet<UUID>()

    // ---- Legacy SoundPool / MediaPlayer fallback state ----

    /** Short sounds handed to SoundPool, LRU ordered. */
    internal val samples = LinkedHashMap<UUID, Int>(32, 0.75f, true)
    internal val readySamples = HashSet<Int>()

    /** Short sound IDs currently staging to disk or awaiting SoundPool.load on the callback thread. */
    internal val stagingSamples = HashSet<UUID>()

    /** Sample IDs whose load-complete failure fired synchronously before load() returned. */
    internal val failedLoadSamples = HashSet<Int>()

    /** Sounds that failed SoundPool load (e.g. exceeded PCM limit) and should route to MediaPlayer. */
    internal val longSoundOverrides = HashSet<UUID>()

    /** Staged `.ogg` files on disk across spatial, SoundPool, and MediaPlayer paths, LRU ordered. */
    internal val stagedFiles = LinkedHashMap<UUID, Long>(64, 0.75f, true)
    internal var stagedBytesTotal = 0L
    internal var scannedStagedDir: File? = null

    internal class Chan(
        val id: Int,
        val soundId: UUID,
        var loop: Boolean,
        var left: Float,
        var right: Float,
        val nonSpatial: Boolean = false,
    ) {
        var pose: SpatialSourcePose? = null
        var binauralActive = false
        var stream = 0
        var finish: Runnable? = null
        var mediaPlayer: PlayerHandle? = null
        var longReserved = false
        var spatialReserved = false
        var spatialActive = false
        var spatialState: ChannelSpatialState? = null
    }

    internal class DetachedResources {
        val binauralStops = ArrayList<Int>()
        val finishes = ArrayList<Runnable>()
        val streams = ArrayList<Int>()
        val players = ArrayList<PlayerHandle>()
        val unloads = ArrayList<Int>()
        val deleteSoundIds = ArrayList<UUID>()
        var deleteGeneration: Long = -1L
        var deleteDir: File? = null
        val spatialChannels = ArrayList<Int>()
    }

    internal class SpatialStageRequest(
        val channel: Int,
        val chan: Chan,
        val soundId: UUID,
        val bytes: ByteArray?,
        val generation: Long,
        val targetDir: File,
    )

    internal class BinauralStartRequest(
        val channel: Int,
        val chan: Chan,
        val pcm: FloatArray,
    )

    internal class PcmDecodeRequest(
        val soundId: UUID,
        val bytes: ByteArray?,
        val generation: Long,
        val targetDir: File,
    )

    internal class PoolPlayRequest(
        val channel: Int,
        val chan: Chan,
        val sampleId: Int,
    )

    internal class ShortStageRequest(
        val soundId: UUID,
        val bytes: ByteArray?,
        val generation: Long,
        val targetDir: File,
    )

    internal class LongStageRequest(
        val channel: Int,
        val chan: Chan,
        val soundId: UUID,
        val bytes: ByteArray?,
        val generation: Long,
        val targetDir: File,
    )

    internal val channels = HashMap<Int, Chan>()

    @Volatile internal var lastListener: Listener? = null

    /** Live Android Spatializer and earbud head-tracking status. */
    val spatializerStatus: StateFlow<SpatializerStatus>
        get() = spatializerMonitor.status

    /** Enable or disable head-tracked multichannel spatial audio routing (falls back to stereo when false). */
    fun setSpatialAudioEnabled(enabled: Boolean) {
        spatializerMonitor.setUserPreferenceEnabled(enabled)
    }

    /** Enable or disable underwater/indoor/weather post-mix DSP in the binaural HRTF mixer. */
    fun setEnvironmentAcousticsEnabled(enabled: Boolean) {
        if (binauralEnabled) {
            mixer?.setEnvironmentAcousticsEnabled(enabled)
        }
    }

    /** Caps active binaural source slots without recreating the mixer or audio render thread. */
    fun setMaxBinauralSources(maxSources: Int) {
        if (binauralEnabled) {
            mixer?.setActiveSourceLimit(maxSources)
        }
    }

    internal val maxBinauralSourcesLimit: Int
        get() = mixer?.currentActiveSourceLimit ?: 0

    /** Called (on any thread) when a one-shot has finished, so the scene can free the channel. */
    @Volatile var onFinished: (Int) -> Unit = {}

    /** Called (on any thread) when a looping channel wraps from the end of its buffer back to the start. */
    @Volatile var onLoopWrapped: (Int) -> Unit = {}

    override fun setOnLoopWrapped(listener: (Int) -> Unit): Boolean {
        onLoopWrapped = listener
        return binauralEnabled || spatialAudioEngine.maxVoices > 0
    }

    init {
        spatialAudioEngine.setOnVoiceFinished { onSpatialVoiceFinished(it) }
        spatialAudioEngine.setOnVoiceLoopWrapped { onSpatialVoiceLoopWrapped(it) }
        spatializerMonitor.setOnActiveChanged { onSpatializerActiveChanged(it) }
        if (binauralEnabled && mixer != null) {
            mixer.onChannelFinished = { onBinauralChannelFinished(it) }
            mixer.onChannelLoopWrapped = { onBinauralChannelLoopWrapped(it) }
        }
    }

    /**
     * Attach a non-blocking PCM tap sink receiving each mixed 44.1 kHz stereo block from
     * [BinauralRenderLoop]. Closing the returned handle detaches this sink without affecting
     * any newer tap that may have replaced it.
     */
    fun attachPcmTap(sink: PcmTapSink): AutoCloseable {
        pcmTapSink.set(sink)
        ensureBinauralEngineStarted()
        return AutoCloseable {
            val _ = pcmTapSink.compareAndSet(sink, null)
        }
    }

    override fun suspend() = suspendInternal()

    override fun resume() = resumeInternal()

    internal fun ensureLegacySoundPoolInitAsync() {
        val shouldInit = synchronized(lock) {
            if (released || legacyPoolInitRequested || poolFactory == null) {
                false
            } else {
                legacyPoolInitRequested = true
                true
            }
        }
        if (shouldInit) {
            initLegacySoundPoolAsync()
        }
    }

    private fun initLegacySoundPoolAsync() {
        val factory = poolFactory ?: return
        callbackScheduler.post {
            if (synchronized(lock) { released }) return@post
            val created = runCatching { factory() }.getOrElse { e ->
                Log.w(TAG, "Could not initialize SoundPool: ${e.message}")
                return@post
            }
            created.setOnLoadCompleteListener(::onPoolLoadComplete)
            val releaseImmediately = synchronized(lock) {
                if (released) {
                    true
                } else {
                    pool = created
                    false
                }
            }
            if (releaseImmediately) {
                val _ = runCatching { created.release() }
            }
        }
    }

    override fun setListenerPose(listener: Listener) {
        lastListener = listener
        if (binauralEnabled) {
            mixer?.setListenerPose(listener)
        }
    }

    override fun setAcousticEnvironment(environment: AcousticEnvironmentState) {
        if (binauralEnabled) {
            mixer?.setAcousticEnvironment(environment)
        }
    }

    override fun setChannelSpatial(channel: Int, spatial: ChannelSpatialState) {
        val forwardToSpatial =
            synchronized(lock) {
                if (released || suspended) return
                val c = channels[channel] ?: return
                if (c.nonSpatial) return
                c.spatialState = spatial
                c.spatialActive
            }
        if (forwardToSpatial) {
            spatialAudioEngine.updateSpatial(channel, spatial)
        }
    }

    override fun setSourcePose(channel: Int, pose: SpatialSourcePose) {
        val safeRate = if (pose.pitchRatio.isFinite()) {
            pose.pitchRatio.coerceIn(
                app.linkpoint.core.audio.SpatialAudio.MIN_PITCH_RATIO,
                app.linkpoint.core.audio.SpatialAudio.MAX_PITCH_RATIO,
            )
        } else {
            1f
        }
        var updateMixer = false
        var legacyStream = 0
        synchronized(lock) {
            if (released || suspended) return
            val c = channels[channel] ?: return
            if (c.nonSpatial) return
            c.pose = pose
            updateMixer = binauralEnabled && c.binauralActive
            legacyStream = c.stream
        }
        if (updateMixer) {
            mixer?.updateSourcePose(channel, pose)
        }
        if (legacyStream != 0) {
            pool?.let { activePool -> val _ = runCatching { activePool.setRate(legacyStream, safeRate) } }
        }
    }

    override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
        play(channel, soundId, loop, left, right, nonSpatial = false)
    }

    override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float, nonSpatial: Boolean) {
        if (binauralEnabled && mixer != null) {
            playBinaural(channel, soundId, loop, left, right, nonSpatial)
            return
        }
        playLegacy(channel, soundId, loop, left, right, nonSpatial)
    }

    fun updateCacheLimits(maxPcmCacheBytes: Long) {
        val clampedTotal = maxPcmCacheBytes.coerceAtLeast(MIN_PCM_CACHE_BYTES)
        val (binauralLimit, spatialLimit) = partitionPcmCacheBudget(
            totalMaxPcmCacheBytes = clampedTotal,
            hasSpatialEngine = spatialAudioEngine.maxVoices > 0,
        )
        val newMaxSamples = computeMaxSamplesLimit(clampedTotal)
        val detached = DetachedResources()
        synchronized(lock) {
            totalMaxPcmCacheBytesLimit = clampedTotal
            maxPcmCacheBytesLimit = binauralLimit
            maxSamplesLimit = newMaxSamples
            if (!released) {
                if (pcmCache.isNotEmpty() && pcmCacheBytes > binauralLimit) {
                    val busy = HashSet<UUID>(channels.size + decodingPcm.size)
                    for (c in channels.values) busy += c.soundId
                    busy.addAll(decodingPcm)
                    val it = pcmCache.entries.iterator()
                    while (pcmCacheBytes > binauralLimit && it.hasNext()) {
                        val (id, buf) = it.next()
                        if (id in busy) continue
                        pcmCacheBytes = (pcmCacheBytes - buf.size * 4L).coerceAtLeast(0L)
                        it.remove()
                    }
                }
                if (samples.size > newMaxSamples) {
                    evictIdleSamplesLocked(
                        targetSize = newMaxSamples,
                        detached = detached,
                        deleteStagedFiles = false,
                    )
                }
            }
        }
        cleanupDetached(detached)
        spatialAudioEngine.updateCacheLimits(spatialLimit)
    }

    /**
     * Evict idle decoded PCM buffers and idle legacy `SoundPool` samples under Android memory
     * pressure without interrupting active channels or deleting staged `.ogg` files on disk.
     * Holds [lock] only for in-memory table updates, preserves sounds referenced by active
     * [channels], [decodingPcm], or [stagingSamples], evicts least-recently-used idle entries
     * down to the lower of 50% of current cached entries/bytes and 50% of the active limit on
     * normal trim (or all idle entries on aggressive trim), and unloads evicted `SoundPool`
     * samples asynchronously off-lock on [callbackScheduler].
     */
    fun trimMemory(aggressive: Boolean) {
        val detached = DetachedResources()
        synchronized(lock) {
            if (released) return
            if (pcmCache.isNotEmpty()) {
                val busy = HashSet<UUID>(channels.size + decodingPcm.size)
                for (c in channels.values) busy += c.soundId
                busy.addAll(decodingPcm)
                val targetBytes = if (aggressive) {
                    0L
                } else {
                    minOf(pcmCacheBytes / 2L, (maxPcmCacheBytesLimit / 2L).coerceAtLeast(0L))
                }
                val it = pcmCache.entries.iterator()
                while (it.hasNext() && (aggressive || pcmCacheBytes > targetBytes)) {
                    val (id, buf) = it.next()
                    if (id in busy) continue
                    pcmCacheBytes = (pcmCacheBytes - buf.size * 4L).coerceAtLeast(0L)
                    it.remove()
                }
            }
            if (samples.isNotEmpty()) {
                val targetSamples = if (aggressive) {
                    0
                } else {
                    minOf(samples.size / 2, maxSamplesLimit / 2)
                }
                evictIdleSamplesLocked(
                    targetSize = targetSamples,
                    detached = detached,
                    deleteStagedFiles = false,
                )
            }
        }
        cleanupDetached(detached)
        spatialAudioEngine.trimMemory(aggressive)
    }

    internal fun pcmCacheEntryCountForTesting(): Int = synchronized(lock) { pcmCache.size }

    internal fun pcmCacheBytesForTesting(): Long = synchronized(lock) { pcmCacheBytes }

    internal val cachedPcmCount: Int
        get() = synchronized(lock) { pcmCache.size }

    internal val cachedPcmBytes: Long
        get() = synchronized(lock) { pcmCacheBytes }

    internal fun isPcmCached(soundId: UUID): Boolean = synchronized(lock) { pcmCache.containsKey(soundId) }

    internal val cachedSampleCount: Int
        get() = synchronized(lock) { samples.size }

    internal fun isSampleCached(soundId: UUID): Boolean = synchronized(lock) { samples.containsKey(soundId) }

    internal fun playLegacy(
        channel: Int,
        soundId: UUID,
        loop: Boolean,
        left: Float,
        right: Float,
        nonSpatial: Boolean,
    ) {
        if (synchronized(lock) { released || suspended }) return
        ensureLegacySoundPoolInitAsync()
        val finishedChannels = ArrayList<Int>(1)
        val detached = DetachedResources()
        var spatialStageRequest: SpatialStageRequest? = null
        var poolPlayRequest: PoolPlayRequest? = null
        var shortStageRequest: ShortStageRequest? = null
        var longStageRequest: LongStageRequest? = null
        val useSpatial = !nonSpatial && spatializerMonitor.status.value.isActive && spatialAudioEngine.maxVoices > 0

        synchronized(lock) {
            if (released || suspended) return
            channels[channel]?.let { previous ->
                stopChannelLocked(channel, previous, detached)
            }
            val c = Chan(channel, soundId, loop, left, right, nonSpatial = nonSpatial)
            channels[channel] = c
            val activeSpatialCount =
                if (useSpatial) {
                    channels.values.count { it.spatialReserved || it.spatialActive }
                } else {
                    0
                }
            if (useSpatial && activeSpatialCount < spatialAudioEngine.maxVoices) {
                c.spatialReserved = true
                spatialStageRequest = SpatialStageRequest(channel, c, soundId, sounds.peek(soundId)?.bytes, gridGeneration, dir)
            } else if (shouldUseLongPlayerLocked(soundId)) {
                longStageRequest = reserveLongChannelLocked(channel, c, finishedChannels, detached)
            } else {
                val existingSample = samples[soundId]
                if (existingSample != null) {
                    if (existingSample in readySamples) {
                        poolPlayRequest = PoolPlayRequest(channel, c, existingSample)
                    }
                } else if (soundId !in stagingSamples) {
                    stagingSamples += soundId
                    shortStageRequest = ShortStageRequest(soundId, sounds.peek(soundId)?.bytes, gridGeneration, dir)
                }
            }
        }

        cleanupDetached(detached)
        for (ch in finishedChannels) onFinished(ch)
        spatialStageRequest?.let { scheduleSpatialStage(it) }
        poolPlayRequest?.let { startPoolChannelUnlocked(it) }
        shortStageRequest?.let { scheduleShortStage(it) }
        longStageRequest?.let { scheduleLongStage(it) }
    }

    override fun setVolume(channel: Int, left: Float, right: Float) {
        var binauralActive = false
        var stream = 0
        var player: PlayerHandle? = null
        synchronized(lock) {
            if (released || suspended) return
            val c = channels[channel] ?: return
            c.left = left
            c.right = right
            binauralActive = c.binauralActive
            stream = c.stream
            player = c.mediaPlayer
        }
        if (binauralActive) {
            mixer?.updateStereoFallback(channel, left, right)
        }
        if (stream != 0) {
            pool?.let { activePool -> val _ = runCatching { activePool.setVolume(stream, left, right) } }
        }
        player?.let { mp ->
            val _ = runCatching { mp.setVolume(left, right) }
        }
    }

    override fun setLoop(channel: Int, loop: Boolean): Boolean {
        var binauralActive = false
        var spatialActive = false
        var stream = 0
        var player: PlayerHandle? = null
        var soundId: UUID? = null
        var finishToSchedule: Runnable? = null
        var finishToCancel: Runnable? = null
        val found = synchronized(lock) {
            if (released || suspended) return false
            val c = channels[channel] ?: return false
            c.loop = loop
            binauralActive = c.binauralActive
            spatialActive = c.spatialActive
            stream = c.stream
            player = c.mediaPlayer
            soundId = c.soundId
            if (stream != 0) {
                if (!loop) {
                    if (c.finish == null) {
                        val finish = createPoolFinishRunnable(channel, c)
                        c.finish = finish
                        finishToSchedule = finish
                    }
                } else {
                    finishToCancel = c.finish
                    c.finish = null
                }
            }
            true
        }
        if (!found) return false

        if (binauralActive) {
            val _ = mixer?.setSourceLoop(channel, loop)
        }
        if (spatialActive) {
            val _ = spatialAudioEngine.setVoiceLoop(channel, loop)
        }
        if (stream != 0) {
            pool?.let { activePool -> val _ = runCatching { activePool.setLoop(stream, loop) } }
        }
        finishToCancel?.let { callbackScheduler.removeCallbacks(it) }
        val scheduledFinish = finishToSchedule
        val finishSoundId = soundId
        if (scheduledFinish != null && finishSoundId != null) {
            callbackScheduler.postDelayed(scheduledFinish, poolFinishDelayMs(finishSoundId))
        }
        player?.let { mp ->
            val _ = runCatching { mp.setLooping(loop) }
        }
        return true
    }

    override fun stop(channel: Int) {
        val detached = DetachedResources()
        synchronized(lock) {
            val c = channels.remove(channel) ?: return
            stopChannelLocked(channel, c, detached)
        }
        cleanupDetached(detached)
    }

    /**
     * Stop all active channels, unload cached PCM/SoundPool samples, recenter head tracking, and
     * optionally switch the Ogg staging directory (for per-grid isolation) or wipe staged `.ogg` files.
     */
    fun resetForGridSwitch(
        newDir: File? = null,
        clearOldDir: Boolean = false,
        awaitClear: Boolean = false,
    ) = resetForGridSwitchInternal(
        newDir = newDir,
        clearOldDir = clearOldDir,
        awaitClear = awaitClear,
    )

    fun clearStagedSounds(awaitCompletion: Boolean = true) = resetForGridSwitch(newDir = null, clearOldDir = true, awaitClear = awaitCompletion)

    /** Total bytes currently occupied by staged `.ogg` files on disk. */
    fun stagedBytesUsed(): Long {
        val currentDir = dir
        if (!currentDir.isDirectory) return 0L
        return currentDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
    }

    internal fun currentCacheDir(): File = dir

    /**
     * Reclaim oldest inactive staged `.ogg` files in the active staging directory until at least
     * [bytesToFree] bytes have been freed (or no inactive staged files remain).
     */
    fun reclaimStagedBytes(bytesToFree: Long): PurgeResult = reclaimStagedBytesInternal(bytesToFree)

    fun purgeStagedOlderThan(cutoffEpochMs: Long): PurgeResult = purgeStagedOlderThanInternal(cutoffEpochMs)

    /** Stops everything and gives all native audio memory back; the backend cannot be used afterwards. */
    fun release() {
        val detached = DetachedResources()
        val activePool: PoolHandle?
        val activeTracker: HeadTrackerHandle?
        val activeRenderThread: Thread?
        synchronized(lock) {
            if (released) return
            released = true
            suspended = false
            gridGeneration++
            pendingClearGeneration = null
            for ((ch, c) in channels) stopChannelLocked(ch, c, detached)
            channels.clear()
            pcmCache.clear()
            pcmCacheBytes = 0L
            decodingPcm.clear()
            samples.clear()
            readySamples.clear()
            stagingSamples.clear()
            failedLoadSamples.clear()
            longSoundOverrides.clear()
            stagedFiles.clear()
            stagedBytesTotal = 0L
            scannedStagedDir = null
            activePool = pool
            pool = null
            activeTracker = headTracker
            headTracker = null
            audioSink = null
            activeRenderThread = renderThread
            renderThread = null
        }

        renderStopped.set(true)
        renderSuspended.set(false)
        mixer?.stopAll()
        wakeRenderThread()
        activeTracker?.let { val _ = runCatching { it.stop() } }
        activeRenderThread?.let {
            val _ = runCatching { it.join(RENDER_JOIN_TIMEOUT_MS) }
        }

        spatializerMonitor.release()
        spatialAudioEngine.release()
        for (finish in detached.finishes) {
            callbackScheduler.removeCallbacks(finish)
        }
        if (activePool != null) {
            for (stream in detached.streams) {
                val _ = runCatching { activePool.stop(stream) }
            }
        }
        if (detached.players.isNotEmpty()) {
            releasePlayersAsync(detached.players)
        }
        if (activePool != null) {
            callbackScheduler.post {
                val _ = runCatching { activePool.release() }
            }
        }
        callbackScheduler.shutdown()
        if (shutdownIoExecutorOnRelease) {
            ioExecutor.shutdown()
        }
    }

    internal fun Chan.isAwaitingPoolLocked(): Boolean = stream == 0 && !longReserved && mediaPlayer == null && !spatialReserved && !spatialActive && !binauralActive

    internal fun stopChannelLocked(channel: Int, c: Chan, detached: DetachedResources) {
        if (c.binauralActive) {
            detached.binauralStops += channel
            c.binauralActive = false
        }
        c.finish?.let {
            detached.finishes += it
            c.finish = null
        }
        if (c.stream != 0) {
            detached.streams += c.stream
            c.stream = 0
        }
        c.mediaPlayer?.let {
            detached.players += it
            c.mediaPlayer = null
        }
        c.longReserved = false
        if (c.spatialReserved || c.spatialActive) {
            detached.spatialChannels += c.id
            c.spatialReserved = false
            c.spatialActive = false
        }
    }

    internal fun shouldUseLongPlayerLocked(soundId: UUID): Boolean {
        if (soundId in longSoundOverrides) return true
        val data = sounds.peek(soundId) ?: return false
        val info = data.info
        val estPcmBytes = info.totalSamples * info.channels.coerceAtLeast(1) * 2L
        return info.durationMs > SOUNDPOOL_MAX_DURATION_MS || estPcmBytes > SOUNDPOOL_MAX_PCM_BYTES
    }

    internal fun reserveLongChannelLocked(
        channel: Int,
        c: Chan,
        finishedOut: MutableList<Int>,
        detached: DetachedResources,
    ): LongStageRequest? {
        if (c.longReserved || c.mediaPlayer != null) return null
        // Cap concurrent MediaPlayer long-channels (staging + active) to avoid exhausting hardware codecs.
        val activeLongCount = channels.values.count { it.longReserved || it.mediaPlayer != null }
        if (activeLongCount >= MAX_LONG_PLAYERS) {
            finishNowLocked(channel, c, finishedOut, detached)
            return null
        }
        c.longReserved = true
        return LongStageRequest(channel, c, c.soundId, sounds.peek(c.soundId)?.bytes, gridGeneration, dir)
    }

    private fun onPoolLoadComplete(sampleId: Int, status: Int) {
        val finishedChannels = ArrayList<Int>(2)
        val detached = DetachedResources()
        val playRequests = ArrayList<PoolPlayRequest>(2)
        val longRequests = ArrayList<LongStageRequest>(2)

        synchronized(lock) {
            if (released) return
            if (status != 0) {
                Log.w(TAG, "SoundPool could not load sample $sampleId (status $status); falling back to MediaPlayer")
                val failedSoundId = samples.entries.firstOrNull { it.value == sampleId }?.key
                if (failedSoundId != null) {
                    samples.remove(failedSoundId)
                    readySamples.remove(sampleId)
                    longSoundOverrides += failedSoundId
                    for ((channel, c) in channels.toMap()) {
                        if (c.isAwaitingPoolLocked() && c.soundId == failedSoundId) {
                            reserveLongChannelLocked(channel, c, finishedChannels, detached)?.let { longRequests += it }
                        }
                    }
                } else {
                    failedLoadSamples += sampleId
                }
            } else {
                readySamples += sampleId
                for ((channel, c) in channels.toMap()) {
                    if (c.isAwaitingPoolLocked() && samples[c.soundId] == sampleId) {
                        playRequests += PoolPlayRequest(channel, c, sampleId)
                    }
                }
            }
        }

        cleanupDetached(detached)
        for (ch in finishedChannels) onFinished(ch)
        for (req in playRequests) startPoolChannelUnlocked(req)
        for (req in longRequests) scheduleLongStage(req)
    }

    private fun poolFinishDelayMs(soundId: UUID): Long = (sounds.peek(soundId)?.info?.durationMs?.takeIf { it > 0L } ?: 3_000L) + 150L

    private fun createPoolFinishRunnable(channel: Int, chan: Chan): Runnable = Runnable {
        val finished = synchronized(lock) {
            if (channels[channel] === chan) {
                channels.remove(channel)
                chan.finish = null
                chan.stream = 0
                true
            } else {
                false
            }
        }
        if (finished) onFinished(channel)
    }

    internal fun startPoolChannelUnlocked(req: PoolPlayRequest) {
        val left: Float
        val right: Float
        val initialLoop: Boolean
        synchronized(lock) {
            if (released || suspended || channels[req.channel] !== req.chan) return
            if (req.chan.stream != 0 || req.chan.longReserved || req.chan.mediaPlayer != null) return
            left = req.chan.left
            right = req.chan.right
            initialLoop = req.chan.loop
        }

        val activePool = pool
        val stream = if (activePool != null) {
            runCatching { activePool.play(req.sampleId, left, right, initialLoop) }.getOrDefault(0)
        } else {
            0
        }

        if (stream == 0) {
            Log.w(TAG, "SoundPool refused to play ${req.chan.soundId}; retrying via MediaPlayer")
            val finishedChannels = ArrayList<Int>(1)
            val detached = DetachedResources()
            var longRequest: LongStageRequest? = null
            synchronized(lock) {
                if (!released && channels[req.channel] === req.chan &&
                    req.chan.stream == 0 && !req.chan.longReserved && req.chan.mediaPlayer == null
                ) {
                    longRequest = reserveLongChannelLocked(req.channel, req.chan, finishedChannels, detached)
                }
            }
            cleanupDetached(detached)
            for (ch in finishedChannels) onFinished(ch)
            longRequest?.let { scheduleLongStage(it) }
            return
        }

        var stopOrphanStream = false
        var updatedLeft = left
        var updatedRight = right
        var volumeChanged = false
        var updatedLoop = initialLoop
        var loopChanged = false
        var finishRunnable: Runnable? = null
        var initialRate = 1f
        synchronized(lock) {
            if (released || suspended || channels[req.channel] !== req.chan) {
                stopOrphanStream = true
            } else {
                req.chan.stream = stream
                if (req.chan.left != left || req.chan.right != right) {
                    updatedLeft = req.chan.left
                    updatedRight = req.chan.right
                    volumeChanged = true
                }
                if (req.chan.loop != initialLoop) {
                    updatedLoop = req.chan.loop
                    loopChanged = true
                }
                if (!req.chan.nonSpatial) {
                    val posePitch = req.chan.pose?.pitchRatio
                    if (posePitch != null && posePitch.isFinite()) {
                        initialRate = posePitch.coerceIn(
                            app.linkpoint.core.audio.SpatialAudio.MIN_PITCH_RATIO,
                            app.linkpoint.core.audio.SpatialAudio.MAX_PITCH_RATIO,
                        )
                    }
                }
                if (!req.chan.loop) {
                    val finish = createPoolFinishRunnable(req.channel, req.chan)
                    req.chan.finish = finish
                    finishRunnable = finish
                }
            }
        }

        if (stopOrphanStream) {
            activePool?.let { val _ = runCatching { it.stop(stream) } }
            return
        }
        if (volumeChanged) {
            activePool?.let { val _ = runCatching { it.setVolume(stream, updatedLeft, updatedRight) } }
        }
        if (loopChanged) {
            activePool?.let { val _ = runCatching { it.setLoop(stream, updatedLoop) } }
        }
        if (initialRate != 1f) {
            activePool?.let { val _ = runCatching { it.setRate(stream, initialRate) } }
        }
        finishRunnable?.let { finish ->
            callbackScheduler.postDelayed(finish, poolFinishDelayMs(req.chan.soundId))
        }
    }

    internal fun scheduleShortStage(req: ShortStageRequest) {
        submitIo {
            val shouldContinue = synchronized(lock) {
                !released && gridGeneration == req.generation && req.soundId in stagingSamples
            }
            if (!shouldContinue) return@submitIo

            val file = ensureDiskFile(req.soundId, req.bytes, req.targetDir, req.generation)
            if (file == null) {
                val finishedChannels = ArrayList<Int>(2)
                val detached = DetachedResources()
                synchronized(lock) {
                    if (released || gridGeneration != req.generation) return@synchronized
                    stagingSamples.remove(req.soundId)
                    for ((channel, c) in channels.toMap()) {
                        if (c.soundId == req.soundId && c.stream == 0 && !c.longReserved && c.mediaPlayer == null) {
                            finishNowLocked(channel, c, finishedChannels, detached)
                        }
                    }
                }
                cleanupDetached(detached)
                for (ch in finishedChannels) onFinished(ch)
                return@submitIo
            }

            val stillCurrent = synchronized(lock) {
                !released && gridGeneration == req.generation && req.soundId in stagingSamples
            }
            if (!stillCurrent) return@submitIo

            callbackScheduler.post {
                loadStagedSampleOnCallbackThread(req.soundId, file, req.generation)
            }
        }
    }

    private fun loadStagedSampleOnCallbackThread(soundId: UUID, file: File, expectedGeneration: Long) {
        val trimDetached = DetachedResources()
        val shouldLoad = synchronized(lock) {
            if (released || gridGeneration != expectedGeneration || soundId !in stagingSamples) {
                false
            } else if (soundId in samples || soundId in longSoundOverrides) {
                stagingSamples.remove(soundId)
                false
            } else {
                trimLocked(trimDetached)
                true
            }
        }
        if (!shouldLoad) return

        // Execute evicted unloads directly on the callback thread before loading the new sample.
        val activePool = pool
        if (activePool != null) {
            for (evictedSample in trimDetached.unloads) {
                val _ = runCatching { activePool.unload(evictedSample) }
            }
        }
        if (trimDetached.deleteSoundIds.isNotEmpty()) {
            val deleteDir = trimDetached.deleteDir
            if (deleteDir != null) {
                scheduleConditionalDeletes(trimDetached.deleteSoundIds, trimDetached.deleteGeneration, deleteDir)
            }
        }

        val sampleId = if (activePool != null) {
            try {
                activePool.load(file.absolutePath)
            } catch (e: Exception) {
                Log.w(TAG, "Could not load sound $soundId: ${e.message}")
                0
            }
        } else {
            0
        }

        val finishedChannels = ArrayList<Int>(2)
        val detached = DetachedResources()
        val playRequests = ArrayList<PoolPlayRequest>(2)
        val longRequests = ArrayList<LongStageRequest>(2)
        var unloadOrphanSample = 0

        synchronized(lock) {
            if (released || gridGeneration != expectedGeneration) {
                if (sampleId > 0) unloadOrphanSample = sampleId
                return@synchronized
            }
            stagingSamples.remove(soundId)
            if (sampleId <= 0) {
                for ((channel, c) in channels.toMap()) {
                    if (c.soundId == soundId && c.isAwaitingPoolLocked()) {
                        finishNowLocked(channel, c, finishedChannels, detached)
                    }
                }
            } else if (failedLoadSamples.remove(sampleId)) {
                readySamples.remove(sampleId)
                longSoundOverrides += soundId
                for ((channel, c) in channels.toMap()) {
                    if (c.soundId == soundId && c.isAwaitingPoolLocked()) {
                        reserveLongChannelLocked(channel, c, finishedChannels, detached)?.let { longRequests += it }
                    }
                }
            } else {
                samples[soundId] = sampleId
                if (sampleId in readySamples) {
                    for ((channel, c) in channels.toMap()) {
                        if (c.soundId == soundId && c.isAwaitingPoolLocked()) {
                            playRequests += PoolPlayRequest(channel, c, sampleId)
                        }
                    }
                }
            }
        }

        if (unloadOrphanSample > 0) {
            activePool?.let { val _ = runCatching { it.unload(unloadOrphanSample) } }
        }
        cleanupDetached(detached)
        for (ch in finishedChannels) onFinished(ch)
        for (req in playRequests) startPoolChannelUnlocked(req)
        for (req in longRequests) scheduleLongStage(req)
    }

    internal fun scheduleLongStage(req: LongStageRequest) {
        submitIo {
            val stillActive = synchronized(lock) {
                !released && !suspended && gridGeneration == req.generation && channels[req.channel] === req.chan
            }
            if (!stillActive) return@submitIo

            val file = ensureDiskFile(req.soundId, req.bytes, req.targetDir, req.generation)
            if (file == null) {
                val finishedChannels = ArrayList<Int>(1)
                val detached = DetachedResources()
                synchronized(lock) {
                    if (gridGeneration == req.generation) {
                        finishNowLocked(req.channel, req.chan, finishedChannels, detached)
                    }
                }
                cleanupDetached(detached)
                for (ch in finishedChannels) onFinished(ch)
                return@submitIo
            }

            val canPost = synchronized(lock) {
                !released && !suspended && gridGeneration == req.generation && channels[req.channel] === req.chan
            }
            if (!canPost) return@submitIo

            callbackScheduler.post {
                startLongPlayerOnCallbackThread(req.channel, req.chan, file, req.generation)
            }
        }
    }

    private fun startLongPlayerOnCallbackThread(channel: Int, c: Chan, file: File, expectedGeneration: Long) {
        val factory = playerFactory ?: return
        val left: Float
        val right: Float
        val initialLoop: Boolean
        synchronized(lock) {
            if (released || suspended || gridGeneration != expectedGeneration || channels[channel] !== c) return
            left = c.left
            right = c.right
            initialLoop = c.loop
        }

        var mp: PlayerHandle? = null
        try {
            val player = factory()
            mp = player
            player.setDataSource(file.absolutePath)
            player.setLooping(initialLoop)
            player.setVolume(left, right)
            player.setOnPreparedListener {
                var curLeft = 0f
                var curRight = 0f
                var curLoop = initialLoop
                val detached = DetachedResources()
                val shouldStart = synchronized(lock) {
                    if (released || suspended || channels[channel] !== c || c.mediaPlayer !== player) {
                        detached.players += player
                        false
                    } else {
                        curLeft = c.left
                        curRight = c.right
                        curLoop = c.loop
                        true
                    }
                }
                if (!shouldStart) {
                    cleanupDetached(detached)
                    return@setOnPreparedListener
                }
                runCatching {
                    player.setLooping(curLoop)
                    player.setVolume(curLeft, curRight)
                    player.start()
                }.onFailure {
                    val finishedChannels = ArrayList<Int>(1)
                    val failDetached = DetachedResources()
                    synchronized(lock) {
                        finishNowLocked(channel, c, finishedChannels, failDetached)
                    }
                    cleanupDetached(failDetached)
                    for (ch in finishedChannels) onFinished(ch)
                }
            }
            player.setOnCompletionListener {
                val finishedChannels = ArrayList<Int>(1)
                val detached = DetachedResources()
                synchronized(lock) {
                    if (!c.loop) {
                        finishNowLocked(channel, c, finishedChannels, detached)
                    }
                }
                cleanupDetached(detached)
                for (ch in finishedChannels) onFinished(ch)
            }
            player.setOnErrorListener { what, extra ->
                Log.w(TAG, "Long-sound MediaPlayer error $what/$extra for ${c.soundId}")
                val finishedChannels = ArrayList<Int>(1)
                val detached = DetachedResources()
                synchronized(lock) {
                    finishNowLocked(channel, c, finishedChannels, detached)
                }
                cleanupDetached(detached)
                for (ch in finishedChannels) onFinished(ch)
            }

            val attachDetached = DetachedResources()
            val attached = synchronized(lock) {
                if (released || suspended || channels[channel] !== c) {
                    attachDetached.players += player
                    false
                } else {
                    c.mediaPlayer = player
                    true
                }
            }
            if (!attached) {
                cleanupDetached(attachDetached)
                return
            }

            player.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "Could not start long sound ${c.soundId}: ${e.message}")
            val finishedChannels = ArrayList<Int>(1)
            val detached = DetachedResources()
            synchronized(lock) {
                if (mp != null && c.mediaPlayer !== mp) {
                    detached.players += mp
                }
                finishNowLocked(channel, c, finishedChannels, detached)
            }
            cleanupDetached(detached)
            for (ch in finishedChannels) onFinished(ch)
        }
    }

    internal fun finishNowLocked(
        channel: Int,
        expected: Chan,
        finishedOut: MutableList<Int>,
        detached: DetachedResources,
    ) {
        if (channels[channel] === expected) {
            channels.remove(channel)
            stopChannelLocked(channel, expected, detached)
            finishedOut += channel
        }
    }

    internal fun cleanupDetached(detached: DetachedResources) {
        if (detached.binauralStops.isNotEmpty()) {
            val activeMixer = mixer
            if (activeMixer != null) {
                for (ch in detached.binauralStops) {
                    activeMixer.stopSource(ch)
                }
            }
        }
        for (finish in detached.finishes) {
            callbackScheduler.removeCallbacks(finish)
        }
        if (detached.streams.isNotEmpty()) {
            val activePool = pool
            if (activePool != null) {
                for (stream in detached.streams) {
                    val _ = runCatching { activePool.stop(stream) }
                }
            }
        }
        if (detached.unloads.isNotEmpty()) {
            val unloads = detached.unloads.toList()
            callbackScheduler.post {
                val activePool = pool ?: return@post
                for (sampleId in unloads) {
                    val _ = runCatching { activePool.unload(sampleId) }
                }
            }
        }
        if (detached.players.isNotEmpty()) {
            releasePlayersAsync(detached.players)
        }
        if (detached.spatialChannels.isNotEmpty()) {
            for (ch in detached.spatialChannels) {
                spatialAudioEngine.stopVoice(ch)
            }
        }
        if (detached.deleteSoundIds.isNotEmpty()) {
            val deleteDir = detached.deleteDir
            if (deleteDir != null) {
                scheduleConditionalDeletes(detached.deleteSoundIds, detached.deleteGeneration, deleteDir)
            }
        }
    }

    internal fun releasePlayersAsync(players: List<PlayerHandle>) {
        val snapshot = players.toList()
        submitIo(
            task = {
                for (mp in snapshot) {
                    mp.stopResetRelease()
                }
            },
            onRejected = {
                for (mp in snapshot) {
                    mp.stopResetRelease()
                }
            },
        )
    }

    internal fun isCurrentThreadIoExecutor(): Boolean {
        val current = Thread.currentThread()
        return isOnIoExecutorThread.get() == true || current === lastIoWorkerThread
    }

    internal fun runOnIoWorker(callerThread: Thread, task: () -> Unit) {
        val current = Thread.currentThread()
        if (current !== callerThread) {
            lastIoWorkerThread = current
        }
        val wasOnIo = isOnIoExecutorThread.get() == true
        isOnIoExecutorThread.set(true)
        try {
            task()
        } finally {
            if (!wasOnIo) {
                isOnIoExecutorThread.remove()
            }
        }
    }

    internal fun submitIo(onRejected: (() -> Unit)? = null, task: () -> Unit) {
        val callerThread = Thread.currentThread()
        try {
            ioExecutor.execute {
                runOnIoWorker(callerThread, task)
            }
        } catch (_: RejectedExecutionException) {
            onRejected?.invoke()
        }
    }

    companion object {
        const val DEFAULT_MAX_PCM_CACHE_BYTES: Long = app.linkpoint.viewer.MemoryBudgetProfile.DEFAULT_SOUND_PCM_CACHE_BYTES
        const val MAX_PCM_CACHE_BYTES: Long = DEFAULT_MAX_PCM_CACHE_BYTES
        const val DEFAULT_MAX_STAGED_BYTES: Long = 32L * 1024 * 1024
        internal const val MIN_PCM_CACHE_BYTES: Long = 1024L
        const val TAG = "SoundBackend"
        const val MAX_STREAMS = 16
        const val MAX_SAMPLES = 48
        const val MAX_PCM_ENTRIES = 48
        const val MAX_LONG_PLAYERS = 6
        const val SOUNDPOOL_MAX_DURATION_MS = 4_500L
        const val SOUNDPOOL_MAX_PCM_BYTES = 900_000L

        internal const val IDLE_PAUSE_NS = 200_000_000L
        private const val RENDER_JOIN_TIMEOUT_MS = 500L
        internal const val SINK_RECOVERY_INITIAL_BACKOFF_NS = 50_000_000L
        internal const val SINK_RECOVERY_MAX_BACKOFF_NS = 1_000_000_000L
        internal const val WRITE_ERROR_RETRY_DELAY_NS = 10_000_000L

        /**
         * Derive the legacy `SoundPool` sample cache cap from [totalMaxPcmCacheBytes] using
         * [SOUNDPOOL_MAX_PCM_BYTES] per sample, clamped to `1..MAX_SAMPLES`.
         */
        fun computeMaxSamplesLimit(totalMaxPcmCacheBytes: Long): Int = (totalMaxPcmCacheBytes.coerceAtLeast(MIN_PCM_CACHE_BYTES) / SOUNDPOOL_MAX_PCM_BYTES)
            .coerceIn(1L, MAX_SAMPLES.toLong())
            .toInt()

        /**
         * Partition [totalMaxPcmCacheBytes] between the binaural (`FloatArray`, 4 bytes/sample) and
         * spatial (`ShortArray`, 2 bytes/sample) PCM caches so their combined ceiling never exceeds
         * [totalMaxPcmCacheBytes]. When no spatial engine is active (`hasSpatialEngine == false`),
         * 100% of the budget goes to binaural playback.
         */
        fun partitionPcmCacheBudget(
            totalMaxPcmCacheBytes: Long,
            hasSpatialEngine: Boolean,
        ): Pair<Long, Long> {
            val total = totalMaxPcmCacheBytes.coerceAtLeast(MIN_PCM_CACHE_BYTES)
            if (!hasSpatialEngine) return total to 0L
            val spatial = (total / 3L).coerceAtLeast(1L)
            val binaural = total - spatial
            return binaural to spatial
        }
    }
}
