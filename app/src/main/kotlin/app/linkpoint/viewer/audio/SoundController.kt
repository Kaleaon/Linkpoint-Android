package app.linkpoint.viewer.audio

import android.content.Context
import android.util.Log
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.audio.SoundScene
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
) {
    private val backend = AndroidSoundBackend(context, sounds)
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

    @Volatile private var cameraPos: Vec3? = null
    @Volatile private var cameraForward: Vec3? = null

    /** Updated by [app.linkpoint.viewer.world.WorldRenderer] so Ears-at-Camera spatializes from the active 3D view. */
    fun updateCameraPose(eye: Vec3, lookAt: Vec3) {
        cameraPos = eye
        val dir = lookAt - eye
        val len = dir.length()
        if (len > 1e-4f) {
            cameraForward = dir * (1f / len)
        }
    }

    init {
        backend.onFinished = scene::onChannelFinished
        scope.launch { session.soundEvents.collect { scene.onEvent(it) } }
        scope.launch {
            settings.collect { cfg ->
                scene.enabled = cfg.effectiveSoundOn
                scene.masterVolume = cfg.effectiveSoundVolume
            }
        }
        // New region, new sounds: nothing from the old one should keep playing or fire late.
        scope.launch { session.region.map { it?.handle }.distinctUntilChanged().collect { scene.stopAll(); _activeSources.value = emptyList() } }
        scope.launch {
            while (true) {
                delay(TICK_MS)
                try {
                    val me = session.region.value?.position
                    if (session.state.value != ConnectionState.CONNECTED || me == null) {
                        if (_playing.value != 0 || _activeSources.value.isNotEmpty()) {
                            scene.stopAll()
                            _playing.value = 0
                            _activeSources.value = emptyList()
                        }
                        continue
                    }
                    val listener = resolveListener(Vec3(me[0], me[1], me[2]))
                    scene.tick(listener, session.scene)
                    _playing.value = scene.activeChannels
                    _activeSources.value = scene.activeSources
                } catch (e: Exception) {
                    Log.w(TAG, "Sound tick failed: ${e.message}")
                }
            }
        }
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

    fun release() {
        scene.stopAll()
        backend.release()
    }

    private companion object {
        const val TAG = "SoundController"
        const val TICK_MS = 100L
    }
}
