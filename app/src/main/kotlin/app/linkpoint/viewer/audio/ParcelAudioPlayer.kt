package app.linkpoint.viewer.audio

import android.content.Context
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamingCacheController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** What the Sound screen and HUD show for the parcel music stream and parcel media. */
data class ParcelAudioState(
    val musicUrl: String? = null,
    val customMusicUrl: String = "",
    val activeMusicUrl: String? = null,
    val music: StreamStatus = StreamStatus.IDLE,
    val musicMessage: String? = null,
    val musicMeta: StreamMeta = StreamMeta(),
    val media: ParcelMedia? = null,
    val mediaStatus: StreamStatus = StreamStatus.IDLE,
    val mediaMessage: String? = null,
    val mediaMeta: StreamMeta = StreamMeta(),
    /** True when the resident pressed Play for the parcel media (as opposed to the simulator commanding it). */
    val mediaStartedByUser: Boolean = false,
) {
    val isAnyStreamActive: Boolean
        get() = music == StreamStatus.PLAYING || music == StreamStatus.PREPARING ||
            mediaStatus == StreamStatus.PLAYING || mediaStatus == StreamStatus.PREPARING

    val nowPlayingBanner: String?
        get() = musicMeta.nowPlaying
            ?: musicMeta.station
            ?: mediaMeta.nowPlaying
            ?: mediaMeta.station
}

/**
 * Manages the parcel's two internet audio streams using Jetpack Media3 ([StreamPlayer]):
 *  - **music**: the parcel's music stream URL (or an optional resident-supplied custom stream
 *    override that works both on-parcel and offline/pre-login for radio streaming).
 *  - **media**: the parcel media when it is audio-only, controlled by simulator
 *    `ParcelMediaCommandMessage` or resident Play/Stop.
 */
class ParcelAudioPlayer(
    context: Context,
    private val session: ViewerSession,
    private val prefs: Prefs,
    scope: CoroutineScope,
    settings: StateFlow<AudioSettings>,
    cacheController: StreamingCacheController? = null,
) {
    private val _state = MutableStateFlow(ParcelAudioState(customMusicUrl = prefs.customMusicUrl))
    val state: StateFlow<ParcelAudioState> = _state
    private val userPlay = MutableStateFlow(false)
    private val customUrl = MutableStateFlow(prefs.customMusicUrl)

    private val music = StreamPlayer(context, scope, cacheController) { s, m, meta ->
        _state.value = _state.value.copy(music = s, musicMessage = m, musicMeta = meta)
    }
    private val media = StreamPlayer(context, scope, cacheController) { s, m, meta ->
        _state.value = _state.value.copy(mediaStatus = s, mediaMessage = m, mediaMeta = meta)
    }
    private var lastSeek = Float.NaN

    init {
        scope.launch(Dispatchers.Main) {
            combine(session.state, session.parcel, session.parcelMedia, session.mediaPlayback, settings) { st, parcel, pm, pb, cfg ->
                Inputs(st == ConnectionState.CONNECTED, parcel?.musicUrl?.takeIf { it.isNotBlank() }, pm, pb, cfg)
            }.combine(combine(userPlay, customUrl) { u, c -> u to c }) { inp, (user, custom) ->
                Triple(inp, user, custom)
            }.collect { (inp, user, custom) ->
                apply(inp, user, custom)
            }
        }
    }

    private class Inputs(
        val connected: Boolean,
        val musicUrl: String?,
        val media: ParcelMedia?,
        val playback: app.linkpoint.core.model.MediaPlayback,
        val cfg: AudioSettings,
    )

    /** The resident's own play / pause for the parcel media. */
    fun setUserPlay(play: Boolean) { userPlay.value = play }

    /** Set or clear a custom radio/stream URL override (takes precedence over parcel music URL when non-blank). */
    fun setCustomMusicUrl(url: String) {
        val clean = url.trim()
        prefs.customMusicUrl = clean
        customUrl.value = clean
    }

    /** Force reconnect the currently active music stream. */
    fun reconnectMusic() {
        music.reconnect()
    }

    fun releaseActivePlayersForCacheReset() {
        music.release()
        media.release()
    }

    fun reconnectActiveStreams() {
        music.reconnect()
        media.reconnect()
    }

    private fun apply(i: Inputs, user: Boolean, custom: String) {
        val effectiveMusicUrl = custom.takeIf { it.isNotBlank() } ?: i.musicUrl
        // Allow custom radio stream even when not on a music-enabled parcel; parcel streams require connection.
        val allowMusicHere = if (custom.isNotBlank()) true else i.connected
        val musicWanted = allowMusicHere && i.cfg.effectiveMusicOn && effectiveMusicUrl != null
        music.update(
            url = if (musicWanted) effectiveMusicUrl else null,
            play = musicWanted,
            loop = true,
            volume = i.cfg.effectiveMusicVolume,
        )

        val audio = i.media?.takeIf { it.isAudioOnly && it.url.isNotBlank() }
        val simulatorPlays = i.playback.state == MediaState.PLAYING
        val mediaWanted = i.connected && i.cfg.effectiveMediaOn && audio != null && (simulatorPlays || user)
        media.update(
            url = if (i.connected && i.cfg.effectiveMediaOn) audio?.url else null,
            play = mediaWanted,
            loop = i.playback.loop || (audio?.loop == true),
            volume = i.cfg.effectiveMediaVolume,
        )
        if (audio != null && i.playback.timeSeconds != lastSeek) {
            if (i.playback.timeSeconds > 0f) media.seekTo((i.playback.timeSeconds * 1000).toInt())
            lastSeek = i.playback.timeSeconds
        }
        _state.value = _state.value.copy(
            musicUrl = i.musicUrl,
            customMusicUrl = custom,
            activeMusicUrl = effectiveMusicUrl,
            media = i.media,
            mediaStartedByUser = user,
        )
    }

    fun release() {
        music.release()
        media.release()
    }
}
