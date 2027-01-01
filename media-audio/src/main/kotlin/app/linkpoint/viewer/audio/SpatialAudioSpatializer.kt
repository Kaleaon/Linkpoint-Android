package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.Spatializer
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import app.linkpoint.core.audio.ChannelSpatialState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Live status of Android 13+ Spatializer and head-tracking earbuds.
 */
data class SpatializerStatus(
    val supportedByOs: Boolean = false,
    val isAvailable: Boolean = false,
    val isEnabled: Boolean = false,
    val isHeadTrackerAvailable: Boolean = false,
    val canSpatializeMultichannel: Boolean = false,
    val userPreferenceEnabled: Boolean = true,
) {
    /**
     * True when the OS spatializer + head-tracking earbuds are ready for multichannel 5.1 audio
     * and the user has enabled Head-Tracked Spatial Audio in Audio Settings.
     */
    val isActive: Boolean
        get() =
            supportedByOs &&
                userPreferenceEnabled &&
                isAvailable &&
                isEnabled &&
                isHeadTrackerAvailable &&
                canSpatializeMultichannel
}

/**
 * Observes Android Spatializer availability, system enablement, and head-tracker connection state.
 */
interface SpatializerMonitor {
    val status: StateFlow<SpatializerStatus>

    fun setUserPreferenceEnabled(enabled: Boolean)

    fun setOnActiveChanged(listener: (Boolean) -> Unit)

    fun release()
}

/**
 * No-op [SpatializerMonitor] for pre-API 33 devices and JVM unit tests that test stereo fallback.
 */
class UnsupportedSpatializerMonitor(
    initialUserPreferenceEnabled: Boolean = true,
) : SpatializerMonitor {
    private val _status =
        MutableStateFlow(
            SpatializerStatus(
                supportedByOs = false,
                userPreferenceEnabled = initialUserPreferenceEnabled,
            ),
        )
    override val status: StateFlow<SpatializerStatus> = _status.asStateFlow()

    override fun setUserPreferenceEnabled(enabled: Boolean) {
        _status.value = _status.value.copy(userPreferenceEnabled = enabled)
    }

    override fun setOnActiveChanged(listener: (Boolean) -> Unit) = Unit

    override fun release() = Unit
}

