package app.linkpoint.viewer.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Pure, immutable display fields derived from [StreamMeta] and parcel/region context for both
 * Media3 [MediaMetadata] and [app.linkpoint.viewer.ViewerService] `MediaStyle` notifications.
 */
data class ParcelMediaDisplayMetadata(
    val title: String,
    val artist: String? = null,
    val station: String? = null,
    val subtitle: String? = null,
) {
    fun toMediaMetadata(): MediaMetadata = MediaMetadata.Builder()
        .setTitle(title)
        .setDisplayTitle(title)
        .setArtist(artist)
        .setStation(station)
        .setSubtitle(subtitle)
        .build()
}

/**
 * Pure state snapshot observed by [app.linkpoint.viewer.ViewerService] to publish or dismiss the
 * parcel audio `MediaStyle` notification.
 */
data class ParcelMediaNotificationState(
    val active: Boolean = false,
    val isPlaying: Boolean = false,
    val metadata: ParcelMediaDisplayMetadata? = null,
    val mediaSession: MediaSession? = null,
)

/** Pure mapping rules from [StreamMeta] + parcel/region context to Media3 [MediaMetadata]. */
object ParcelAudioMediaMetadataMapper {
    fun formatLocationSubtitle(
        parcelName: String?,
        regionName: String?,
    ): String? {
        val parcel = parcelName?.trim()?.takeIf { it.isNotEmpty() }
        val region = regionName?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            parcel != null && region != null && !parcel.equals(region, ignoreCase = true) -> "$parcel · $region"
            parcel != null -> parcel
            region != null -> region
            else -> null
        }
    }

    fun toDisplayMetadata(
        meta: StreamMeta,
        parcelName: String?,
        regionName: String?,
        fallbackTitle: String,
        hideLocation: Boolean = false,
    ): ParcelMediaDisplayMetadata {
        val nowPlaying = meta.nowPlaying?.trim()?.takeIf { it.isNotEmpty() }
        val station = meta.station?.trim()?.takeIf { it.isNotEmpty() }
        val parcel = if (hideLocation) null else parcelName?.trim()?.takeIf { it.isNotEmpty() }
        val region = if (hideLocation) null else regionName?.trim()?.takeIf { it.isNotEmpty() }
        val subtitle = formatLocationSubtitle(parcel, region)

        val title = nowPlaying ?: station ?: parcel ?: fallbackTitle
        val artist = when {
            nowPlaying != null -> station ?: subtitle
            station != null -> subtitle
            parcel != null -> region?.takeUnless { it.equals(parcel, ignoreCase = true) }
            else -> null
        }

        return ParcelMediaDisplayMetadata(
            title = title,
            artist = artist,
            station = station,
            subtitle = subtitle,
        )
    }

    fun toMediaMetadata(
        meta: StreamMeta,
        parcelName: String?,
        regionName: String?,
        fallbackTitle: String,
        hideLocation: Boolean = false,
    ): MediaMetadata = toDisplayMetadata(
        meta = meta,
        parcelName = parcelName,
        regionName = regionName,
        fallbackTitle = fallbackTitle,
        hideLocation = hideLocation,
    ).toMediaMetadata()
}

/**
 * Pure playback control rules for [ParcelAudioPlayer] transport actions (Play, Pause, Stop) from
 * lock-screen notifications and Bluetooth AVRCP media buttons.
 */
internal object ParcelAudioPlaybackControlLogic {
    fun allowsParcelStreams(state: ConnectionState): Boolean = state == ConnectionState.CONNECTED || state == ConnectionState.RECONNECTING

    fun isMeteredGateBlocking(
        dataSaverActive: Boolean,
        meteredOverrideActive: Boolean,
    ): Boolean = dataSaverActive && !meteredOverrideActive

