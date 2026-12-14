package app.linkpoint.viewer.audio

import android.content.Context
import android.util.Log
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.SlData
import app.linkpoint.core.voice.VoiceSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/**
 * Connects the session to the speakers: feeds simulator sound events to a [SoundScene], re-places
 * every 3D sound relative to the camera or avatar ten times a second, respects the resident's
 * mute list and mixer settings, and exposes active nearby sound sources for diagnostics & muting.
 */
class SoundController(
    context: Context,
    private val session: ViewerSession,
    sounds: SoundFetcher,
    scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    soundStageDir: File? = null,
) {
    private val backend = AndroidSoundBackend(
        context = context,
        sounds = sounds,
        cacheDir = soundStageDir ?: File(context.cacheDir, "sounds"),
    )
    private val scene = SoundScene(
        backend = backend,
        assets = sounds,
        mutedIds = { session.mutedIds.value },
    )
    private val _playing = MutableStateFlow(0)

    /** How many 3D sound channels are playing right now. */
    val playing: StateFlow<Int> = _playing.asStateFlow()

    private val _activeSources = MutableStateFlow<List<ActiveSoundInfo>>(emptyList())

    /** Live list of audible 3D sound sources (for SoundScreen monitoring & 1-tap object mute). */
    val activeSources: StateFlow<List<ActiveSoundInfo>> = _activeSources.asStateFlow()

    /** Live Android 13+ Spatializer and head-tracking earbud status. */
    val spatializerStatus: StateFlow<SpatializerStatus> = backend.spatializerStatus

    @Volatile private var cameraPos: Vec3? = null

    @Volatile private var cameraForward: Vec3? = null

    @Volatile private var avatarPos: Vec3? = null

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

    init {
        backend.onFinished = scene::onChannelFinished
        scope.launch { session.soundEvents.collect { scene.onEvent(it) } }
        scope.launch {
            settings.collect { cfg ->
                scene.enabled = cfg.effectiveSoundOn
                scene.masterVolume = cfg.effectiveSoundVolume
                backend.setSpatialAudioEnabled(cfg.headTrackedSpatialAudio)
            }
        }
        // New region, new sounds: nothing from the old one should keep playing or fire late.
        scope.launch {
            session.region.map { it?.handle }.distinctUntilChanged().collect {
                scene.stopAll()
                _activeSources.value = emptyList()
            }
        }
        scope.launch {
            while (true) {
                delay(TICK_MS)
                try {
                    val region = session.region.value
                    val me = session.agentPosition.value
                    if (session.state.value != ConnectionState.CONNECTED || region == null || me == null) {
                        if (_playing.value != 0 || _activeSources.value.isNotEmpty()) {
                            scene.stopAll()
                            _playing.value = 0
                            _activeSources.value = emptyList()
                        }
                        continue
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
            }
        }
    }

    private fun pushVoiceSpatial(region: RegionInfo, speakerPos: Vec3) {
        if (session.voice.state.value != VoiceSessionState.CONNECTED || !session.voice.isSpatialChannel.value) {
            return
        }
        val sp = SlData.GlobalPos.fromRegionHandle(region.handle, speakerPos.x, speakerPos.y, speakerPos.z)
        val sh = SlData.Heading.fromYaw(session.bodyYawRadians)
        val useCam = settings.value.earsAtCamera
        val camEye = cameraPos
        val camFwd = cameraForward
        val lp: SlData.GlobalPos
        val lh: SlData.Heading
        if (useCam && camEye != null && camFwd != null) {
            lp = SlData.GlobalPos.fromRegionHandle(region.handle, camEye.x, camEye.y, camEye.z)
            lh = SlData.Heading.fromForward(camFwd.x, camFwd.y, camFwd.z)
        } else {
            lp = sp
            lh = sh
        }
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

    /** Switch staged sound directory and flush in-memory SoundPool samples when changing grids. */
    fun switchCacheDirectory(newDir: File) {
        scene.stopAll()
        _playing.value = 0
        _activeSources.value = emptyList()
        backend.resetForGridSwitch(newDir = newDir, clearOldDir = false)
    }

    /** Stop active 3D sounds, unload SoundPool samples, and delete staged Ogg files for the current grid. */
    fun clearStagedSounds() {
        scene.stopAll()
        _playing.value = 0
        _activeSources.value = emptyList()
        backend.clearStagedSounds()
    }

    fun release() {
        scene.stopAll()
        backend.release()
    }

    private companion object {
        const val TAG = "SoundController"
        const val TICK_MS = 100L
    }
}