/**
 * API 33+ (Android 13+) implementation backed by [AudioManager.getSpatializer].
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class AndroidSpatializerMonitor(
    context: Context,
    private val callbackExecutor: Executor,
    initialUserPreferenceEnabled: Boolean = true,
    private val onRelease: () -> Unit = {},
) : SpatializerMonitor {
    private val lock = Any()
    private val spatializer: Spatializer? =
        runCatching {
            val am = context.applicationContext.getSystemService(AudioManager::class.java)
            am?.spatializer
        }.getOrNull()

    private val spatialAttrs: AudioAttributes = SpatialAudioFormats.buildSpatialAudioAttributes()
    private val spatialFormat: AudioFormat = SpatialAudioFormats.buildMultichannelAudioFormat()

    private val _status = MutableStateFlow(readSnapshot(initialUserPreferenceEnabled))
    override val status: StateFlow<SpatializerStatus> = _status.asStateFlow()

    @Volatile private var onActiveChanged: (Boolean) -> Unit = {}
    private var released = false

    private val stateListener =
        object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(
                spat: Spatializer,
                enabled: Boolean,
            ) {
                refresh()
            }

            override fun onSpatializerAvailableChanged(
                spat: Spatializer,
                available: Boolean,
            ) {
                refresh()
            }
        }

    private val headTrackerRegistration: AutoCloseable? =
        spatializer?.let { spat ->
            HeadTrackerApi33.register(spat, callbackExecutor) { refresh() }
        }

    init {
        spatializer?.let { spat ->
            val _ =
                runCatching {
                    spat.addOnSpatializerStateChangedListener(callbackExecutor, stateListener)
                }.onFailure { e ->
                    Log.w(TAG, "Could not register Spatializer state listener: ${e.message}")
                }
        }
    }

    override fun setUserPreferenceEnabled(enabled: Boolean) {
        val transition: Boolean? =
            synchronized(lock) {
                if (released) return
                val prev = _status.value
                if (prev.userPreferenceEnabled == enabled) return
                val next = readSnapshot(enabled)
                _status.value = next
                if (prev.isActive != next.isActive) next.isActive else null
            }
        transition?.let { onActiveChanged(it) }
    }

    override fun setOnActiveChanged(listener: (Boolean) -> Unit) {
        onActiveChanged = listener
    }

    private fun refresh() {
        val transition: Boolean? =
            synchronized(lock) {
                if (released) return
                val prev = _status.value
                val next = readSnapshot(prev.userPreferenceEnabled)
                _status.value = next
                if (prev.isActive != next.isActive) next.isActive else null
            }
        transition?.let { onActiveChanged(it) }
    }

    private fun readSnapshot(userPref: Boolean): SpatializerStatus {
        val spat = spatializer ?: return SpatializerStatus(
            supportedByOs = false,
            userPreferenceEnabled = userPref,
        )
        val available = runCatching { spat.isAvailable }.getOrDefault(false)
        val enabled = runCatching { spat.isEnabled }.getOrDefault(false)
        val level =
            runCatching { spat.immersiveAudioLevel }
                .getOrDefault(Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE)
        val headTracker = HeadTrackerApi33.isHeadTrackerAvailable(spat)
        val canSpatialize =
            level != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE &&
                runCatching { spat.canBeSpatialized(spatialAttrs, spatialFormat) }.getOrDefault(false)
        return SpatializerStatus(
            supportedByOs = true,
            isAvailable = available,
            isEnabled = enabled,
            isHeadTrackerAvailable = headTracker,
            canSpatializeMultichannel = canSpatialize,
            userPreferenceEnabled = userPref,
        )
    }

    override fun release() {
        synchronized(lock) {
            if (released) return
            released = true
        }
        spatializer?.let { spat ->
            val _ = runCatching { spat.removeOnSpatializerStateChangedListener(stateListener) }
        }
        val _ = runCatching { headTrackerRegistration?.close() }
        val _ = runCatching { onRelease() }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object HeadTrackerApi33 {
        fun isHeadTrackerAvailable(spatializer: Spatializer): Boolean = runCatching { spatializer.isHeadTrackerAvailable }.getOrDefault(false)

        fun register(
            spatializer: Spatializer,
            executor: Executor,
            onChanged: () -> Unit,
        ): AutoCloseable? {
            val listener =
                Spatializer.OnHeadTrackerAvailableListener { _, _ ->
                    onChanged()
                }
            val registered =
                runCatching {
                    spatializer.addOnHeadTrackerAvailableListener(executor, listener)
                    true
                }.getOrDefault(false)
            if (!registered) return null
            return AutoCloseable {
                val _ = runCatching { spatializer.removeOnHeadTrackerAvailableListener(listener) }
            }
        }
    }

    private companion object {
        const val TAG = "SpatializerMonitor"
    }
}

/**
 * Shared [AudioAttributes] and [AudioFormat] builders for 5.1 multichannel spatial rendering.
 */
internal object SpatialAudioFormats {
    const val SAMPLE_RATE_HZ = 48_000
    const val CHANNEL_COUNT_5POINT1 = 6

    fun buildSpatialAudioAttributes(): AudioAttributes {
        val builder =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            SpatializationAttrApi32.applyAuto(builder)
        }
        return builder.build()
    }

    fun buildMultichannelAudioFormat(): AudioFormat = AudioFormat
        .Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(SAMPLE_RATE_HZ)
        .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
        .build()

    @RequiresApi(Build.VERSION_CODES.S_V2)
    private object SpatializationAttrApi32 {
        fun applyAuto(builder: AudioAttributes.Builder) {
            val _ = builder.setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO)
        }
    }
}

/**
 * Pure-math constant-power 5.1 speaker-ring VBAP panning.
 *
 * Channel layout matches Android [AudioFormat.CHANNEL_OUT_5POINT1]:
 * `[0]=FL (-30°), [1]=FR (+30°), [2]=FC (0°), [3]=LFE, [4]=BL (-120°), [5]=BR (+120°)`.
 */