    fun shouldPlayMusic(
        allowMusicHere: Boolean,
        effectiveMusicOn: Boolean,
        effectiveMusicUrl: String?,
        stoppedMusicUrl: String?,
        meteredBlocked: Boolean = false,
    ): Boolean {
        if (meteredBlocked || !allowMusicHere || !effectiveMusicOn || effectiveMusicUrl.isNullOrBlank()) return false
        return stoppedMusicUrl != effectiveMusicUrl
    }

    fun shouldKeepSessionActive(
        musicConfigured: Boolean,
        mediaConfigured: Boolean,
        masterMuted: Boolean,
        mutedForBackground: Boolean = false,
    ): Boolean = !masterMuted && !mutedForBackground && (musicConfigured || mediaConfigured)

    /**
     * Retains [ParcelAudioState.mediaContinuityActive] across full auto-reconnect (`DISCONNECTED`,
     * `CONNECTING`, and pre-parcel `CONNECTED`) when audio continuity was already active and master
     * audio is unmuted, while dropping continuity on mute, background mute, logout, terminal
     * disconnect, or once the reconnected session receives parcel data without an active stream.
     */
    fun shouldRetainMediaContinuity(
        musicConfigured: Boolean,
        mediaConfigured: Boolean,
        masterMuted: Boolean,
        wasContinuityActive: Boolean,
        reconnectContinuityActive: Boolean,
        awaitingPostReconnectParcel: Boolean,
        connectionState: ConnectionState,
        hasParcelData: Boolean,
        mutedForBackground: Boolean = false,
        userPaused: Boolean = false,
    ): Boolean {
        if (masterMuted || mutedForBackground) return false
        if (musicConfigured || mediaConfigured) {
            if (!userPaused) return true
            return allowsParcelStreams(connectionState) ||
                (reconnectContinuityActive && connectionState != ConnectionState.LOGGING_OUT)
        }
        if (!wasContinuityActive) return false
        if (reconnectContinuityActive && connectionState != ConnectionState.LOGGING_OUT) {
            return true
        }
        return awaitingPostReconnectParcel &&
            connectionState == ConnectionState.CONNECTED &&
            !hasParcelData
    }

    fun canResumeFromMediaControls(masterMuted: Boolean): Boolean = !masterMuted

    data class LocalPlaybackOutput(
        val musicWanted: Boolean,
        val mediaWanted: Boolean,
        val focusWanted: Boolean,
        val allowAudioOutput: Boolean,
        val musicVolume: Float,
        val mediaVolume: Float,
    )

    fun resolveLocalPlaybackOutput(
        musicWanted: Boolean,
        mediaWanted: Boolean,
        cfg: AudioSettings,
        appInForeground: Boolean,
        focusState: MediaFocusState,
        sleepFadeMultiplier: Float = 1f,
        mutedForBackground: Boolean = cfg.isMutedForForegroundState(appInForeground),
    ): LocalPlaybackOutput {
        val localMusicWanted = musicWanted && !mutedForBackground
        val localMediaWanted = mediaWanted && !mutedForBackground
        val allowAudioOutput = !mutedForBackground && focusState != MediaFocusState.PAUSED
        val focusScale = if (focusState == MediaFocusState.DUCKED) {
            AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER
        } else {
            1f
        }
        val sleepFadeScale = if (sleepFadeMultiplier.isFinite()) {
            sleepFadeMultiplier.coerceIn(0f, 1f)
        } else {
            1f
        }
        val volumeScale = if (mutedForBackground) 0f else focusScale * sleepFadeScale
        return LocalPlaybackOutput(
            musicWanted = localMusicWanted,
            mediaWanted = localMediaWanted,
            focusWanted = localMusicWanted || localMediaWanted,
            allowAudioOutput = allowAudioOutput,
            musicVolume = cfg.effectiveMusicVolume * volumeScale,
            mediaVolume = cfg.effectiveMediaVolume * volumeScale,
        )
    }
}

