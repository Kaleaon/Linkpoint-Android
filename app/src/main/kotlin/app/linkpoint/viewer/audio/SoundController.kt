package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.SlData
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Connects the session to the speakers: feeds simulator sound events to a [SoundScene], re-places
 * every 3D sound relative to the camera or avatar ten times a second, respects the resident's
 * mute list and mixer settings, and exposes active nearby sound sources for diagnostics & muting.
 */
class SoundController(
    context: Context,
    private val session: ViewerSession,
    sounds: SoundFetcher,
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    soundStageDir: File? = null,
    private val powerProfile: StateFlow<BackgroundPowerProfile> = session.powerProfile,
    maxPcmCacheBytes: Long = AndroidSoundBackend.DEFAULT_MAX_PCM_CACHE_BYTES,
    private val headTrackingHub: HeadTrackingHub? = null,
    private val voiceAudioRoutingState: StateFlow<VoiceAudioRoutingState>? = null,
) {
    private val backend = AndroidSoundBackend(
        context = context,
        sounds = sounds,
        cacheDir = soundStageDir ?: File(context.cacheDir, "sounds"),
        maxPcmCacheBytes = maxPcmCacheBytes,
        headTrackingHub = headTrackingHub,
    )
    private val scene = SoundScene(
        backend = backend,
        assets = sounds,
        mutedIds = { session.mutedIds.value },
    )
    private val localPreview = LocalSoundPreviewChannel(
        backend = backend,
        assets = sounds,
        settings = settings,
        channelId = LOCAL_PREVIEW_CHANNEL,
    )
    private val _playing = MutableStateFlow(0)

    /** How many 3D sound channels are playing right now. */
    val playing: StateFlow<Int> = _playing.asStateFlow()

    /** Currently auditioned local inventory sound UUID, or `null` when idle. */
    val localPreviewSoundId: StateFlow<UUID?> = localPreview.playingSoundId

    private val _activeSources = MutableStateFlow<List<ActiveSoundInfo>>(emptyList())

    /** Live list of audible 3D sound sources (for SoundScreen monitoring & 1-tap object mute). */
    val activeSources: StateFlow<List<ActiveSoundInfo>> = _activeSources.asStateFlow()

    /** Live Android 13+ Spatializer and head-tracking earbud status. */
    val spatializerStatus: StateFlow<SpatializerStatus> = backend.spatializerStatus

    @Volatile private var cameraPos: Vec3? = null

    @Volatile private var cameraForward: Vec3? = null

    @Volatile private var avatarPos: Vec3? = null

    @Volatile private var headDeltaQx: Float = 0f

    @Volatile private var headDeltaQy: Float = 0f

    @Volatile private var headDeltaQz: Float = 0f

    @Volatile private var headDeltaQw: Float = 1f

    private val stereoPanTestJob = AtomicReference<Job?>(null)

    private val headTrackingListener: (Float, Float, Float, Float) -> Unit = { qx, qy, qz, qw ->
        headDeltaQx = qx
        headDeltaQy = qy
        headDeltaQz = qz
        headDeltaQw = qw
    }

    internal val maxPcmCacheBytes: Long get() = backend.maxPcmCacheBytes

    fun updateCacheLimits(maxPcmCacheBytes: Long) {
        backend.updateCacheLimits(maxPcmCacheBytes)
    }

    fun trimMemory(aggressive: Boolean) {
        backend.trimMemory(aggressive)
    }

    /**
     * Updated by [app.linkpoint.viewer.world.WorldRenderer] / [app.linkpoint.viewer.world.gles.GlesWorldRenderer]
     * so Ears-at-Camera 3D object audio and WebRTC spatial voice track the active 3D view and avatar.
     */
    fun updateCameraPose(eye: Vec3, lookAt: Vec3, avatarPosition: Vec3? = null) {
        cameraPos = eye
        val dir = lookAt - eye
        val len = dir.length()
        if (len > 1e-4f) {
            cameraForward = dir * (1f / len)
        }
        if (avatarPosition != null) {
            avatarPos = avatarPosition
        }
        if (session.state.value != ConnectionState.CONNECTED) return
        val region = session.region.value ?: return
        val speakerPos = avatarPosition ?: avatarPos ?: session.agentPosition.value ?: return
        pushVoiceSpatial(region, speakerPos)
    }

    /**
     * Play a downloaded sound asset locally on the device without emitting any simulator packet.
     * Respects [AudioSettings.effectiveSoundOn] and [AudioSettings.effectiveSoundVolume].
     * Returns `true` if local playback started, or `false` if muted, suspended, or not yet ready.
     */
    fun playLocalPreview(soundId: UUID): Boolean = localPreview.play(soundId)

    /** Stop any active local sound preview immediately. */
    fun stopLocalPreview() {
        localPreview.stop()
    }

    init {
        backend.onFinished = { channel ->
            if (!localPreview.onChannelFinished(channel)) {
                scene.onChannelFinished(channel)
            }
        }
        headTrackingHub?.addListener(headTrackingListener)
        scope.launch { session.soundEvents.collect { scene.onEvent(it) } }
        scope.launch {
            settings.collect { cfg ->
                scene.enabled = cfg.effectiveSoundOn
                scene.masterVolume = cfg.effectiveSoundVolume
                localPreview.onSettingsChanged(cfg)
                backend.setSpatialAudioEnabled(cfg.headTrackedSpatialAudio)
            }
        }
        if (headTrackingHub != null) {
            val headsetRouteFlow = (voiceAudioRoutingState ?: MutableStateFlow(VoiceAudioRoutingState()))
                .map { it.isHeadsetActive }
                .distinctUntilChanged()
            scope.launch {
                combine(
                    settings.map { it.headTrackedSpatialAudio }.distinctUntilChanged(),
                    session.voice.state,
                    session.voice.isSpatialChannel,
                    headsetRouteFlow,
                ) { headTrackEnabled, voiceState, spatialChannel, isHeadset ->
                    headTrackEnabled &&
                        voiceState == VoiceSessionState.CONNECTED &&
                        spatialChannel &&
                        isHeadset
                }.distinctUntilChanged().collect { wantVoiceHeadTracking ->
                    headTrackingHub.setConsumerActive(
                        HeadTrackingHub.CONSUMER_SPATIAL_VOICE,
                        wantVoiceHeadTracking,
                    )
                }
            }
        }
        // New region, new sounds: nothing from the old one should keep playing or fire late.
        scope.launch {
            session.region.map { it?.handle }.distinctUntilChanged().collect {
                localPreview.stop()
                scene.stopAll()
                _activeSources.value = emptyList()
            }
        }
        // Disconnecting stops any active local sound preview cleanly.
        scope.launch {
            session.state.collect { state ->
                if (state != ConnectionState.CONNECTED) {
                    localPreview.stop()
                }
            }
        }
        scope.launch {
            runTickLoop(
                powerProfile = powerProfile,
                voiceState = session.voice.state,
                isSpatialChannel = session.voice.isSpatialChannel,
                onSuspend = {
                    cancelStereoPanTest()
                    localPreview.onSuspend()
                    scene.pause()
                    backend.suspend()
                    _playing.value = 0
                    _activeSources.value = emptyList()
                },
                onResume = {
                    backend.resume()
                    scene.resume()
                    localPreview.onResume()
                },
                onFullTick = {
                    try {
                        val region = session.region.value
                        val me = session.agentPosition.value
                        if (session.state.value != ConnectionState.CONNECTED || region == null || me == null) {
                            if (_playing.value != 0 || _activeSources.value.isNotEmpty()) {
                                scene.stopAll()
                                _playing.value = 0
                                _activeSources.value = emptyList()
                            }
                            return@runTickLoop
                        }
                        val speakerPos = avatarPos ?: me
                        val listener = resolveListener(speakerPos)
                        scene.tick(listener, session.scene)
                        pushVoiceSpatial(region, speakerPos)
                        _playing.value = scene.activeChannels
                        _activeSources.value = scene.activeSources
                    } catch (e: Exception) {
                        Log.w(TAG, "Sound tick failed: ${e.message}")
                    }
                },
                onVoiceSpatialTick = {
                    try {
                        val region = session.region.value
                        val me = session.agentPosition.value
                        if (session.state.value != ConnectionState.CONNECTED || region == null || me == null) {
                            return@runTickLoop
                        }
                        val speakerPos = avatarPos ?: me
                        pushVoiceSpatial(region, speakerPos)
                    } catch (e: Exception) {
                        Log.w(TAG, "Background voice spatial tick failed: ${e.message}")
                    }
                },
            )
        }
    }

    internal fun pushVoiceSpatial(region: RegionInfo, speakerPos: Vec3) {
        if (session.voice.state.value != VoiceSessionState.CONNECTED || !session.voice.isSpatialChannel.value) {
            return
        }
        val sp = SlData.GlobalPos.fromRegionHandle(region.handle, speakerPos.x, speakerPos.y, speakerPos.z)
        val sh = SlData.Heading.fromYaw(session.bodyYawRadians)
        val useCam = settings.value.earsAtCamera
        val camEye = cameraPos
        val camFwd = cameraForward
        val lp: SlData.GlobalPos
        val baseLh: SlData.Heading
        if (useCam && camEye != null && camFwd != null) {
            lp = SlData.GlobalPos.fromRegionHandle(region.handle, camEye.x, camEye.y, camEye.z)
            baseLh = SlData.Heading.fromForward(camFwd.x, camFwd.y, camFwd.z)
        } else {
            lp = sp
            baseLh = sh
        }
        val applyHeadTracking = shouldApplyVoiceHeadTracking(
            headTrackedSpatialAudioEnabled = settings.value.headTrackedSpatialAudio,
            headTrackerSensorActive = headTrackingHub?.status?.value?.sensorAvailable == true,
            voiceRouteIsHeadset = voiceAudioRoutingState?.value?.isHeadsetActive == true,
        )
        val lh = composeListenerHeading(
            baseHeading = baseLh,
            headQx = headDeltaQx,
            headQy = headDeltaQy,
            headQz = headDeltaQz,
            headQw = headDeltaQw,
            applyHeadTracking = applyHeadTracking,
        )
        session.voice.updateSpatial(sp, sh, lp, lh)
    }

    private fun resolveListener(avatarPos: Vec3): Listener {
        val useCam = settings.value.earsAtCamera
        val camEye = cameraPos
        val camFwd = cameraForward
        return if (useCam && camEye != null && camFwd != null) {
            Listener(position = camEye, forward = camFwd)
        } else {
            Listener.atYaw(avatarPos, session.bodyYawRadians)
        }
    }

    /**
     * Plays a warm 440 -> 660 Hz stereo sweep panning Left -> Center -> Right on the 3D spatial
     * audio bus ([AudioAttributes.USAGE_MEDIA]), gated on [AudioSettings.effectiveSoundOn] and
     * scaled by [AudioSettings.effectiveSoundVolume].
     */
    fun playStereoPanTest() {
        val _ = playStereoPanTest(
            cfg = settings.value,
            scope = scope,
            activeJob = stereoPanTestJob,
            playPcm = ::playStereoPcmMedia,
        )
    }

    private fun cancelStereoPanTest() {
        cancelStereoPanTest(stereoPanTestJob)
    }

    private suspend fun playStereoPcmMedia(pcm: ShortArray) = withContext(Dispatchers.IO) {
        val byteLen = pcm.size * 2
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(STEREO_TEST_SAMPLE_RATE)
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
            val _ = track.write(pcm, 0, pcm.size)
            track.play()
            val durationMs = (pcm.size / 2) * 1000L / STEREO_TEST_SAMPLE_RATE
            delay(durationMs + 80L)
        } finally {
            val _ = runCatching { track.stop() }
            val _ = runCatching { track.release() }
        }
    }

    /** Total bytes currently occupied by staged `.ogg` files on disk. */
    fun stagedBytesUsed(): Long = backend.stagedBytesUsed()

    internal fun currentCacheDirectory(): File = backend.currentCacheDir()

    /** Reclaim oldest inactive staged `.ogg` files until at least [bytesToFree] bytes are freed. */
    fun reclaimStagedBytes(bytesToFree: Long): PurgeResult = backend.reclaimStagedBytes(bytesToFree)

    /** Switch staged sound directory and flush in-memory SoundPool samples while preserving previous grid staged files. */
    fun switchCacheDirectory(newDir: File) {
        localPreview.stop()
        scene.stopAll()
        _playing.value = 0
        _activeSources.value = emptyList()
        backend.resetForGridSwitch(newDir = newDir, clearOldDir = false)
    }

    /** Stop active 3D sounds, unload SoundPool samples, and delete staged Ogg files for the current grid. */
    fun clearStagedSounds() {
        localPreview.stop()
        scene.stopAll()
        _playing.value = 0
        _activeSources.value = emptyList()
        backend.clearStagedSounds()
    }

    fun release() {
        cancelStereoPanTest()
        localPreview.stop()
        headTrackingHub?.setConsumerActive(HeadTrackingHub.CONSUMER_SPATIAL_VOICE, false)
        headTrackingHub?.removeListener(headTrackingListener)
        scene.stopAll()
        backend.release()
    }

    internal companion object {
        const val TAG = "SoundController"
        const val TICK_MS = 100L
        const val STEREO_TEST_SAMPLE_RATE = 44_100
        const val LOCAL_PREVIEW_CHANNEL = -1

        internal fun shouldApplyVoiceHeadTracking(
            headTrackedSpatialAudioEnabled: Boolean,
            headTrackerSensorActive: Boolean,
            voiceRouteIsHeadset: Boolean,
        ): Boolean = headTrackedSpatialAudioEnabled && headTrackerSensorActive && voiceRouteIsHeadset

        internal fun composeListenerHeading(
            baseHeading: SlData.Heading,
            headQx: Float,
            headQy: Float,
            headQz: Float,
            headQw: Float,
            applyHeadTracking: Boolean,
        ): SlData.Heading {
            if (!applyHeadTracking) return baseHeading
            if (!headQx.isFinite() || !headQy.isFinite() || !headQz.isFinite() || !headQw.isFinite()) {
                return baseHeading
            }
            val hNorm = sqrt(headQx * headQx + headQy * headQy + headQz * headQz + headQw * headQw)
            if (hNorm <= 1e-5f) return baseHeading
            val hx = headQx / hNorm
            val hy = headQy / hNorm
            val hz = headQz / hNorm
            val hw = headQw / hNorm

            val bx = baseHeading.x / 100f
            val by = baseHeading.y / 100f
            val bz = baseHeading.z / 100f
            val bw = baseHeading.w / 100f
            val bNorm = sqrt(bx * bx + by * by + bz * bz + bw * bw)
            if (bNorm <= 1e-5f) return baseHeading
            val nbx = bx / bNorm
            val nby = by / bNorm
            val nbz = bz / bNorm
            val nbw = bw / bNorm

            // Hamilton product q_world = q_base * q_head_delta
            val rx = nbw * hx + nbx * hw + nby * hz - nbz * hy
            val ry = nbw * hy - nbx * hz + nby * hw + nbz * hx
            val rz = nbw * hz + nbx * hy - nby * hx + nbz * hw
            val rw = nbw * hw - nbx * hx - nby * hy - nbz * hz
            val rNorm = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
            if (rNorm <= 1e-5f) return baseHeading
            return SlData.Heading(
                x = ((rx / rNorm) * 100f).roundToInt(),
                y = ((ry / rNorm) * 100f).roundToInt(),
                z = ((rz / rNorm) * 100f).roundToInt(),
                w = ((rw / rNorm) * 100f).roundToInt(),
            )
        }

        /**
         * Power-aware tick loop for 3D audio and spatial voice:
         * - Foreground (`spatialAudioTickEnabled == true`): runs [onFullTick] every [foregroundTickMs].
         * - Background-paused with an active spatial voice call: runs low-overhead [onVoiceSpatialTick]
         *   every [BackgroundPowerProfile.backgroundVoiceSpatialTickMs] without running 3D object ticks.
         * - Background-paused without spatial voice: suspends with zero timer wakeups until either
         *   foreground resumes or a spatial voice call connects.
         */
        internal suspend fun runTickLoop(
            powerProfile: StateFlow<BackgroundPowerProfile>,
            voiceState: StateFlow<VoiceSessionState>,
            isSpatialChannel: StateFlow<Boolean>,
            foregroundTickMs: Long = TICK_MS,
            onSuspend: () -> Unit = {},
            onResume: () -> Unit = {},
            onFullTick: () -> Unit,
            onVoiceSpatialTick: () -> Unit,
        ) {
            val activeGate = combine(powerProfile, voiceState, isSpatialChannel) { profile, vs, spatial ->
                profile.spatialAudioTickEnabled || (vs == VoiceSessionState.CONNECTED && spatial)
            }
            var suspended = false
            while (currentCoroutineContext().isActive) {
                val profile = powerProfile.value
                if (!profile.spatialAudioTickEnabled && !suspended) {
                    suspended = true
                    onSuspend()
                } else if (profile.spatialAudioTickEnabled && suspended) {
                    suspended = false
                    onResume()
                }
                val spatialVoice = voiceState.value == VoiceSessionState.CONNECTED && isSpatialChannel.value
                when {
                    profile.spatialAudioTickEnabled -> {
                        val leftForeground = withTimeoutOrNull(foregroundTickMs) {
                            powerProfile.first { !it.spatialAudioTickEnabled }
                        } != null
                        if (leftForeground) continue
                        onFullTick()
                    }

                    spatialVoice -> {
                        val modeChanged = withTimeoutOrNull(profile.backgroundVoiceSpatialTickMs) {
                            combine(powerProfile, voiceState, isSpatialChannel) { p, vs, sp ->
                                p.spatialAudioTickEnabled || vs != VoiceSessionState.CONNECTED || !sp
                            }.first { it }
                        } != null
                        if (modeChanged) continue
                        onVoiceSpatialTick()
                    }

                    else -> {
                        val _ = activeGate.first { it }
                    }
                }
            }
        }

        internal fun cancelStereoPanTest(activeJob: AtomicReference<Job?>) {
            activeJob.getAndSet(null)?.cancel()
        }

        internal fun playStereoPanTest(
            cfg: AudioSettings,
            scope: CoroutineScope,
            activeJob: AtomicReference<Job?>? = null,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            playPcm: suspend (ShortArray) -> Unit,
        ): Job? {
            val vol = cfg.effectiveSoundVolume
            if (!cfg.effectiveSoundOn || vol <= 0.001f) {
                activeJob?.getAndSet(null)?.cancel()
                return null
            }
            val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                try {
                    val pcm = synthesizeStereoPanTest(vol)
                    playPcm(pcm)
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    val _ = Log.w(TAG, "Stereo pan test failed: ${err.message}")
                }
            }
            if (activeJob != null) {
                val _ = job.invokeOnCompletion {
                    val _ = activeJob.compareAndSet(job, null)
                }
                activeJob.getAndSet(job)?.cancel()
            }
            val _ = job.start()
            return job
        }

        internal fun synthesizeStereoPanTest(volume: Float): ShortArray {
            val gain = (volume * 0.45f).coerceIn(0f, 0.7f)
            val frames = (STEREO_TEST_SAMPLE_RATE * 0.70).toInt()
            val out = ShortArray(frames * 2)
            for (i in 0 until frames) {
                val t = i.toDouble() / STEREO_TEST_SAMPLE_RATE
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

/**
 * Cancellable local-only audio preview channel backed by [SoundBackend] on a dedicated negative
 * channel id that never collides with [SoundScene]'s `1..` 3D channels.
 * Emits zero simulator packets and respects [AudioSettings.effectiveSoundOn] and
 * [AudioSettings.effectiveSoundVolume].
 */
internal class LocalSoundPreviewChannel(
    private val backend: SoundBackend,
    private val assets: SoundAssets,
    private val settings: StateFlow<AudioSettings>,
    private val channelId: Int = SoundController.LOCAL_PREVIEW_CHANNEL,
) {
    private val lock = Any()
    private var suspended = false
    private val _playingSoundId = MutableStateFlow<UUID?>(null)
    val playingSoundId: StateFlow<UUID?> = _playingSoundId.asStateFlow()

    fun play(soundId: UUID): Boolean {
        if (soundId == Messages.NULL_UUID) return false
        val cfg = settings.value
        if (!cfg.effectiveSoundOn) return false
        if (!assets.isReady(soundId)) return false
        val vol = cfg.effectiveSoundVolume.coerceIn(0f, 1f)
        val shouldStopPrevious: Boolean
        synchronized(lock) {
            if (suspended) return false
            shouldStopPrevious = _playingSoundId.value != null
            _playingSoundId.value = soundId
        }
        if (shouldStopPrevious) {
            backend.stop(channelId)
        }
        backend.play(channelId, soundId, loop = false, left = vol, right = vol)
        return true
    }

    fun stop() {
        val wasPlaying: Boolean
        synchronized(lock) {
            wasPlaying = _playingSoundId.value != null
            _playingSoundId.value = null
        }
        if (wasPlaying) {
            backend.stop(channelId)
        }
    }

    fun onSettingsChanged(cfg: AudioSettings) {
        if (!cfg.effectiveSoundOn) {
            stop()
            return
        }
        val active = synchronized(lock) { !suspended && _playingSoundId.value != null }
        if (active) {
            val vol = cfg.effectiveSoundVolume.coerceIn(0f, 1f)
            backend.setVolume(channelId, vol, vol)
        }
    }

    fun onSuspend() {
        val wasPlaying: Boolean
        synchronized(lock) {
            suspended = true
            wasPlaying = _playingSoundId.value != null
            _playingSoundId.value = null
        }
        if (wasPlaying) {
            backend.stop(channelId)
        }
    }

    fun onResume() {
        synchronized(lock) {
            suspended = false
        }
    }

    /** Returns `true` if [channel] belonged to the local preview channel and was handled. */
    fun onChannelFinished(channel: Int): Boolean {
        if (channel != channelId) return false
        synchronized(lock) {
            _playingSoundId.value = null
        }
        return true
    }
}