object Spatial51Panning {
    const val CH_FL = 0
    const val CH_FR = 1
    const val CH_FC = 2
    const val CH_LFE = 3
    const val CH_BL = 4
    const val CH_BR = 5
    const val CHANNEL_COUNT = 6

    private const val DEG_TO_RAD = (PI / 180.0).toFloat()
    private const val ANGLE_BL = -120f * DEG_TO_RAD
    private const val ANGLE_FL = -30f * DEG_TO_RAD
    private const val ANGLE_FC = 0f
    private const val ANGLE_FR = 30f * DEG_TO_RAD
    private const val ANGLE_BR = 120f * DEG_TO_RAD
    private const val ANGLE_BL_WRAP = 240f * DEG_TO_RAD
    private const val HALF_PI = (PI / 2.0).toFloat()
    private const val OMNI_GAIN = 0.4472136f // 1 / sqrt(5) for constant-energy omnidirectional blend

    /**
     * Computes 6-channel gains `[FL, FR, FC, LFE, BL, BR]` into [outGains] (length >= 6).
     */
    fun computeGains(
        spatial: ChannelSpatialState,
        outGains: FloatArray,
    ) {
        val gain = spatial.attenuation.coerceIn(0f, 1f)
        if (gain <= 0f) {
            outGains.fill(0f, 0, CHANNEL_COUNT)
            return
        }

        val horiz = hypot(spatial.relativeRight, spatial.relativeForward)
        val directional = FloatArray(CHANNEL_COUNT)
        if (horiz > 1e-4f) {
            val theta = atan2(spatial.relativeRight, spatial.relativeForward) // 0 = front, +right, -left
            when {
                theta >= ANGLE_FL && theta < ANGLE_FC -> {
                    panPair(directional, CH_FL, CH_FC, (theta - ANGLE_FL) / (ANGLE_FC - ANGLE_FL))
                }

                theta >= ANGLE_FC && theta < ANGLE_FR -> {
                    panPair(directional, CH_FC, CH_FR, (theta - ANGLE_FC) / (ANGLE_FR - ANGLE_FC))
                }

                theta >= ANGLE_FR && theta < ANGLE_BR -> {
                    panPair(directional, CH_FR, CH_BR, (theta - ANGLE_FR) / (ANGLE_BR - ANGLE_FR))
                }

                theta >= ANGLE_BL && theta < ANGLE_FL -> {
                    panPair(directional, CH_BL, CH_FL, (theta - ANGLE_BL) / (ANGLE_FL - ANGLE_BL))
                }

                else -> {
                    val wrapped = if (theta < 0f) theta + (2.0 * PI).toFloat() else theta
                    panPair(directional, CH_BR, CH_BL, (wrapped - ANGLE_BR) / (ANGLE_BL_WRAP - ANGLE_BR))
                }
            }
        } else {
            directional[CH_FL] = OMNI_GAIN
            directional[CH_FR] = OMNI_GAIN
            directional[CH_FC] = OMNI_GAIN
            directional[CH_BL] = OMNI_GAIN
            directional[CH_BR] = OMNI_GAIN
        }

        // Pull very close sources (< 1m) smoothly toward omnidirectional so walking through emitters has no jump.
        val dirWeight = min(1f, horiz.coerceAtLeast(0f))
        val omniWeight = 1f - dirWeight
        for (i in 0 until CHANNEL_COUNT) {
            outGains[i] =
                if (i == CH_LFE) {
                    0f
                } else {
                    (directional[i] * dirWeight + OMNI_GAIN * omniWeight) * gain
                }
        }
    }

    private fun panPair(
        out: FloatArray,
        chA: Int,
        chB: Int,
        tRaw: Float,
    ) {
        val t = tRaw.coerceIn(0f, 1f)
        val angle = t * HALF_PI
        out[chA] = cos(angle)
        out[chB] = sin(angle)
    }
}

/**
 * Multichannel spatial audio renderer used by [AndroidSoundBackend] when Android Spatializer is active.
 */