/**
 * [ForwardingPlayer] wrapping [StreamPlayer]'s active [androidx.media3.exoplayer.ExoPlayer] so
 * Media3 [MediaSession] exposes live ICY/parcel [MediaMetadata] and routes Bluetooth AVRCP /
 * lock-screen Play, Pause, and Stop commands back through [ParcelAudioPlayer].
 */
@OptIn(UnstableApi::class)
internal class MetadataForwardingPlayer(
    wrapped: Player,
    initialMetadata: MediaMetadata,
    private val onPlayCommand: () -> Unit,
    private val onPauseCommand: () -> Unit,
    private val onStopCommand: () -> Unit,
) : ForwardingPlayer(wrapped) {
    @Volatile
    private var currentMetadata: MediaMetadata = initialMetadata
    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    fun updateMetadata(metadata: MediaMetadata) {
        if (currentMetadata == metadata) return
        currentMetadata = metadata
        val events = Player.Events(
            FlagSet.Builder()
                .add(Player.EVENT_MEDIA_METADATA_CHANGED)
                .build(),
        )
        for (listener in listeners) {
            listener.onMediaMetadataChanged(metadata)
            listener.onEvents(this, events)
        }
    }

    override fun getMediaMetadata(): MediaMetadata = currentMetadata

    override fun getCurrentMediaItem(): MediaItem? {
        val base = super.getCurrentMediaItem() ?: return null
        return base.buildUpon().setMediaMetadata(currentMetadata).build()
    }

    override fun isCommandAvailable(command: Int): Boolean = when (command) {
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_STOP,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        -> true

        else -> super.isCommandAvailable(command)
    }

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands()
        .buildUpon()
        .addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_STOP,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        )
        .build()

    override fun addListener(listener: Player.Listener) {
        val _ = listeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        val _ = listeners.remove(listener)
        super.removeListener(listener)
    }

    override fun play() {
        onPlayCommand()
    }

    override fun pause() {
        onPauseCommand()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) {
            onPlayCommand()
        } else {
            onPauseCommand()
        }
    }

    override fun stop() {
        onStopCommand()
    }
}

/** Handle abstracting a Media3 [MediaSession] for deterministic unit testing and leak-free release. */
interface ManagedMediaSession {
    val mediaSession: MediaSession?
    fun release()
}

/** Factory creating a [ManagedMediaSession] for a [Player]. */
fun interface MediaSessionFactory {
    fun create(player: Player): ManagedMediaSession?
}

/**
 * Validates whether a Media3 [MediaSession.ControllerInfo] caller is trusted to trigger
 * background headset Push-to-Talk microphone activation.
 *
 * Permits only trusted system/Bluetooth media-button dispatchers, Linkpoint's own UID, or
 * Media3's media notification controller so untrusted third-party apps binding to the exported
 * [ParcelAudioMediaLibraryService] cannot forge `KEYCODE_HEADSETHOOK` intents to open the mic.
 */
@OptIn(UnstableApi::class)
fun isTrustedHeadsetPttMediaButtonCaller(
    session: MediaSession,
    controllerInfo: MediaSession.ControllerInfo,
    selfUid: Int = Process.myUid(),
): Boolean {
    val uid = controllerInfo.uid
    if (uid == Process.SYSTEM_UID || uid == Process.BLUETOOTH_UID || uid == selfUid) {
        return true
    }
    return session.isMediaNotificationController(controllerInfo)
}

/**
 * [MediaSession.Callback] that intercepts `ACTION_MEDIA_BUTTON` events for background headset
 * Push-to-Talk before falling back to Media3's default parcel-audio transport handling.
 */
@OptIn(UnstableApi::class)
class ParcelAudioMediaSessionCallback(
    private val onMediaButtonEvent: (Intent) -> Boolean,
) : MediaSession.Callback {
    override fun onMediaButtonEvent(
        session: MediaSession,
        controllerInfo: MediaSession.ControllerInfo,
        intent: Intent,
    ): Boolean {
        if (isTrustedHeadsetPttMediaButtonCaller(session, controllerInfo) && onMediaButtonEvent(intent)) {
            return true
        }
        return super.onMediaButtonEvent(session, controllerInfo, intent)
    }
}

/**
 * Lightweight no-op [SimpleBasePlayer] backing the standalone [MediaSession] while spatial voice
 * holds `FOREGROUND_SERVICE_TYPE_MICROPHONE` with `HEADSET_HOOK` PTT bound and parcel audio is
 * stopped. Keeps Media3 ready to receive background `ACTION_MEDIA_BUTTON` events without claiming
 * active media playback.
 */
internal const val MEDIA_ID_HEADSET_PTT_STANDBY = "linkpoint_headset_ptt_standby"

@OptIn(UnstableApi::class)
internal class HeadsetPttStandbyPlayer(
    looper: Looper,
) : SimpleBasePlayer(looper) {
    override fun getState(): State {
        val commands = Player.Commands.Builder()
            .add(Player.COMMAND_PLAY_PAUSE)
            .build()
        val standbyItem = androidx.media3.common.MediaItem.Builder()
            .setMediaId(MEDIA_ID_HEADSET_PTT_STANDBY)
            .setMediaMetadata(MediaMetadata.EMPTY)
            .build()
        val standbyItemData = MediaItemData.Builder(MEDIA_ID_HEADSET_PTT_STANDBY)
            .setMediaItem(standbyItem)
            .setMediaMetadata(MediaMetadata.EMPTY)
            .setIsDynamic(true)
            .build()
        return State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(Player.STATE_READY)
            .setPlaylistMetadata(MediaMetadata.EMPTY)
            .setPlaylist(listOf(standbyItemData))
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = Futures.immediateVoidFuture()
}

/**
 * Manages the lifecycle of the single Media3 [MediaSession] bound to [ParcelAudioPlayer]'s active
 * [StreamPlayer] instance.
 *
 * Guarantees:
 * - Never holds more than one active [MediaSession] at a time (releases previous before creating).
 * - Updates [MediaMetadata] in place when [StreamMeta] or parcel/region changes without interrupting
 *   audio playback.
 * - Retains a lightweight standby [MediaSession] while `headsetPttStandby` is active so background
 *   headset hook PTT stays reachable even when parcel audio is stopped.
 * - Releases the [MediaSession] cleanly whenever playback stops, mutes, disconnects, or when
 *   [release] is called (e.g., from [app.linkpoint.viewer.ViewerService.onDestroy]).
 */
@OptIn(UnstableApi::class)
class ParcelAudioMediaSessionController(
    private val sessionFactory: MediaSessionFactory,
    private val onPlayCommand: () -> Unit,
    private val onPauseCommand: () -> Unit,
    private val onStopCommand: () -> Unit,
    private val standbyPlayerFactory: () -> Player = { HeadsetPttStandbyPlayer(Looper.getMainLooper()) },
) {
    constructor(
        context: Context,
        onPlayCommand: () -> Unit,
        onPauseCommand: () -> Unit,
        onStopCommand: () -> Unit,
        onMediaButtonEvent: (Intent) -> Boolean = { false },
    ) : this(
        sessionFactory = defaultSessionFactory(context.applicationContext, onMediaButtonEvent),
        onPlayCommand = onPlayCommand,
        onPauseCommand = onPauseCommand,
        onStopCommand = onStopCommand,
    )

    private var boundRawPlayer: Player? = null
    private var forwardingPlayer: MetadataForwardingPlayer? = null
    private var managedSession: ManagedMediaSession? = null
    private var standbySessionActive: Boolean = false
    private var externalSession: MediaSession? = null
    private var externalStateSync: ((active: Boolean, isPlaying: Boolean, metadata: MediaMetadata?, standby: Boolean) -> Unit)? = null
    private var lastSyncedMediaMetadata: MediaMetadata? = null

    private val _notificationState = MutableStateFlow(ParcelMediaNotificationState())
    val notificationState: StateFlow<ParcelMediaNotificationState> = _notificationState

    val activeSession: MediaSession?
        get() = externalSession ?: managedSession?.mediaSession

    val isSessionActive: Boolean
        get() = externalSession != null || managedSession != null

    val isStandbySessionActive: Boolean
        get() = (externalSession != null || managedSession != null) && standbySessionActive

    val hasExternalSession: Boolean
        get() = externalSession != null

    val currentMediaMetadata: MediaMetadata?
        get() = forwardingPlayer?.mediaMetadata ?: lastSyncedMediaMetadata

    /**
     * Releases any standalone [MediaSession] before an external owner (such as
     * [ParcelAudioMediaLibraryService]) creates the authoritative `MediaLibrarySession` with
     * [SESSION_ID], guaranteeing no duplicate session ID collision.
     */
    fun releaseStandaloneSession() {
        releaseSessionOnly()
    }

    /**
     * Registers an externally-owned authoritative [MediaSession] (e.g., `MediaLibrarySession` from
     * [ParcelAudioMediaLibraryService]). Releases any standalone session first and routes subsequent
     * [sync] calls to [onStateSync] and [notificationState] without creating duplicate sessions.
     */
    fun attachExternalSession(
        session: MediaSession,
        onStateSync: (
            active: Boolean,
            isPlaying: Boolean,
            metadata: MediaMetadata?,
            standby: Boolean,
        ) -> Unit = { _, _, _, _ -> },
    ) {
        releaseSessionOnly()
        externalSession = session
        externalStateSync = onStateSync
    }

    /**
     * Detaches a previously attached external [MediaSession] when its owning service is destroyed.
     * The caller is responsible for releasing [session].
     */
    fun detachExternalSession(session: MediaSession) {
        if (externalSession !== session) return
        externalSession = null
        externalStateSync = null
        standbySessionActive = false
        lastSyncedMediaMetadata = null
        if (_notificationState.value.mediaSession === session) {
            _notificationState.value = ParcelMediaNotificationState()
        }
    }

    fun sync(
        player: Player?,
        active: Boolean,
        meta: StreamMeta,
        parcelName: String?,
        regionName: String?,
        fallbackTitle: String,
        isPlaying: Boolean,
        hideLocation: Boolean = false,
        headsetPttStandby: Boolean = false,
    ) {
        val authoritativeExternal = externalSession
        if (authoritativeExternal != null) {
            if (!active) {
                standbySessionActive = headsetPttStandby
                lastSyncedMediaMetadata = null
                externalStateSync?.invoke(false, false, null, headsetPttStandby)
                if (_notificationState.value.active || _notificationState.value.mediaSession != null) {
                    _notificationState.value = ParcelMediaNotificationState()
                }
                return
            }
            standbySessionActive = false
            val displayMetadata = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
                meta = meta,
                parcelName = parcelName,
                regionName = regionName,
                fallbackTitle = fallbackTitle,
                hideLocation = hideLocation,
            )
            val mediaMetadata = displayMetadata.toMediaMetadata()
            lastSyncedMediaMetadata = mediaMetadata
            externalStateSync?.invoke(true, isPlaying, mediaMetadata, false)
            _notificationState.value = ParcelMediaNotificationState(
                active = true,
                isPlaying = isPlaying,
                metadata = displayMetadata,
                mediaSession = authoritativeExternal,
            )
            return
        }

        if (!active || player == null) {
            if (headsetPttStandby) {
                syncStandbySession()
            } else {
                release()
            }
            return
        }

        val displayMetadata = ParcelAudioMediaMetadataMapper.toDisplayMetadata(
            meta = meta,
            parcelName = parcelName,
            regionName = regionName,
            fallbackTitle = fallbackTitle,
            hideLocation = hideLocation,
        )
        val mediaMetadata = displayMetadata.toMediaMetadata()

        if (standbySessionActive || boundRawPlayer !== player || managedSession == null) {
            releaseSessionOnly()
            val wrapper = MetadataForwardingPlayer(
                wrapped = player,
                initialMetadata = mediaMetadata,
                onPlayCommand = onPlayCommand,
                onPauseCommand = onPauseCommand,
                onStopCommand = onStopCommand,
            )
            val created = runCatching { sessionFactory.create(wrapper) }
                .onFailure { err -> Log.w(TAG, "Failed to create parcel audio MediaSession", err) }
                .getOrNull()
            if (created == null) {
                boundRawPlayer = null
                forwardingPlayer = null
                managedSession = null
                standbySessionActive = false
                lastSyncedMediaMetadata = null
                _notificationState.value = ParcelMediaNotificationState()
                return
            }
            boundRawPlayer = player
            forwardingPlayer = wrapper
            managedSession = created
            standbySessionActive = false
            lastSyncedMediaMetadata = mediaMetadata
        } else {
            forwardingPlayer?.updateMetadata(mediaMetadata)
            lastSyncedMediaMetadata = mediaMetadata
        }

        _notificationState.value = ParcelMediaNotificationState(
            active = true,
            isPlaying = isPlaying,
            metadata = displayMetadata,
            mediaSession = managedSession?.mediaSession,
        )
    }

    private fun syncStandbySession() {
        lastSyncedMediaMetadata = null
        externalStateSync?.invoke(false, false, null, false)
        if (_notificationState.value.active || _notificationState.value.mediaSession != null) {
            _notificationState.value = ParcelMediaNotificationState()
        }
        if (standbySessionActive && managedSession != null) {
            return
        }
        releaseSessionOnly()
        val standbyPlayer = runCatching { standbyPlayerFactory() }
            .onFailure { err -> Log.w(TAG, "Failed to create headset PTT standby player", err) }
            .getOrNull() ?: return
        val created = runCatching { sessionFactory.create(standbyPlayer) }
            .onFailure { err -> Log.w(TAG, "Failed to create headset PTT standby MediaSession", err) }
            .getOrNull() ?: return
        managedSession = created
        standbySessionActive = true
    }

    /** Idempotently releases any standalone [MediaSession] and clears notification state. */
    fun release() {
        releaseSessionOnly()
        lastSyncedMediaMetadata = null
        externalStateSync?.invoke(false, false, null, false)
        if (_notificationState.value.active || _notificationState.value.mediaSession != null) {
            _notificationState.value = ParcelMediaNotificationState()
        }
    }

    private fun releaseSessionOnly() {
        val existing = managedSession
        managedSession = null
        standbySessionActive = false
        boundRawPlayer = null
        forwardingPlayer = null
        if (existing != null) {
            val _ = runCatching { existing.release() }
                .onFailure { err -> Log.w(TAG, "Error releasing parcel audio MediaSession", err) }
        }
    }

    companion object {
        private const val TAG = "ParcelAudioMediaSession"
        const val SESSION_ID = "linkpoint_parcel_audio"
        private const val REQ_SESSION_ACTIVITY = 4001

        private fun defaultSessionFactory(
            appContext: Context,
            onMediaButtonEvent: (Intent) -> Boolean,
        ): MediaSessionFactory = MediaSessionFactory { player ->
            val openIntent = MediaAudioHostBridge.createMainActivityIntent(appContext).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val sessionActivity = PendingIntent.getActivity(
                appContext,
                REQ_SESSION_ACTIVITY,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val session = MediaSession.Builder(appContext, player)
                .setId(SESSION_ID)
                .setSessionActivity(sessionActivity)
                .setCallback(ParcelAudioMediaSessionCallback(onMediaButtonEvent))
                .build()
            object : ManagedMediaSession {
                override val mediaSession: MediaSession = session
                override fun release() {
                    session.release()
                }
            }
        }
    }
}