interface SpatialAudioEngine {
    val maxVoices: Int

    fun setOnVoiceFinished(listener: (Int) -> Unit)

    fun setOnVoiceLoopWrapped(listener: (Int) -> Unit) = Unit

    fun startVoice(
        channel: Int,
        soundId: UUID,
        oggFile: File,
        loop: Boolean,
        initialSpatial: ChannelSpatialState,
    ): Boolean

    fun updateSpatial(
        channel: Int,
        spatial: ChannelSpatialState,
    )

    fun setVoiceLoop(channel: Int, loop: Boolean): Boolean = false

    fun stopVoice(channel: Int)

    fun stopAllVoices()

    fun clearCache()

    fun trimMemory(aggressive: Boolean)

    fun updateCacheLimits(maxPcmCacheBytes: Long) = Unit

    fun release()
}

/**
 * No-op [SpatialAudioEngine] for pre-API 33 devices or stereo-only unit tests.
 */
class NoOpSpatialAudioEngine : SpatialAudioEngine {
    override val maxVoices: Int = 0

    override fun setOnVoiceFinished(listener: (Int) -> Unit) = Unit

    override fun startVoice(
        channel: Int,
        soundId: UUID,
        oggFile: File,
        loop: Boolean,
        initialSpatial: ChannelSpatialState,
    ): Boolean = false

    override fun updateSpatial(
        channel: Int,
        spatial: ChannelSpatialState,
    ) = Unit

    override fun setVoiceLoop(channel: Int, loop: Boolean): Boolean = false

    override fun stopVoice(channel: Int) = Unit

    override fun stopAllVoices() = Unit

    override fun clearCache() = Unit

    override fun trimMemory(aggressive: Boolean) = Unit

    override fun release() = Unit
}

internal interface SpatialAudioTrackHandle {
    fun play()
    fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int
    fun stopAndRelease()
}

private class PlatformSpatialAudioTrackHandle(
    private val track: AudioTrack,
) : SpatialAudioTrackHandle {
    override fun play() {
        track.play()
    }

    override fun write(pcm16Interleaved: ShortArray, offset: Int, count: Int): Int = track.write(pcm16Interleaved, offset, count, AudioTrack.WRITE_BLOCKING)

    override fun stopAndRelease() {
        val _ = runCatching { track.pause() }
        val _ = runCatching { track.flush() }
        val _ = runCatching { track.stop() }
        val _ = runCatching { track.release() }
    }
}

/**
 * Decodes staged Second Life `.ogg` Vorbis assets to 48 kHz mono 16-bit PCM and mixes up to
 * [maxVoices] active 3D voices into an Android `CHANNEL_OUT_5POINT1` [AudioTrack] configured with
 * [AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO] so the OS Spatializer applies head-tracked HRTF.
 */
class AndroidSpatialAudioEngine(
    override val maxVoices: Int = DEFAULT_MAX_VOICES,
    maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
    private val decodeOgg: (File) -> ShortArray? = ::decodeOggToMono48kPlatform,
    private val enableRenderThread: Boolean = true,
) : SpatialAudioEngine {
    private var trackFactoryOverride: (() -> SpatialAudioTrackHandle?)? = null

    internal constructor(
        maxVoices: Int = DEFAULT_MAX_VOICES,
        maxPcmCacheBytes: Long = DEFAULT_MAX_PCM_CACHE_BYTES,
        decodeOgg: (File) -> ShortArray? = ::decodeOggToMono48kPlatform,
        enableRenderThread: Boolean = true,
        trackFactory: () -> SpatialAudioTrackHandle?,
    ) : this(
        maxVoices = maxVoices,
        maxPcmCacheBytes = maxPcmCacheBytes,
        decodeOgg = decodeOgg,
        enableRenderThread = enableRenderThread,
    ) {
        trackFactoryOverride = trackFactory
    }

    @Volatile
    var maxPcmCacheBytesLimit: Long = maxPcmCacheBytes.coerceAtLeast(0L)

    private class ActiveVoice(
        val channel: Int,
        val soundId: UUID,
        val pcm: ShortArray,
        @Volatile var loop: Boolean,
        var framePos: Int = 0,
        @Volatile var gains: FloatArray = FloatArray(Spatial51Panning.CHANNEL_COUNT),
    )

    internal enum class MixBlockResult {
        ACTIVE,
        IDLE,
        RELEASED,
    }

    private val lock = Any()
    private val voices = HashMap<Int, ActiveVoice>()
    private val pcmCache = LinkedHashMap<UUID, ShortArray>(16, 0.75f, true)
    private var pcmCacheBytes: Long = 0L
    private var cacheGeneration: Long = 0L
    private var released = false
    private var renderThread: Thread? = null
    private val mixSnapshot = ArrayList<ActiveVoice>(maxVoices.coerceAtLeast(1))
    private val mixFinishedVoices = ArrayList<ActiveVoice>(4)
    private val mixFinishedChannels = ArrayList<Int>(4)
    private val mixWrappedVoices = ArrayList<ActiveVoice>(4)
    private val mixWrappedChannels = ArrayList<Int>(4)

    @Volatile private var onVoiceFinished: (Int) -> Unit = {}

    @Volatile private var onVoiceLoopWrapped: (Int) -> Unit = {}

    override fun setOnVoiceFinished(listener: (Int) -> Unit) {
        onVoiceFinished = listener
    }

    override fun setOnVoiceLoopWrapped(listener: (Int) -> Unit) {
        onVoiceLoopWrapped = listener
    }

    override fun startVoice(
        channel: Int,
        soundId: UUID,
        oggFile: File,
        loop: Boolean,
        initialSpatial: ChannelSpatialState,
    ): Boolean {
        val decodeGen: Long
        val cached = synchronized(lock) {
            if (released) return false
            decodeGen = cacheGeneration
            pcmCache[soundId]
        }
        val pcm = cached ?: decodeOgg(oggFile) ?: return false
        if (pcm.isEmpty()) return false

        val initialGains = FloatArray(Spatial51Panning.CHANNEL_COUNT)
        Spatial51Panning.computeGains(initialSpatial, initialGains)

        synchronized(lock) {
            if (released || cacheGeneration != decodeGen) return false
            if (soundId !in pcmCache) {
                putCacheLocked(soundId, pcm)
            }
            if (channel !in voices && voices.size >= maxVoices) {
                return false
            }
            val voice =
                ActiveVoice(
                    channel = channel,
                    soundId = soundId,
                    pcm = pcm,
                    loop = loop,
                    gains = initialGains,
                )
            voices[channel] = voice
            ensureRenderThreadLocked()
        }
        return true
    }

    override fun updateSpatial(
        channel: Int,
        spatial: ChannelSpatialState,
    ) {
        val nextGains = FloatArray(Spatial51Panning.CHANNEL_COUNT)
        Spatial51Panning.computeGains(spatial, nextGains)
        synchronized(lock) {
            val v = voices[channel] ?: return
            v.gains = nextGains
        }
    }

    override fun setVoiceLoop(channel: Int, loop: Boolean): Boolean = synchronized(lock) {
        val v = voices[channel] ?: return false
        v.loop = loop
        true
    }

    override fun stopVoice(channel: Int) {
        synchronized(lock) {
            val _ = voices.remove(channel)
        }
    }

    override fun stopAllVoices() {
        synchronized(lock) {
            voices.clear()
        }
    }

    override fun clearCache() {
        synchronized(lock) {
            cacheGeneration++
            pcmCache.clear()
            pcmCacheBytes = 0L
        }
    }

    override fun updateCacheLimits(maxPcmCacheBytes: Long) {
        val clamped = maxPcmCacheBytes.coerceAtLeast(0L)
        synchronized(lock) {
            maxPcmCacheBytesLimit = clamped
            if (released || pcmCache.isEmpty() || pcmCacheBytes <= clamped) return
            val busy = HashSet<UUID>(voices.size)
            for (v in voices.values) {
                busy += v.soundId
            }
            val it = pcmCache.entries.iterator()
            while (pcmCacheBytes > clamped && it.hasNext()) {
                val (id, buf) = it.next()
                if (id in busy) continue
                pcmCacheBytes = (pcmCacheBytes - buf.size.toLong() * 2L).coerceAtLeast(0L)
                it.remove()
            }
        }
    }

    override fun trimMemory(aggressive: Boolean) {
        synchronized(lock) {
            if (released || pcmCache.isEmpty()) return
            val busy = HashSet<UUID>(voices.size)
            for (v in voices.values) {
                busy += v.soundId
            }
            val targetBytes = if (aggressive) {
                0L
            } else {
                minOf(pcmCacheBytes / 2L, (maxPcmCacheBytesLimit / 2L).coerceAtLeast(0L))
            }
            val it = pcmCache.entries.iterator()
            while (it.hasNext() && (aggressive || pcmCacheBytes > targetBytes)) {
                val (id, buf) = it.next()
                if (id in busy) continue
                pcmCacheBytes = (pcmCacheBytes - buf.size.toLong() * 2L).coerceAtLeast(0L)
                it.remove()
            }
        }
    }

    internal val cachedPcmCount: Int
        get() = synchronized(lock) { pcmCache.size }

    internal val cachedPcmBytes: Long
        get() = synchronized(lock) { pcmCacheBytes }

    internal fun isPcmCached(soundId: UUID): Boolean = synchronized(lock) { pcmCache.containsKey(soundId) }

    internal val activeVoiceCount: Int
        get() = synchronized(lock) { voices.size }

    override fun release() {
        val threadToJoin: Thread?
        synchronized(lock) {
            if (released) return
            released = true
            voices.clear()
            pcmCache.clear()
            pcmCacheBytes = 0L
            threadToJoin = renderThread
            renderThread = null
        }
        threadToJoin?.interrupt()
    }

    private fun putCacheLocked(
        soundId: UUID,
        pcm: ShortArray,
    ) {
        val bytes = pcm.size.toLong() * 2L
        if (bytes > maxPcmCacheBytesLimit) return
        pcmCache.remove(soundId)?.let { old ->
            pcmCacheBytes = (pcmCacheBytes - old.size.toLong() * 2L).coerceAtLeast(0L)
        }
        val it = pcmCache.entries.iterator()
        while ((pcmCache.size >= MAX_CACHED_SOUNDS || pcmCacheBytes + bytes > maxPcmCacheBytesLimit) && it.hasNext()) {
            val entry = it.next()
            pcmCacheBytes = (pcmCacheBytes - entry.value.size.toLong() * 2L).coerceAtLeast(0L)
            it.remove()
        }
        pcmCache[soundId] = pcm
        pcmCacheBytes += bytes
    }

    private fun ensureRenderThreadLocked() {
        if (!enableRenderThread) return
        if (renderThread?.isAlive == true) return
        val t =
            Thread(
                { runRenderLoop() },
                "Spatial51AudioMixer",
            ).apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY - 1
            }
        renderThread = t
        t.start()
    }

    private fun runRenderLoop() {
        val track =
            if (trackFactoryOverride != null) {
                runCatching { trackFactoryOverride?.invoke() }
                    .onFailure { e -> Log.w(TAG, "Could not create 5.1 spatial AudioTrack: ${e.message}") }
                    .getOrNull()
            } else {
                createSpatialAudioTrack()?.let(::PlatformSpatialAudioTrackHandle)
            }
        if (track == null) {
            val dropped =
                synchronized(lock) {
                    val ids = voices.keys.toList()
                    voices.clear()
                    if (renderThread === Thread.currentThread()) {
                        renderThread = null
                    }
                    ids
                }
            for (ch in dropped) onVoiceFinished(ch)
            return
        }

        val mixFloat = FloatArray(MIX_BUFFER_SAMPLES)
        val outPcm = ShortArray(MIX_BUFFER_SAMPLES)
        var idleBlocks = 0
        var drainOrphanedVoices = false

        try {
            track.play()
            while (true) {
                when (mixBlock(mixFloat)) {
                    MixBlockResult.RELEASED -> return

                    MixBlockResult.IDLE -> {
                        idleBlocks++
                        if (idleBlocks >= IDLE_BLOCKS_BEFORE_SHUTDOWN) {
                            synchronized(lock) {
                                if (voices.isEmpty()) {
                                    renderThread = null
                                    return
                                }
                            }
                            idleBlocks = 0
                        }
                        outPcm.fill(0)
                    }

                    MixBlockResult.ACTIVE -> {
                        idleBlocks = 0
                        for (i in outPcm.indices) {
                            val clamped = mixFloat[i].coerceIn(-32768f, 32767f)
                            outPcm[i] = clamped.roundToInt().toShort()
                        }
                    }
                }

                val written = track.write(outPcm, 0, outPcm.size)
                if (written < 0) {
                    Log.w(TAG, "Spatial AudioTrack write failed ($written); stopping mixer")
                    drainOrphanedVoices = true
                    break
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            drainOrphanedVoices = true
        } catch (e: Exception) {
            Log.w(TAG, "Spatial 5.1 render loop stopped: ${e.message}")
            drainOrphanedVoices = true
        } finally {
            val _ = runCatching { track.stopAndRelease() }
            val dropped =
                synchronized(lock) {
                    if (renderThread === Thread.currentThread()) {
                        renderThread = null
                    }
                    if (drainOrphanedVoices && !released) {
                        val ids = voices.keys.toList()
                        voices.clear()
                        ids
                    } else {
                        emptyList()
                    }
                }
            for (ch in dropped) onVoiceFinished(ch)
        }
    }

    internal fun mixBlock(
        mixFloat: FloatArray,
        onMidMix: (() -> Unit)? = null,
    ): MixBlockResult {
        require(mixFloat.size >= MIX_BUFFER_SAMPLES) {
            "mixFloat size (${mixFloat.size}) must be >= $MIX_BUFFER_SAMPLES"
        }
        mixFloat.fill(0f, 0, MIX_BUFFER_SAMPLES)
        mixFinishedChannels.clear()
        mixWrappedChannels.clear()

        val hasActive =
            synchronized(lock) {
                if (released) {
                    return MixBlockResult.RELEASED
                }
                if (voices.isEmpty()) {
                    false
                } else {
                    mixSnapshot.clear()
                    for (v in voices.values) {
                        mixSnapshot += v
                    }
                    true
                }
            }
        if (!hasActive) {
            return MixBlockResult.IDLE
        }

        var releasedDuringCommit = false
        try {
            mixFinishedVoices.clear()
            mixWrappedVoices.clear()
            for (voiceIndex in 0 until mixSnapshot.size) {
                val v = mixSnapshot[voiceIndex]
                val gains = v.gains
                val g0 = gains[0]
                val g1 = gains[1]
                val g2 = gains[2]
                val g3 = gains[3]
                val g4 = gains[4]
                val g5 = gains[5]
                var pos = v.framePos
                val pcm = v.pcm
                val len = pcm.size
                var done = false
                var wrapped = false
                for (f in 0 until MIX_FRAMES) {
                    if (pos >= len) {
                        if (v.loop) {
                            pos = 0
                            wrapped = true
                        } else {
                            done = true
                            break
                        }
                    }
                    val sample = pcm[pos++].toFloat()
                    val base = f * Spatial51Panning.CHANNEL_COUNT
                    mixFloat[base] += sample * g0
                    mixFloat[base + 1] += sample * g1
                    mixFloat[base + 2] += sample * g2
                    mixFloat[base + 3] += sample * g3
                    mixFloat[base + 4] += sample * g4
                    mixFloat[base + 5] += sample * g5
                    if (voiceIndex == 0 && f == 0) {
                        onMidMix?.invoke()
                    }
                }
                v.framePos = pos
                if (done) {
                    mixFinishedVoices += v
                } else if (wrapped) {
                    mixWrappedVoices += v
                }
            }

            if (mixFinishedVoices.isNotEmpty() || mixWrappedVoices.isNotEmpty()) {
                synchronized(lock) {
                    if (released) {
                        releasedDuringCommit = true
                    } else {
                        for (i in 0 until mixFinishedVoices.size) {
                            val v = mixFinishedVoices[i]
                            if (voices[v.channel] === v) {
                                val _ = voices.remove(v.channel)
                                mixFinishedChannels += v.channel
                            }
                        }
                        for (i in 0 until mixWrappedVoices.size) {
                            val v = mixWrappedVoices[i]
                            if (voices[v.channel] === v && v.loop) {
                                mixWrappedChannels += v.channel
                            }
                        }
                    }
                }
            }
        } finally {
            mixSnapshot.clear()
            mixFinishedVoices.clear()
            mixWrappedVoices.clear()
        }

        if (releasedDuringCommit) {
            mixFinishedChannels.clear()
            mixWrappedChannels.clear()
            return MixBlockResult.RELEASED
        }
        for (i in 0 until mixFinishedChannels.size) {
            onVoiceFinished(mixFinishedChannels[i])
        }
        mixFinishedChannels.clear()
        for (i in 0 until mixWrappedChannels.size) {
            onVoiceLoopWrapped(mixWrappedChannels[i])
        }
        mixWrappedChannels.clear()
        return MixBlockResult.ACTIVE
    }

    private fun createSpatialAudioTrack(): AudioTrack? = runCatching {
        val attrs = SpatialAudioFormats.buildSpatialAudioAttributes()
        val format = SpatialAudioFormats.buildMultichannelAudioFormat()
        val minBuf =
            AudioTrack.getMinBufferSize(
                SpatialAudioFormats.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_5POINT1,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        val frameBytes = Spatial51Panning.CHANNEL_COUNT * 2
        val blockBytes = MIX_FRAMES * frameBytes
        val bufBytes = maxOf(minBuf, blockBytes * 3)
        AudioTrack
            .Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
    }.onFailure { e ->
        Log.w(TAG, "Could not create 5.1 spatial AudioTrack: ${e.message}")
    }.getOrNull()

    internal companion object {
        private const val TAG = "SpatialAudioEngine"
        private const val DEFAULT_MAX_VOICES = 8
        private const val MIX_FRAMES = 960 // 20 ms at 48 kHz
        internal const val MIX_BUFFER_SAMPLES = MIX_FRAMES * Spatial51Panning.CHANNEL_COUNT
        private const val IDLE_BLOCKS_BEFORE_SHUTDOWN = 25 // ~500 ms idle before releasing AudioTrack
        private const val MAX_CACHED_SOUNDS = 16
        const val DEFAULT_MAX_PCM_CACHE_BYTES = 16L * 1024L * 1024L // 16 MB default standalone decoded PCM budget

        private fun decodeOggToMono48kPlatform(oggFile: File): ShortArray? {
            val monoFloat =
                OggVorbisPcmDecoder.decode(
                    bytes = null,
                    stagedFile = oggFile,
                    targetSampleRateHz = SpatialAudioFormats.SAMPLE_RATE_HZ,
                ) ?: return null
            return floatMonoToPcm16(monoFloat)
        }

        internal fun floatMonoToPcm16(samples: FloatArray): ShortArray {
            val out = ShortArray(samples.size)
            for (i in samples.indices) {
                val sample = samples[i]
                val clamped = if (sample.isFinite()) sample.coerceIn(-1f, 1f) else 0f
                out[i] = (clamped * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }
    }
}

fun createPlatformSpatializerMonitor(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): SpatializerMonitor = if (sdkInt >= Build.VERSION_CODES.TIRAMISU && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "SpatializerState").apply { isDaemon = true }
        }
    AndroidSpatializerMonitor(
        context = context,
        callbackExecutor = executor,
        onRelease = { executor.shutdown() },
    )
} else {
    UnsupportedSpatializerMonitor()
}

fun createPlatformSpatialAudioEngine(
    maxPcmCacheBytes: Long = AndroidSpatialAudioEngine.DEFAULT_MAX_PCM_CACHE_BYTES,
    sdkInt: Int = Build.VERSION.SDK_INT,
): SpatialAudioEngine = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
    AndroidSpatialAudioEngine(maxPcmCacheBytes = maxPcmCacheBytes)
} else {
    NoOpSpatialAudioEngine()
}
