package app.linkpoint.viewer.audio

import android.content.Context
import androidx.media3.session.MediaSession
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaDomainPolicy
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibraryCodec
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.data.TrackJournalEntry
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.mediaFilterEnabled
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.media.CastSessionCoordinator
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.media.PreCastValidationResult
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Resident-controlled override for parcel audio-only media playback so the user can always
 * halt simulator-started media (`ParcelMediaCommandMessage`) in one tap (WCAG 2.2 SC 1.4.2 / 4.1.2).
 */
enum class MediaUserOverride {
    /** Follow the simulator's `ParcelMediaCommandMessage` state (`PLAY`/`LOOP`/`PAUSE`/`STOP`). */
    FOLLOW_SIMULATOR,

    /** Resident explicitly requested playback even while the simulator state is stopped/paused. */
    FORCE_PLAY,

    /** Resident explicitly stopped playback, overriding simulator `PLAY`/`LOOP` until reset or resumed. */
    FORCE_STOP,
}

/** Pure state-transition rules for [ParcelAudioPlayer] media overrides, shared with JVM unit tests. */
internal object ParcelMediaOverrideLogic {
    fun reconcileOverride(
        currentOverride: MediaUserOverride,
        previousMediaUrl: String?,
        currentMediaUrl: String?,
        simulatorState: MediaState,
    ): MediaUserOverride {
        if (previousMediaUrl != currentMediaUrl) {
            return MediaUserOverride.FOLLOW_SIMULATOR
        }
        if (currentOverride == MediaUserOverride.FORCE_STOP && simulatorState == MediaState.STOPPED) {
            return MediaUserOverride.FOLLOW_SIMULATOR
        }
        return currentOverride
    }

    fun shouldPlayMedia(
        connected: Boolean,
        mediaOn: Boolean,
        hasAudioMedia: Boolean,
        simulatorState: MediaState,
        override: MediaUserOverride,
        meteredBlocked: Boolean = false,
    ): Boolean {
        if (meteredBlocked || !connected || !mediaOn || !hasAudioMedia) return false
        return when (override) {
            MediaUserOverride.FOLLOW_SIMULATOR -> simulatorState == MediaState.PLAYING
            MediaUserOverride.FORCE_PLAY -> true
            MediaUserOverride.FORCE_STOP -> false
        }
    }

    fun nextOverrideForToggle(
        currentlyPlaying: Boolean,
        simulatorState: MediaState,
    ): MediaUserOverride = if (currentlyPlaying) {
        if (simulatorState == MediaState.PLAYING) {
            MediaUserOverride.FORCE_STOP
        } else {
            MediaUserOverride.FOLLOW_SIMULATOR
        }
    } else {
        if (simulatorState == MediaState.PLAYING) {
            MediaUserOverride.FOLLOW_SIMULATOR
        } else {
            MediaUserOverride.FORCE_PLAY
        }
    }
}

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
    /** Active resident override for parcel audio media playback. */
    val mediaOverride: MediaUserOverride = MediaUserOverride.FOLLOW_SIMULATOR,
    /** True when parcel audio media playback is currently wanted/active (either simulator-driven or user-started). */
    val mediaWanted: Boolean = false,
    /** True when automatic parcel music or audio media is currently held by the metered data saver gate. */
    val meteredPaused: Boolean = false,
    /** True when the resident explicitly chose to play parcel audio on a metered network for this session. */
    val meteredOverrideActive: Boolean = false,
    /**
     * True while a parcel/custom audio session remains configured and unmuted so [app.linkpoint.viewer.ViewerService]
     * retains `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` across transient background pauses and reconnects.
     */
    val mediaContinuityActive: Boolean = false,
    /** True when local parcel audio is suppressed by `muteWhenMinimized` without an active user-intent override. */
    val backgroundMuted: Boolean = false,
    /** Normalized domain currently blocked by the media filter for parcel music, if any. */
    val musicFilterBlockedDomain: String? = null,
    /** Normalized domain awaiting resident approval for parcel music, if any. */
    val musicFilterPendingDomain: String? = null,
    /** Normalized domain currently blocked by the media filter for parcel audio media, if any. */
    val mediaFilterBlockedDomain: String? = null,
    /** Normalized domain awaiting resident approval for parcel audio media, if any. */
    val mediaFilterPendingDomain: String? = null,
) {
    /** True while parcel audio media is playing, buffering, or actively commanded to play. */
    val isMediaPlaying: Boolean
        get() = mediaWanted || mediaStatus == StreamStatus.PLAYING || mediaStatus == StreamStatus.PREPARING

    val isAnyStreamActive: Boolean
        get() = music == StreamStatus.PLAYING || music == StreamStatus.PREPARING ||
            mediaStatus == StreamStatus.PLAYING || mediaStatus == StreamStatus.PREPARING

    val nowPlayingBanner: String?
        get() = musicMeta.nowPlaying
            ?: musicMeta.station
            ?: mediaMeta.nowPlaying
            ?: mediaMeta.station
}

/** Preferred audio source selected from Android Auto or media controls without overwriting saved preferences. */
enum class ParcelAudioSourcePreference {
    /** Default precedence: custom stream override if set, otherwise current parcel music. */
    DEFAULT,

    /** Explicitly play the current parcel's music stream when available. */
    PARCEL_MUSIC,

    /** Explicitly play the saved custom radio stream URL when non-blank. */
    CUSTOM_STREAM,
}

/** Snapshot of current parcel/custom audio availability for Android Auto browse tree generation. */
data class ParcelAudioBrowseSnapshot(
    val connected: Boolean,
    val parcelName: String?,
    val regionName: String?,
    val parcelMusicUrl: String?,
    val musicMeta: StreamMeta,
    val parcelMediaUrl: String?,
    val mediaMeta: StreamMeta,
    val customMusicUrl: String,
    val hideLocation: Boolean,
    val masterMuted: Boolean,
    val backgroundMuted: Boolean = false,
    val meteredBlocked: Boolean,
    val isMusicPlaying: Boolean,
    val isMediaPlaying: Boolean,
    val bookmarks: List<StreamBookmark> = emptyList(),
    val briefingDigestCount: Int = 0,
    val briefingPlaying: Boolean = false,
    val briefingActiveSubtitle: String? = null,
    val privacyShieldActive: Boolean = false,
)

/**
 * Manages the parcel's two internet audio streams using Jetpack Media3 ([StreamPlayer]):
 *  - **music**: the parcel's music stream URL (or an optional resident-supplied custom stream
 *    override that works both on-parcel and offline/pre-login for radio streaming).
 *  - **media**: the parcel media when it is audio-only, controlled by simulator
 *    `ParcelMediaCommandMessage` or resident Play/Stop override.
 */
class ParcelAudioPlayer(
    context: Context,
    private val session: ViewerSession,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val settings: StateFlow<AudioSettings>,
    cacheController: StreamingCacheController? = null,
    private val audioFocusCoordinator: AppAudioFocusCoordinator? = null,
    private val dataSaverActive: StateFlow<Boolean> = MutableStateFlow(false),
    mediaPlayerFactory: MediaPlayerFactory? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val hideLocation: StateFlow<Boolean> = MutableStateFlow(false),
    private val streamLibraryStore: StreamLibraryStore = StreamLibraryStore(
        StreamLibraryStore.defaultFile(context.applicationContext),
    ),
    private val trackJournalStore: TrackJournalStore = TrackJournalStore(
        TrackJournalStore.defaultRootDir(context.applicationContext),
    ),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val autoReconnectActive: StateFlow<Boolean> = MutableStateFlow(false),
    private val musicBeatProcessor: ParcelAudioBeatProcessor? = null,
    private val onMusicPlaybackInactive: () -> Unit = {},
    private val headsetPttStandbyActive: StateFlow<Boolean> = MutableStateFlow(false),
    private val onMediaButtonEvent: (android.content.Intent) -> Boolean = { false },
    private val mediaDomainFilter: MediaDomainFilterStore? = null,
    private val castCoordinator: CastSessionCoordinator? = null,
    private val sleepTimerVolumeMultiplier: StateFlow<Float> = MutableStateFlow(1f),
    private val sleepTimerActive: StateFlow<Boolean> = MutableStateFlow(false),
    private val onManualPlaybackStopped: () -> Unit = {},
    private val appInForeground: StateFlow<Boolean> = MutableStateFlow(true),
) {
    private val appContext = context.applicationContext
    private val resolvedMediaPlayerFactory: MediaPlayerFactory = mediaPlayerFactory ?: MediaPlayerFactory(
        deviceTierProvider = { prefs.deviceTierDefaults.tier },
        memoryBudgetProvider = {
            MemoryBudgetProfile.forAndroidContext(
                context = appContext,
                vramBudgetMb = prefs.vramBudgetMb,
            )
        },
        registry = ActiveExoPlayerRegistry(),
    )
    private val _state = MutableStateFlow(ParcelAudioState(customMusicUrl = prefs.customMusicUrl))
    val state: StateFlow<ParcelAudioState> = _state
    private val libraryLock = Any()
    private var boundAccountScope: String? = null
    private var trackJournalGeneration: Long = 0L
    private val libraryIoDispatcher: CoroutineDispatcher = ioDispatcher.limitedParallelism(1)
    private var libraryHydrated = false
    private var libraryDirty = false
    private val removedBookmarkIdsBeforeHydration = mutableSetOf<String>()
    private val _trackJournal = MutableStateFlow<List<TrackJournalEntry>>(emptyList())
    val trackJournal: StateFlow<List<TrackJournalEntry>> = _trackJournal
    private val _bookmarks = MutableStateFlow<List<StreamBookmark>>(emptyList())
    val bookmarks: StateFlow<List<StreamBookmark>> = _bookmarks
    private val mediaOverride = MutableStateFlow(MediaUserOverride.FOLLOW_SIMULATOR)
    private val customUrl = MutableStateFlow(prefs.customMusicUrl)
    private val userPaused = MutableStateFlow(false)
    private val stoppedMusicUrl = MutableStateFlow<String?>(null)
    private val meteredAudioOverride = MutableStateFlow(false)
    private val backgroundMuteOverride = MutableStateFlow(false)
    private val sourcePreference = MutableStateFlow(ParcelAudioSourcePreference.DEFAULT)

    private val mediaSessionController = ParcelAudioMediaSessionController(
        context = appContext,
        onPlayCommand = ::playFromMediaControls,
        onPauseCommand = ::pauseFromMediaControls,
        onStopCommand = ::stopFromMediaControls,
        onMediaButtonEvent = onMediaButtonEvent,
    )

    /** Active Media3 [MediaSession] when parcel or custom radio audio is active, or `null`. */
    val activeMediaSession: MediaSession?
        get() = mediaSessionController.activeSession

    /** Observable state for [app.linkpoint.viewer.ViewerService]'s `MediaStyle` notification. */
    val mediaNotificationState: StateFlow<ParcelMediaNotificationState> =
        mediaSessionController.notificationState

    @Volatile private var lastUsingCustomUrl = false

    @Volatile private var currentParcelKey: String? = null

    private val totalNetworkBytesTransferred = AtomicLong(0L)

    /** Cumulative passive network bytes observed across parcel music and parcel audio media streams. */
    val networkBytesTransferred: Long
        get() = totalNetworkBytesTransferred.get()

    internal val music = StreamPlayer(
        context = context,
        scope = scope,
        mediaPlayerFactory = resolvedMediaPlayerFactory,
        isPrimaryAudio = true,
        cacheController = cacheController,
        audioProcessors = listOfNotNull(musicBeatProcessor),
        onPlayerChanged = { syncMediaSession() },
        onAudioBecomingNoisy = ::handleAudioBecomingNoisy,
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcher,
        domainFilterEvaluator = mediaDomainFilter?.let { filter ->
            { candidateUrl ->
                if (lastUsingCustomUrl || !settings.value.mediaFilterEnabled) {
                    MediaDomainPolicy.evaluate(candidateUrl, filterEnabled = false, emptySet(), emptySet())
                } else {
                    filter.evaluateUrl(candidateUrl, filterEnabled = true)
                }
            }
        },
        onDomainPromptRequired = mediaDomainFilter?.let { filter ->
            { candidateUrl ->
                val _ = filter.requestPrompt(candidateUrl, MediaFilterSource.PARCEL_MUSIC, currentParcelKey)
            }
        },
        onNetworkBytesTransferred = { bytes -> totalNetworkBytesTransferred.addAndGet(bytes) },
    ) { s, m, meta ->
        val wasPlaying = _state.value.music == StreamStatus.PLAYING
        _state.value = _state.value.copy(music = s, musicMessage = m, musicMeta = meta)
        if (wasPlaying && s != StreamStatus.PLAYING) {
            onMusicPlaybackInactive()
        }
        recordTrackFromStream(meta = meta, fallbackStreamUrl = _state.value.activeMusicUrl)
        syncMediaSession()
    }
    internal val media = StreamPlayer(
        context = context,
        scope = scope,
        mediaPlayerFactory = resolvedMediaPlayerFactory,
        isPrimaryAudio = false,
        cacheController = cacheController,
        onPlayerChanged = { syncMediaSession() },
        onAudioBecomingNoisy = ::handleAudioBecomingNoisy,
        ioDispatcher = ioDispatcher,
        mainDispatcher = mainDispatcher,
        domainFilterEvaluator = mediaDomainFilter?.let { filter ->
            { candidateUrl ->
                filter.evaluateUrl(candidateUrl, filterEnabled = settings.value.mediaFilterEnabled)
            }
        },
        onDomainPromptRequired = mediaDomainFilter?.let { filter ->
            { candidateUrl ->
                val _ = filter.requestPrompt(candidateUrl, MediaFilterSource.PARCEL_MEDIA, currentParcelKey)
            }
        },
        onNetworkBytesTransferred = { bytes -> totalNetworkBytesTransferred.addAndGet(bytes) },
    ) { s, m, meta ->
        _state.value = _state.value.copy(mediaStatus = s, mediaMessage = m, mediaMeta = meta)
        recordTrackFromStream(meta = meta, fallbackStreamUrl = _state.value.media?.url)
        syncMediaSession()
    }
    private var lastSeek = Float.NaN
    private var lastMediaUrl: String? = null
    private var lastEffectiveMusicUrl: String? = null
    private var lastConnectionState: ConnectionState = session.state.value

    @Volatile private var lastMusicConfigured = false

    @Volatile private var lastMediaConfigured = false

    @Volatile private var awaitingPostReconnectParcel = false

    @Volatile
    private var suspendedForCacheReset = false
    private var lastCastDispatchedUrl: String? = null
    private var lastCastDispatchedSource: CastMediaSource = CastMediaSource.NONE
    private var lastCastDispatchedTitle: String? = null
    private var lastCastDispatchedSubtitle: String? = null
    private var lastCastDispatchedLocationHidden: Boolean = false
    private var castDispatchJob: Job? = null
    private val onCastDisconnected: () -> Unit = {
        // On Cast disconnect, keep local playback paused until the user explicitly chooses to play on the phone.
        if (lastMusicConfigured || lastMediaConfigured) {
            userPaused.value = true
        }
        clearCastDispatchState()
    }

    private fun clearCastDispatchState() {
        castDispatchJob?.cancel()
        castDispatchJob = null
        lastCastDispatchedUrl = null
        lastCastDispatchedSource = CastMediaSource.NONE
        lastCastDispatchedTitle = null
        lastCastDispatchedSubtitle = null
        lastCastDispatchedLocationHidden = false
    }

    init {
        castCoordinator?.addOnDisconnectListener(onCastDisconnected)
        scope.launch(libraryIoDispatcher) {
            hydrateLibrary()
        }
        scope.launch(mainDispatcher) {
            headsetPttStandbyActive.collect {
                syncMediaSession()
            }
        }
        val focusFlow: StateFlow<MediaFocusState> =
            audioFocusCoordinator?.mediaFocusState ?: MutableStateFlow(MediaFocusState.GAINED)
        val focusLostPermanentlyFlow: StateFlow<Boolean> =
            audioFocusCoordinator?.mediaFocusLostPermanently ?: MutableStateFlow(false)
        val focusInputs = combine(focusFlow, focusLostPermanentlyFlow) { focusState, lostPermanently ->
            focusState to lostPermanently
        }
        scope.launch(mainDispatcher) {
            val baseInputs = combine(
                session.state,
                session.parcel,
                session.parcelMedia,
                session.mediaPlayback,
                settings,
            ) { st, parcel, pm, pb, cfg ->
                Inputs(
                    connectionState = st,
                    connected = ParcelAudioPlaybackControlLogic.allowsParcelStreams(st),
                    hasParcelData = parcel != null,
                    parcelLocalId = parcel?.localId,
                    musicUrl = parcel?.musicUrl?.takeIf { it.isNotBlank() },
                    parcelName = parcel?.name?.takeIf { it.isNotBlank() },
                    media = pm,
                    playback = pb,
                    cfg = cfg,
                )
            }
            val controlInputs = combine(
                mediaOverride,
                customUrl,
                focusInputs,
                userPaused,
                stoppedMusicUrl,
            ) { ov, c, (f, lostPermanently), paused, stoppedUrl ->
                ControlInputs(ov, c, f, lostPermanently, paused, stoppedUrl)
            }
            val reconnectContinuityFlow = combine(
                session.reconnectSnapshotActive,
                autoReconnectActive,
            ) { snapshotActive, reconnectActive ->
                snapshotActive || reconnectActive
            }
            val meteredInputs = combine(
                dataSaverActive,
                meteredAudioOverride,
                hideLocation,
                sourcePreference,
                reconnectContinuityFlow,
            ) { saverActive, meteredOverride, locationHidden, preferredSource, reconnectContinuity ->
                PolicyInputs(
                    dataSaverActive = saverActive,
                    meteredOverrideActive = meteredOverride,
                    hideLocation = locationHidden,
                    sourcePreference = preferredSource,
                    reconnectContinuityActive = reconnectContinuity,
                )
            }
            val domainFilterFlow: StateFlow<MediaFilterSnapshot> =
                mediaDomainFilter?.state ?: MutableStateFlow(MediaFilterSnapshot.EMPTY)
            val castRouteFlow: StateFlow<CastRouteState> =
                castCoordinator?.routeState ?: MutableStateFlow(CastRouteState())
            val backgroundMuteInputs = combine(
                appInForeground,
                backgroundMuteOverride,
                sleepTimerActive,
            ) { inForeground, bgOverride, sleepActive ->
                BackgroundMuteInputs(
                    appInForeground = inForeground,
                    backgroundMuteOverride = bgOverride,
                    sleepTimerActive = sleepActive,
                )
            }
            val filterCastAndFadeInputs = combine(
                domainFilterFlow,
                castRouteFlow,
                sleepTimerVolumeMultiplier,
                backgroundMuteInputs,
            ) { _, cast, sleepFade, bgMute ->
                Triple(cast, sleepFade, bgMute)
            }
            combine(baseInputs, controlInputs, session.region, meteredInputs, filterCastAndFadeInputs) { inp, ctrl, region, policy, (cast, sleepFade, bgMute) ->
                ApplySnapshot(
                    inputs = inp,
                    override = ctrl.override,
                    custom = ctrl.custom,
                    focusState = ctrl.focusState,
                    focusLostPermanently = ctrl.focusLostPermanently,
                    paused = ctrl.paused,
                    stoppedMusicUrl = ctrl.stoppedMusicUrl,
                    regionName = region?.name?.takeIf { it.isNotBlank() },
                    dataSaverActive = policy.dataSaverActive,
                    meteredOverrideActive = policy.meteredOverrideActive,
                    hideLocation = policy.hideLocation,
                    sourcePreference = policy.sourcePreference,
                    reconnectContinuityActive = policy.reconnectContinuityActive,
                    castState = cast,
                    sleepFadeMultiplier = sleepFade,
                    appInForeground = bgMute.appInForeground,
                    backgroundMuteOverride = bgMute.backgroundMuteOverride,
                    sleepTimerActive = bgMute.sleepTimerActive,
                )
            }.collect { snap ->
                apply(
                    i = snap.inputs,
                    override = snap.override,
                    custom = snap.custom,
                    observedFocusState = snap.focusState,
                    focusLostPermanently = snap.focusLostPermanently,
                    paused = snap.paused,
                    stoppedUrl = snap.stoppedMusicUrl,
                    regionName = snap.regionName,
                    saverActive = snap.dataSaverActive,
                    meteredOverride = snap.meteredOverrideActive,
                    locationHidden = snap.hideLocation,
                    preferredSource = snap.sourcePreference,
                    reconnectContinuityActive = snap.reconnectContinuityActive,
                    castState = snap.castState,
                    sleepFadeMultiplier = snap.sleepFadeMultiplier,
                    appInForeground = snap.appInForeground,
                    bgMuteOverride = snap.backgroundMuteOverride,
                    sleepTimerActive = snap.sleepTimerActive,
                )
            }
        }
    }

    private class PolicyInputs(
        val dataSaverActive: Boolean,
        val meteredOverrideActive: Boolean,
        val hideLocation: Boolean,
        val sourcePreference: ParcelAudioSourcePreference,
        val reconnectContinuityActive: Boolean,
    )

    private class ControlInputs(
        val override: MediaUserOverride,
        val custom: String,
        val focusState: MediaFocusState,
        val focusLostPermanently: Boolean,
        val paused: Boolean,
        val stoppedMusicUrl: String?,
    )

    private class BackgroundMuteInputs(
        val appInForeground: Boolean,
        val backgroundMuteOverride: Boolean,
        val sleepTimerActive: Boolean,
    )

    private class ApplySnapshot(
        val inputs: Inputs,
        val override: MediaUserOverride,
        val custom: String,
        val focusState: MediaFocusState,
        val focusLostPermanently: Boolean,
        val paused: Boolean,
        val stoppedMusicUrl: String?,
        val regionName: String?,
        val dataSaverActive: Boolean,
        val meteredOverrideActive: Boolean,
        val hideLocation: Boolean,
        val sourcePreference: ParcelAudioSourcePreference,
        val reconnectContinuityActive: Boolean,
        val castState: CastRouteState = CastRouteState(),
        val sleepFadeMultiplier: Float = 1f,
        val appInForeground: Boolean = true,
        val backgroundMuteOverride: Boolean = false,
        val sleepTimerActive: Boolean = false,
    )

    private class Inputs(
        val connectionState: ConnectionState,
        val connected: Boolean,
        val hasParcelData: Boolean,
        val parcelLocalId: Int?,
        val musicUrl: String?,
        val parcelName: String?,
        val media: ParcelMedia?,
        val playback: app.linkpoint.core.model.MediaPlayback,
        val cfg: AudioSettings,
    )

    /** Set the explicit resident override for parcel audio media playback. */
    fun setMediaOverride(override: MediaUserOverride) {
        if (override != MediaUserOverride.FORCE_STOP) {
            userPaused.value = false
        }
        mediaOverride.value = override
    }

    /** Toggle parcel audio media playback based on current live playback and simulator state. */
    fun toggleMediaPlayback() {
        val next = ParcelMediaOverrideLogic.nextOverrideForToggle(
            currentlyPlaying = _state.value.isMediaPlaying,
            simulatorState = session.mediaPlayback.value.state,
        )
        mediaOverride.value = next
        if (next != MediaUserOverride.FORCE_STOP) {
            userPaused.value = false
            val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        }
    }

    /** Toggle play/pause from notification or Bluetooth AVRCP media controls. */
    fun togglePlayPause() {
        val st = _state.value
        val activelyPlaying = st.music == StreamStatus.PLAYING ||
            st.music == StreamStatus.PREPARING ||
            st.mediaStatus == StreamStatus.PLAYING ||
            st.mediaStatus == StreamStatus.PREPARING
        if (activelyPlaying && !userPaused.value) {
            pauseFromMediaControls()
        } else {
            playFromMediaControls()
        }
    }

    /** Resume parcel audio from MediaSession / lock-screen controls while respecting mute and metered gates. */
    fun playFromMediaControls() {
        if (!canStartFromCarOrMediaControls()) {
            return
        }
        val castRoute = castCoordinator?.routeState?.value
        if (castRoute?.isConnected == true) {
            // Stop clears the remote item and latches the selected source off. An explicit
            // Play should re-enter the existing source policy, not invoke Play on an empty
            // or stale CastPlayer item without the normal mute/domain/metered checks.
            if (castRoute.activeSource == CastMediaSource.NONE) {
                val stopped = stoppedMusicUrl.value
                if (stopped != null) {
                    if (lastUsingCustomUrl && stopped == customUrl.value.trim()) {
                        val _ = playCustomStreamFromMediaControls()
                    } else if (stopped == session.parcel.value?.musicUrl) {
                        val _ = playParcelMusicFromMediaControls()
                    }
                } else if (mediaOverride.value == MediaUserOverride.FORCE_STOP) {
                    val _ = playParcelMediaFromMediaControls()
                }
            }
            // The normal collector resumes a still-selected paused stream or validates
            // and dispatches a new item. It must own all Cast transport decisions.
            userPaused.value = false
            return
        }
        enableBackgroundMuteOverrideIfBackgrounded()
        userPaused.value = false
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
    }

    /** Start or resume the current parcel's music stream from Android Auto / Media3 browse selection. */
    fun playParcelMusicFromMediaControls(): Boolean {
        if (!canStartFromCarOrMediaControls()) return false
        val parcelUrl = session.parcel.value?.musicUrl?.takeIf { it.isNotBlank() } ?: return false
        if (session.state.value != ConnectionState.CONNECTED) return false
        enableBackgroundMuteOverrideIfBackgrounded()
        sourcePreference.value = ParcelAudioSourcePreference.PARCEL_MUSIC
        stoppedMusicUrl.value = null
        userPaused.value = false
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        val _ = parcelUrl
        return true
    }

    /** Start or resume the current parcel's audio-only media stream from Android Auto / Media3 browse selection. */
    fun playParcelMediaFromMediaControls(): Boolean {
        if (!canStartFromCarOrMediaControls()) return false
        val audioMedia = session.parcelMedia.value?.takeIf { it.isAudioOnly && it.url.isNotBlank() } ?: return false
        if (session.state.value != ConnectionState.CONNECTED) return false
        enableBackgroundMuteOverrideIfBackgrounded()
        mediaOverride.value = MediaUserOverride.FORCE_PLAY
        userPaused.value = false
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        val _ = audioMedia
        return true
    }

    /** Start or resume the saved custom radio stream URL from Android Auto / Media3 browse selection (works offline). */
    fun playCustomStreamFromMediaControls(): Boolean {
        if (!canStartFromCarOrMediaControls()) return false
        val savedCustom = customUrl.value.trim().ifBlank { prefs.customMusicUrl.trim() }
        if (savedCustom.isEmpty()) return false
        enableBackgroundMuteOverrideIfBackgrounded()
        if (customUrl.value != savedCustom) {
            customUrl.value = savedCustom
        }
        sourcePreference.value = ParcelAudioSourcePreference.CUSTOM_STREAM
        stoppedMusicUrl.value = null
        userPaused.value = false
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        return true
    }

    private fun enableBackgroundMuteOverrideIfBackgrounded() {
        if (!appInForeground.value) {
            backgroundMuteOverride.value = true
        }
    }

    private fun isBackgroundMuted(
        cfg: AudioSettings = settings.value,
        inForeground: Boolean = appInForeground.value,
        overrideActive: Boolean = backgroundMuteOverride.value,
        sleepActive: Boolean = sleepTimerActive.value,
        castConnected: Boolean = castCoordinator?.routeState?.value?.isConnected == true,
    ): Boolean = !castConnected &&
        cfg.isMutedForForegroundState(inForeground) &&
        !overrideActive &&
        !sleepActive

    private fun canStartFromCarOrMediaControls(): Boolean {
        if (!ParcelAudioPlaybackControlLogic.canResumeFromMediaControls(settings.value.masterMuted)) {
            return false
        }
        if (ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
                dataSaverActive = dataSaverActive.value,
                meteredOverrideActive = meteredAudioOverride.value,
            )
        ) {
            return false
        }
        return true
    }

    /** Releases any standalone session before [ParcelAudioMediaLibraryService] creates the authoritative session. */
    internal fun prepareForLibrarySession() {
        mediaSessionController.releaseStandaloneSession()
    }

    /** Attaches the authoritative `MediaLibrarySession` owned by [ParcelAudioMediaLibraryService]. */
    internal fun attachLibrarySession(
        librarySession: MediaSession,
        onStateSync: (
            active: Boolean,
            isPlaying: Boolean,
            metadata: androidx.media3.common.MediaMetadata?,
            standby: Boolean,
        ) -> Unit,
    ) {
        mediaSessionController.attachExternalSession(librarySession, onStateSync)
        syncMediaSession()
    }

    /** Detaches the `MediaLibrarySession` when [ParcelAudioMediaLibraryService] is destroyed and restores standalone sync if active. */
    internal fun detachLibrarySession(librarySession: MediaSession) {
        mediaSessionController.detachExternalSession(librarySession)
        syncMediaSession()
    }

    /** Returns an immutable snapshot of parcel/custom audio state for the Android Auto Media3 browse tree. */
    fun browseStateSnapshot(): ParcelAudioBrowseSnapshot {
        val st = _state.value
        val connected = session.state.value == ConnectionState.CONNECTED
        val parcel = session.parcel.value
        val audioMedia = session.parcelMedia.value?.takeIf { it.isAudioOnly && it.url.isNotBlank() }
        val locationHidden = hideLocation.value
        return ParcelAudioBrowseSnapshot(
            connected = connected,
            parcelName = if (locationHidden) null else parcel?.name?.takeIf { it.isNotBlank() },
            regionName = if (locationHidden) null else session.region.value?.name?.takeIf { it.isNotBlank() },
            parcelMusicUrl = if (connected) parcel?.musicUrl?.takeIf { it.isNotBlank() } else null,
            musicMeta = st.musicMeta,
            parcelMediaUrl = if (connected) audioMedia?.url else null,
            mediaMeta = st.mediaMeta,
            customMusicUrl = customUrl.value.trim().ifBlank { prefs.customMusicUrl.trim() },
            hideLocation = locationHidden,
            masterMuted = settings.value.masterMuted,
            backgroundMuted = isBackgroundMuted(),
            meteredBlocked = ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
                dataSaverActive = dataSaverActive.value,
                meteredOverrideActive = meteredAudioOverride.value,
            ),
            isMusicPlaying = st.music == StreamStatus.PLAYING || st.music == StreamStatus.PREPARING,
            isMediaPlaying = st.isMediaPlaying,
            bookmarks = _bookmarks.value,
        )
    }

    /** Returns the currently bound canonical account scope for track history, or `null` when unbound. */
    fun activeAccountScope(): String? = synchronized(libraryLock) { boundAccountScope }

    /**
     * Binds [accountScope] as the active track-journal owner and loads that account's persisted
     * track history into [trackJournal]. Passing a blank scope clears the active binding.
     */
    fun bindAccountScope(accountScope: String) {
        val normalized = accountScope.trim().takeIf { it.isNotEmpty() }
        if (normalized == null) {
            clearAccountScope()
            return
        }
        synchronized(libraryLock) {
            boundAccountScope = normalized
            trackJournalGeneration += 1L
            _trackJournal.value = trackJournalStore.load(normalized)
        }
    }

    /** Unbinds the active track-journal account scope and clears in-memory [trackJournal] entries. */
    fun clearAccountScope() {
        synchronized(libraryLock) {
            boundAccountScope = null
            trackJournalGeneration += 1L
            _trackJournal.value = emptyList()
        }
    }

    /** Clears in-memory [trackJournal] entries without unbinding an active connected session. */
    fun clearInMemoryTrackJournal() {
        synchronized(libraryLock) {
            trackJournalGeneration += 1L
            _trackJournal.value = emptyList()
        }
    }

    /** Clears in-memory [trackJournal] entries when the currently bound scope matches [accountScope]. */
    fun clearInMemoryTrackJournalIfAccountMatches(accountScope: String) {
        val clean = accountScope.trim()
        if (clean.isEmpty()) return
        val targetSanitized = TrackJournalStore.sanitizeScope(clean)
        synchronized(libraryLock) {
            val active = boundAccountScope ?: return
            if (TrackJournalStore.sanitizeScope(active) == targetSanitized) {
                trackJournalGeneration += 1L
                _trackJournal.value = emptyList()
            }
        }
    }

    /** Clears in-memory [trackJournal] entries when the currently bound scope belongs to [gridKey]. */
    fun clearInMemoryTrackJournalIfGridMatches(gridKey: String) {
        if (gridKey.isBlank()) return
        synchronized(libraryLock) {
            val active = boundAccountScope ?: return
            if (TrackJournalStore.matchesGrid(active, gridKey)) {
                trackJournalGeneration += 1L
                _trackJournal.value = emptyList()
            }
        }
    }

    /** Synchronizes in-memory [bookmarks] after Tier 4 disk reclamation trims persisted bookmarks. */
    fun syncBookmarksAfterReclaim(remaining: List<StreamBookmark>) {
        synchronized(libraryLock) {
            _bookmarks.value = remaining
        }
    }

    /**
     * Records a non-empty [StreamMeta.nowPlaying] title into the bounded per-account track journal,
     * deduplicating consecutive identical titles on the same stream URL and omitting parcel/region
     * names whenever Privacy Shield (`hideLocation`) is active. Never records while disconnected
     * or when no account scope is bound.
     */
    internal fun recordTrackFromStream(
        meta: StreamMeta,
        fallbackStreamUrl: String?,
    ) {
        if (!ParcelAudioPlaybackControlLogic.allowsParcelStreams(session.state.value)) return
        val rawTitle = meta.nowPlaying?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val streamUrl = meta.resolvedUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackStreamUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val locationHidden = hideLocation.value
        val parcelName = if (locationHidden) null else session.parcel.value?.name?.takeIf { it.isNotBlank() }
        val regionName = if (locationHidden) null else session.region.value?.name?.takeIf { it.isNotBlank() }
        val now = clockMs()
        val writePlan = synchronized(libraryLock) {
            val accountScope = boundAccountScope ?: return@synchronized null
            val current = _trackJournal.value
            val next = StreamLibraryCodec.appendTrack(
                journal = current,
                title = rawTitle,
                station = meta.station,
                streamUrl = streamUrl,
                recordedAtMs = now,
                parcelName = parcelName,
                regionName = regionName,
            )
            if (next === current || next == current) return@synchronized null
            _trackJournal.value = next
            trackJournalGeneration += 1L
            TrackJournalWritePlan(
                accountScope = accountScope,
                entries = next,
                generation = trackJournalGeneration,
                reclamationEpoch = trackJournalStore.reclamationEpoch(accountScope),
            )
        }
        if (writePlan != null) {
            persistTrackJournal(writePlan)
        }
    }

    /** Clears all entries from the active account's local track journal. */
    fun clearTrackJournal() {
        val writePlan = synchronized(libraryLock) {
            val accountScope = boundAccountScope
            if (_trackJournal.value.isEmpty()) return@synchronized null
            _trackJournal.value = emptyList()
            trackJournalGeneration += 1L
            accountScope?.let {
                TrackJournalWritePlan(
                    accountScope = it,
                    entries = emptyList(),
                    generation = trackJournalGeneration,
                    reclamationEpoch = trackJournalStore.reclamationEpoch(it),
                )
            }
        }
        if (writePlan != null) {
            persistTrackJournal(writePlan)
        }
    }

    /** Removes a single entry from the active account's local track journal by [entryId]. */
    fun removeTrackJournalEntry(entryId: String): Boolean {
        val writePlan = synchronized(libraryLock) {
            val accountScope = boundAccountScope ?: return@synchronized null
            val current = _trackJournal.value
            val next = current.filterNot { it.id == entryId }
            if (next.size == current.size) return@synchronized null
            _trackJournal.value = next
            trackJournalGeneration += 1L
            TrackJournalWritePlan(
                accountScope = accountScope,
                entries = next,
                generation = trackJournalGeneration,
                reclamationEpoch = trackJournalStore.reclamationEpoch(accountScope),
            )
        } ?: return false
        persistTrackJournal(writePlan)
        return true
    }

    /**
     * Validates [url] against [app.linkpoint.core.audio.StreamUrlResolver.isPlayableHttpUrl] and
     * [app.linkpoint.viewer.net.ParcelMediaHttpGuard] and adds (or updates by URL) a persistent
     * stream bookmark. Returns `null` if [url] is invalid or non-public.
     */
    fun addBookmark(label: String, url: String): StreamBookmark? {
        val cleanUrl = url.trim()
        if (!StreamLibraryCodec.isAllowedBookmarkUrl(cleanUrl)) return null
        val fallbackLabel = runCatching { URI(cleanUrl).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: cleanUrl
        val cleanLabel = label.trim().ifEmpty { fallbackLabel }
        val now = clockMs()
        val (savedBookmark, shouldPersist) = synchronized(libraryLock) {
            val current = _bookmarks.value
            val existing = current.firstOrNull { it.url.equals(cleanUrl, ignoreCase = false) }
            val result = if (existing != null) {
                val updatedBookmark = existing.copy(label = cleanLabel)
                val next = current.map { if (it.id == existing.id) updatedBookmark else it }
                _bookmarks.value = next
                updatedBookmark
            } else {
                val created = StreamBookmark(
                    id = UUID.randomUUID().toString(),
                    label = cleanLabel,
                    url = cleanUrl,
                    createdAtMs = now,
                )
                val next = (listOf(created) + current).take(StreamLibraryCodec.MAX_BOOKMARKS)
                _bookmarks.value = next
                created
            }
            libraryDirty = true
            result to libraryHydrated
        }
        if (shouldPersist) {
            persistLibrarySnapshot()
        }
        return savedBookmark
    }

    /** Renames an existing stream bookmark; returns `false` if [newLabel] is blank or [bookmarkId] is unknown. */
    fun renameBookmark(bookmarkId: String, newLabel: String): Boolean {
        val cleanLabel = newLabel.trim()
        if (cleanLabel.isEmpty()) return false
        val (renamed, shouldPersist) = synchronized(libraryLock) {
            val current = _bookmarks.value
            if (current.none { it.id == bookmarkId }) return@synchronized false to false
            val next = current.map { if (it.id == bookmarkId) it.copy(label = cleanLabel) else it }
            _bookmarks.value = next
            libraryDirty = true
            true to libraryHydrated
        }
        if (!renamed) return false
        if (shouldPersist) {
            persistLibrarySnapshot()
        }
        return true
    }

    /** Deletes a saved stream bookmark by [bookmarkId]. */
    fun removeBookmark(bookmarkId: String): Boolean {
        val (removed, shouldPersist) = synchronized(libraryLock) {
            val current = _bookmarks.value
            val next = current.filterNot { it.id == bookmarkId }
            if (next.size == current.size) return@synchronized false to false
            _bookmarks.value = next
            if (!libraryHydrated) {
                removedBookmarkIdsBeforeHydration += bookmarkId
            }
            libraryDirty = true
            true to libraryHydrated
        }
        if (!removed) return false
        if (shouldPersist) {
            persistLibrarySnapshot()
        }
        return true
    }

    /**
     * Plays a saved stream bookmark while enforcing [ParcelAudioPlaybackControlLogic] master mute
     * and metered Data Saver gates, URL security validation, and keeping [Prefs.customMusicUrl]
     * synchronized as the active override for backward compatibility. Works offline.
     */
    fun playBookmark(bookmarkId: String): Boolean {
        if (!canStartFromCarOrMediaControls()) return false
        val bookmark = _bookmarks.value.firstOrNull { it.id == bookmarkId } ?: return false
        if (!StreamLibraryCodec.isAllowedBookmarkUrl(bookmark.url)) return false
        val now = clockMs()
        val shouldPersist = synchronized(libraryLock) {
            val next = _bookmarks.value.map {
                if (it.id == bookmarkId) it.copy(lastPlayedAtMs = now) else it
            }
            _bookmarks.value = next
            libraryDirty = true
            libraryHydrated
        }
        if (shouldPersist) {
            persistLibrarySnapshot()
        }
        prefs.customMusicUrl = bookmark.url
        if (customUrl.value != bookmark.url) {
            customUrl.value = bookmark.url
        }
        enableBackgroundMuteOverrideIfBackgrounded()
        sourcePreference.value = ParcelAudioSourcePreference.CUSTOM_STREAM
        stoppedMusicUrl.value = null
        userPaused.value = false
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        return true
    }

    private fun hydrateLibrary() {
        val persisted = streamLibraryStore.load()
        val snapshotToSave = synchronized(libraryLock) {
            val preBookmarks = _bookmarks.value
            val persistedByUrl = persisted.bookmarks.associateBy { it.url }
            val reconciledPreBookmarks = preBookmarks.map { pre ->
                val diskMatch = persistedByUrl[pre.url]
                if (diskMatch != null && pre.lastPlayedAtMs == null && diskMatch.lastPlayedAtMs != null) {
                    pre.copy(lastPlayedAtMs = diskMatch.lastPlayedAtMs)
                } else {
                    pre
                }
            }
            val preBookmarkIds = reconciledPreBookmarks.mapTo(HashSet(reconciledPreBookmarks.size)) { it.id }
            val preBookmarkUrls = reconciledPreBookmarks.mapTo(HashSet(reconciledPreBookmarks.size)) { it.url }
            val filteredPersistedBookmarks = persisted.bookmarks.filterNot {
                it.id in removedBookmarkIdsBeforeHydration ||
                    it.id in preBookmarkIds ||
                    it.url in preBookmarkUrls
            }
            val mergedBookmarks = (reconciledPreBookmarks + filteredPersistedBookmarks)
                .take(StreamLibraryCodec.MAX_BOOKMARKS)

            _bookmarks.value = mergedBookmarks
            libraryHydrated = true
            removedBookmarkIdsBeforeHydration.clear()
            if (libraryDirty) {
                libraryDirty = false
                StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = mergedBookmarks)
            } else {
                null
            }
        }
        if (snapshotToSave != null) {
            val _ = streamLibraryStore.save(snapshotToSave)
        }
    }

    private fun persistLibrarySnapshot() {
        scope.launch(libraryIoDispatcher) {
            val snapshot = synchronized(libraryLock) {
                if (!libraryHydrated || !libraryDirty) return@synchronized null
                libraryDirty = false
                StreamLibrarySnapshot(trackJournal = emptyList(), bookmarks = _bookmarks.value)
            } ?: return@launch
            val _ = streamLibraryStore.save(snapshot)
        }
    }

    private data class TrackJournalWritePlan(
        val accountScope: String,
        val entries: List<TrackJournalEntry>,
        val generation: Long,
        val reclamationEpoch: Long,
    )

    private fun persistTrackJournal(plan: TrackJournalWritePlan) {
        scope.launch(libraryIoDispatcher) {
            val stillCurrent = synchronized(libraryLock) {
                boundAccountScope == plan.accountScope && trackJournalGeneration == plan.generation
            }
            if (!stillCurrent) return@launch
            val _ = trackJournalStore.save(
                accountScope = plan.accountScope,
                entries = plan.entries,
                expectedReclamationEpoch = plan.reclamationEpoch,
            )
        }
    }

    /** Pause parcel audio from MediaSession / lock-screen controls while keeping session resumable. */
    fun pauseFromMediaControls() {
        backgroundMuteOverride.value = false
        onManualPlaybackStopped()
        if (lastMusicConfigured || lastMediaConfigured) {
            userPaused.value = true
            if (castCoordinator?.routeState?.value?.isConnected == true) {
                castCoordinator.pauseRemote()
            }
        }
    }

    /** Stop parcel audio from MediaSession / notification Stop action and release MediaSession. */
    fun stopFromMediaControls() {
        onManualPlaybackStopped()
        stopPlaybackAndReleaseSession()
    }

    /**
     * Stops parcel audio cleanly when the bedtime sleep timer expires so `mediaContinuityActive`
     * clears and `ViewerService` drops `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`.
     */
    fun stopForSleepTimer() {
        stopPlaybackAndReleaseSession()
    }

    private fun stopPlaybackAndReleaseSession() {
        backgroundMuteOverride.value = false
        userPaused.value = false
        val currentMusicUrl = _state.value.activeMusicUrl
        if (currentMusicUrl != null) {
            stoppedMusicUrl.value = currentMusicUrl
        }
        if (lastMediaConfigured || _state.value.isMediaPlaying) {
            mediaOverride.value = MediaUserOverride.FORCE_STOP
        }
        lastMusicConfigured = false
        lastMediaConfigured = false
        awaitingPostReconnectParcel = false
        suspendedForCacheReset = false
        clearCastDispatchState()
        if (castCoordinator?.routeState?.value?.isConnected == true) {
            castCoordinator.stopRemote()
        }
        _state.value = _state.value.copy(mediaContinuityActive = false)
        mediaSessionController.release()
        music.release()
        media.release()
        val _ = audioFocusCoordinator?.setMediaPlaybackWanted(false)
    }

    /**
     * Stops paused or errored streams on logout, clears [ParcelAudioState.mediaContinuityActive],
     * and releases both [MediaSession] and underlying [StreamPlayer] instances without clearing
     * the saved custom radio URL preference.
     */
    fun stopInactivePlaybackForLogout() {
        if (_state.value.isAnyStreamActive) return
        stopPlaybackAndReleaseSession()
    }

    /** Release the active Media3 [MediaSession] (e.g. on [app.linkpoint.viewer.ViewerService.onDestroy]). */
    fun releaseMediaSession() {
        mediaSessionController.release()
    }

    /** Set or clear a custom radio/stream URL override (takes precedence over parcel music URL when non-blank). */
    fun setCustomMusicUrl(url: String) {
        val clean = url.trim()
        prefs.customMusicUrl = clean
        sourcePreference.value = ParcelAudioSourcePreference.DEFAULT
        userPaused.value = false
        stoppedMusicUrl.value = null
        customUrl.value = clean
        if (clean.isNotBlank()) {
            val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        }
    }

    /** Allow parcel music and audio media playback on metered networks for the remainder of this session. */
    fun allowPlaybackOnMeteredNetwork() {
        meteredAudioOverride.value = true
        userPaused.value = false
        stoppedMusicUrl.value = null
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
    }

    /** Clears the session-scoped metered playback override (e.g. on disconnect or logout). */
    fun resetMeteredAudioOverride() {
        meteredAudioOverride.value = false
    }

    /**
     * Drops any latched full auto-reconnect continuity state and immediately recomputes
     * [ParcelAudioState.mediaContinuityActive] for terminal disconnect, abort, exhaustion, or logout.
     */
    fun clearReconnectMediaContinuity() {
        backgroundMuteOverride.value = false
        awaitingPostReconnectParcel = false
        val focusLostPermanently = audioFocusCoordinator?.mediaFocusLostPermanently?.value == true
        val keepSession = !userPaused.value &&
            !focusLostPermanently &&
            ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
                musicConfigured = lastMusicConfigured,
                mediaConfigured = lastMediaConfigured,
                masterMuted = settings.value.masterMuted,
                mutedForBackground = isBackgroundMuted(),
            )
        if (!keepSession) {
            _state.update { current ->
                if (current.mediaContinuityActive) {
                    current.copy(mediaContinuityActive = false)
                } else {
                    current
                }
            }
        }
    }

    /** Force reconnect the currently active music stream. */
    fun reconnectMusic() {
        userPaused.value = false
        stoppedMusicUrl.value = null
        if (castCoordinator?.routeState?.value?.isConnected == true) return
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        music.reconnect()
    }

    /** Force reload/reconnect the currently active parcel media stream. */
    fun reloadMedia() {
        userPaused.value = false
        if (castCoordinator?.routeState?.value?.isConnected == true) return
        val _ = audioFocusCoordinator?.requestMediaFocusRecovery()
        media.reconnect()
    }

    @Volatile
    var onCacheResetReleaseForTesting: (() -> Unit)? = null

    @Volatile
    var onCacheResetReconnectForTesting: (() -> Unit)? = null

    fun releaseActivePlayersForCacheReset() {
        suspendedForCacheReset = true
        mediaSessionController.release()
        music.releaseForCacheReset()
        media.releaseForCacheReset()
        val _ = audioFocusCoordinator?.setMediaPlaybackWanted(false)
        onCacheResetReleaseForTesting?.invoke()
    }

    /**
     * Returns `true` when parcel music or parcel audio media is active (`PLAYING`/`PREPARING`)
     * or in a recoverable transient error state, the resident wants playback, and local output
     * is not muted, background-muted, paused, suspended for cache reset, or routed to Cast.
     */
    fun hasRecoverableStream(): Boolean {
        if (suspendedForCacheReset) return false
        if (userPaused.value) return false
        if (settings.value.masterMuted) return false
        if (castCoordinator?.routeState?.value?.isConnected == true) return false
        if (isBackgroundMuted()) return false
        return music.isRecoverable || media.isRecoverable
    }

    fun reconnectActiveStreams() {
        suspendedForCacheReset = false
        onCacheResetReconnectForTesting?.invoke()
        if (castCoordinator?.routeState?.value?.isConnected == true) return
        if (!music.canReconnect && !media.canReconnect) return
        if (isBackgroundMuted()) return
        val focusState = audioFocusCoordinator?.setMediaPlaybackWanted(true) ?: MediaFocusState.GAINED
        if (focusState == MediaFocusState.PAUSED) return
        val focusScale = if (focusState == MediaFocusState.DUCKED) {
            AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER
        } else {
            1f
        }
        val sleepFadeScale = sleepTimerVolumeMultiplier.value.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
        val volumeScale = focusScale * sleepFadeScale
        val cfg = settings.value
        music.setVolume(cfg.effectiveMusicVolume * volumeScale)
        media.setVolume(cfg.effectiveMediaVolume * volumeScale)
        if (music.canReconnect) music.reconnect()
        if (media.canReconnect) media.reconnect()
    }

    private fun handleAudioBecomingNoisy() {
        onMusicPlaybackInactive()
        val coordinator = audioFocusCoordinator
        if (coordinator != null) {
            coordinator.onMediaAudioBecomingNoisy()
        } else {
            userPaused.value = true
        }
    }

    private fun apply(
        i: Inputs,
        override: MediaUserOverride,
        custom: String,
        observedFocusState: MediaFocusState,
        focusLostPermanently: Boolean,
        paused: Boolean,
        stoppedUrl: String?,
        regionName: String?,
        saverActive: Boolean,
        meteredOverride: Boolean,
        locationHidden: Boolean,
        preferredSource: ParcelAudioSourcePreference,
        reconnectContinuityActive: Boolean,
        castState: CastRouteState = CastRouteState(),
        sleepFadeMultiplier: Float = 1f,
        appInForeground: Boolean = true,
        bgMuteOverride: Boolean = false,
        sleepTimerActive: Boolean = false,
    ) {
        if (suspendedForCacheReset) return
        val previousConnectionState = lastConnectionState
        lastConnectionState = i.connectionState
        val disconnectedFromSession = i.connectionState == ConnectionState.LOGGING_OUT ||
            (
                i.connectionState == ConnectionState.DISCONNECTED &&
                    !reconnectContinuityActive &&
                    previousConnectionState != ConnectionState.DISCONNECTED
                )
        val shouldClearBackgroundMuteOverride = bgMuteOverride && (
            appInForeground ||
                i.cfg.masterMuted ||
                disconnectedFromSession
            )
        val effectiveBackgroundMuteOverride = if (shouldClearBackgroundMuteOverride) {
            backgroundMuteOverride.value = false
            false
        } else {
            bgMuteOverride
        }
        val meteredBlocked = ParcelAudioPlaybackControlLogic.isMeteredGateBlocking(
            dataSaverActive = saverActive,
            meteredOverrideActive = meteredOverride,
        )
        val effectiveMusicUrl = when (preferredSource) {
            ParcelAudioSourcePreference.PARCEL_MUSIC -> i.musicUrl ?: custom.takeIf { it.isNotBlank() }
            ParcelAudioSourcePreference.CUSTOM_STREAM -> custom.takeIf { it.isNotBlank() } ?: i.musicUrl
            ParcelAudioSourcePreference.DEFAULT -> custom.takeIf { it.isNotBlank() } ?: i.musicUrl
        }
        val usingCustomUrl = effectiveMusicUrl != null && effectiveMusicUrl == custom.takeIf { it.isNotBlank() } &&
            (preferredSource != ParcelAudioSourcePreference.PARCEL_MUSIC || i.musicUrl == null)
        lastUsingCustomUrl = usingCustomUrl
        val parcelKey = if (i.connected && i.parcelLocalId != null) {
            "${regionName.orEmpty()}:${i.parcelLocalId}"
        } else {
            null
        }
        if (parcelKey != currentParcelKey) {
            currentParcelKey = parcelKey
            mediaDomainFilter?.expireParcelPrompts(parcelKey)
        }
        if (effectiveMusicUrl != lastEffectiveMusicUrl) {
            lastEffectiveMusicUrl = effectiveMusicUrl
            if (paused) userPaused.value = false
            if (stoppedUrl != null && stoppedUrl != effectiveMusicUrl) {
                stoppedMusicUrl.value = null
            }
        }
        val activeStoppedUrl = if (stoppedUrl == effectiveMusicUrl) stoppedUrl else null
        // Allow custom radio stream even when not on a music-enabled parcel; parcel streams require connection.
        val allowMusicHere = if (usingCustomUrl) true else i.connected
        val musicWouldPlayUnmetered = ParcelAudioPlaybackControlLogic.shouldPlayMusic(
            allowMusicHere = allowMusicHere,
            effectiveMusicOn = i.cfg.effectiveMusicOn,
            effectiveMusicUrl = effectiveMusicUrl,
            stoppedMusicUrl = activeStoppedUrl,
            meteredBlocked = false,
        )
        val musicConfiguredRaw = ParcelAudioPlaybackControlLogic.shouldPlayMusic(
            allowMusicHere = allowMusicHere,
            effectiveMusicOn = i.cfg.effectiveMusicOn,
            effectiveMusicUrl = effectiveMusicUrl,
            stoppedMusicUrl = activeStoppedUrl,
            meteredBlocked = meteredBlocked,
        )
        var musicFilterBlockedDomain: String? = null
        var musicFilterPendingDomain: String? = null
        val musicFilterHeld = if (musicConfiguredRaw && !usingCustomUrl && effectiveMusicUrl != null &&
            i.cfg.mediaFilterEnabled && mediaDomainFilter != null
        ) {
            when (mediaDomainFilter.evaluateUrl(effectiveMusicUrl, filterEnabled = true)) {
                MediaDomainEvaluation.ALLOWED -> false

                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                    val _ = mediaDomainFilter.requestPrompt(effectiveMusicUrl, MediaFilterSource.PARCEL_MUSIC, parcelKey)
                    musicFilterPendingDomain = MediaDomainPolicy.extractNormalizedHost(effectiveMusicUrl)
                    true
                }

                MediaDomainEvaluation.BLOCKED, MediaDomainEvaluation.INVALID_HOST -> {
                    musicFilterBlockedDomain = MediaDomainPolicy.extractNormalizedHost(effectiveMusicUrl)
                    true
                }
            }
        } else {
            false
        }
        val musicConfigured = musicConfiguredRaw && !musicFilterHeld

        val audio = i.media?.takeIf { it.isAudioOnly && it.url.isNotBlank() }
        val currentMediaUrl = audio?.url
        val reconciledOverride = ParcelMediaOverrideLogic.reconcileOverride(
            currentOverride = override,
            previousMediaUrl = lastMediaUrl,
            currentMediaUrl = currentMediaUrl,
            simulatorState = i.playback.state,
        )
        lastMediaUrl = currentMediaUrl
        if (reconciledOverride != override) {
            mediaOverride.value = reconciledOverride
        }

        val mediaWouldPlayUnmetered = ParcelMediaOverrideLogic.shouldPlayMedia(
            connected = i.connected,
            mediaOn = i.cfg.effectiveMediaOn,
            hasAudioMedia = audio != null,
            simulatorState = i.playback.state,
            override = reconciledOverride,
            meteredBlocked = false,
        )
        val mediaConfiguredRaw = ParcelMediaOverrideLogic.shouldPlayMedia(
            connected = i.connected,
            mediaOn = i.cfg.effectiveMediaOn,
            hasAudioMedia = audio != null,
            simulatorState = i.playback.state,
            override = reconciledOverride,
            meteredBlocked = meteredBlocked,
        )
        var mediaFilterBlockedDomain: String? = null
        var mediaFilterPendingDomain: String? = null
        val mediaFilterHeld = if (mediaConfiguredRaw && audio != null &&
            i.cfg.mediaFilterEnabled && mediaDomainFilter != null
        ) {
            when (mediaDomainFilter.evaluateUrl(audio.url, filterEnabled = true)) {
                MediaDomainEvaluation.ALLOWED -> false

                MediaDomainEvaluation.PROMPT_REQUIRED -> {
                    val _ = mediaDomainFilter.requestPrompt(audio.url, MediaFilterSource.PARCEL_MEDIA, parcelKey)
                    mediaFilterPendingDomain = MediaDomainPolicy.extractNormalizedHost(audio.url)
                    true
                }

                MediaDomainEvaluation.BLOCKED, MediaDomainEvaluation.INVALID_HOST -> {
                    mediaFilterBlockedDomain = MediaDomainPolicy.extractNormalizedHost(audio.url)
                    true
                }
            }
        } else {
            false
        }
        val mediaConfigured = mediaConfiguredRaw && !mediaFilterHeld
        val meteredPaused = meteredBlocked && (musicWouldPlayUnmetered || mediaWouldPlayUnmetered)

        val effectivePaused = paused && (musicConfigured || mediaConfigured)
        if (!musicConfigured && !mediaConfigured && paused) {
            userPaused.value = false
        }
        lastMusicConfigured = musicConfigured
        lastMediaConfigured = mediaConfigured

        val musicWanted = musicConfigured && !effectivePaused
        val mediaWanted = mediaConfigured && !effectivePaused
        val effectiveMutedForBackground = i.cfg.isMutedForForegroundState(appInForeground) &&
            !effectiveBackgroundMuteOverride &&
            !sleepTimerActive
        val castConnected = castCoordinator != null && castState.isConnected
        val backgroundMuted = !castConnected && effectiveMutedForBackground
        val castOwnsVideo = castConnected && (
            castState.activeSource == CastMediaSource.PARCEL_VIDEO ||
                castState.activeSource == CastMediaSource.SHARED_MEDIA_VIDEO
            )

        if (castConnected) {
            // Hand off parcel audio to CastPlayer and silence local ExoPlayer instances so audio
            // plays remotely while voice and UI chimes stay on the phone.
            music.suspendForRemoteCast()
            media.suspendForRemoteCast()
            val _ = audioFocusCoordinator?.setMediaPlaybackWanted(false)

            if (!castOwnsVideo) {
                val desiredCastTarget: Pair<String, CastMediaSource>? = when {
                    musicWanted && effectiveMusicUrl != null -> effectiveMusicUrl to CastMediaSource.PARCEL_MUSIC
                    mediaWanted && audio != null -> audio.url to CastMediaSource.PARCEL_MEDIA_AUDIO
                    else -> null
                }
                if (desiredCastTarget == null) {
                    if (effectivePaused && lastCastDispatchedUrl != null) {
                        if (locationHidden && !lastCastDispatchedLocationHidden) {
                            clearCastDispatchState()
                            castCoordinator.stopRemote()
                        } else {
                            castCoordinator.pauseRemote()
                        }
                    } else if (lastCastDispatchedUrl != null) {
                        clearCastDispatchState()
                        castCoordinator.stopRemote()
                    }
                } else {
                    val (targetUrl, targetSource) = desiredCastTarget
                    val visibleParcelName = if (locationHidden) null else i.parcelName
                    val visibleRegionName = if (locationHidden) null else regionName
                    val castDisplayMetadata = when (targetSource) {
                        CastMediaSource.PARCEL_MUSIC -> ParcelAudioMediaMetadataMapper.toDisplayMetadata(
                            meta = _state.value.musicMeta,
                            parcelName = visibleParcelName,
                            regionName = visibleRegionName,
                            fallbackTitle = resolveFallbackTitle(),
                            hideLocation = locationHidden,
                        )

                        else -> ParcelAudioMediaMetadataMapper.toDisplayMetadata(
                            meta = StreamMeta(
                                nowPlaying = _state.value.mediaMeta.nowPlaying,
                                station = i.media?.description,
                            ),
                            parcelName = visibleParcelName,
                            regionName = visibleRegionName,
                            fallbackTitle = resolveFallbackTitle(),
                            hideLocation = locationHidden,
                        )
                    }
                    val title = castDisplayMetadata.title
                    val subtitle = castDisplayMetadata.subtitle
                    val shouldDispatch = targetUrl != lastCastDispatchedUrl ||
                        targetSource != lastCastDispatchedSource ||
                        title != lastCastDispatchedTitle ||
                        subtitle != lastCastDispatchedSubtitle ||
                        castState.activeMediaUrl == null
                    if (shouldDispatch) {
                        lastCastDispatchedUrl = targetUrl
                        lastCastDispatchedSource = targetSource
                        lastCastDispatchedTitle = title
                        lastCastDispatchedSubtitle = subtitle
                        lastCastDispatchedLocationHidden = locationHidden
                        val filterEvaluator: ((String) -> MediaDomainEvaluation)? = mediaDomainFilter?.let { filter ->
                            { candidateUrl ->
                                if ((targetSource == CastMediaSource.PARCEL_MUSIC && usingCustomUrl) || !i.cfg.mediaFilterEnabled) {
                                    MediaDomainPolicy.evaluate(candidateUrl, filterEnabled = false, emptySet(), emptySet())
                                } else {
                                    filter.evaluateUrl(candidateUrl, filterEnabled = true)
                                }
                            }
                        }
                        castDispatchJob?.cancel()
                        castDispatchJob = scope.launch(mainDispatcher) {
                            val result = castCoordinator.castMedia(
                                rawUrl = targetUrl,
                                source = targetSource,
                                title = title,
                                subtitle = subtitle,
                                isVideo = false,
                                domainFilterEvaluator = filterEvaluator,
                            )
                            if (result is PreCastValidationResult.Rejected) {
                                castCoordinator.stopRemote()
                                if (targetSource == CastMediaSource.PARCEL_MUSIC) {
                                    _state.update { it.copy(music = StreamStatus.ERROR, musicMessage = result.detail ?: result.reason.name) }
                                } else {
                                    _state.update { it.copy(mediaStatus = StreamStatus.ERROR, mediaMessage = result.detail ?: result.reason.name) }
                                }
                            } else {
                                if (targetSource == CastMediaSource.PARCEL_MUSIC) {
                                    _state.update { it.copy(music = StreamStatus.PLAYING, musicMessage = null) }
                                } else {
                                    _state.update { it.copy(mediaStatus = StreamStatus.PLAYING, mediaMessage = null) }
                                }
                            }
                            syncMediaSession()
                        }
                    } else {
                        lastCastDispatchedLocationHidden = locationHidden
                        if (!castState.isRemotePlaying) {
                            castCoordinator.playRemote()
                        }
                    }
                }
            }
        } else {
            if (lastCastDispatchedUrl != null || castDispatchJob != null) {
                clearCastDispatchState()
            }
            val localFocusWanted = (musicWanted || mediaWanted) && !effectiveMutedForBackground
            val focusState = audioFocusCoordinator?.setMediaPlaybackWanted(localFocusWanted)
                ?: observedFocusState
            val localOutput = ParcelAudioPlaybackControlLogic.resolveLocalPlaybackOutput(
                musicWanted = musicWanted,
                mediaWanted = mediaWanted,
                cfg = i.cfg,
                appInForeground = appInForeground,
                focusState = focusState,
                sleepFadeMultiplier = sleepFadeMultiplier,
                mutedForBackground = effectiveMutedForBackground,
            )

            music.update(
                url = if (musicConfigured) effectiveMusicUrl else null,
                play = localOutput.musicWanted && localOutput.allowAudioOutput,
                loop = true,
                volume = localOutput.musicVolume,
            )

            media.update(
                url = if (mediaConfigured) audio?.url else null,
                play = localOutput.mediaWanted && localOutput.allowAudioOutput,
                loop = i.playback.loop || (audio?.loop == true),
                volume = localOutput.mediaVolume,
            )
            if (!mediaConfigured) {
                lastSeek = Float.NaN
            } else if (audio != null && i.playback.timeSeconds != lastSeek) {
                if (i.playback.timeSeconds > 0f) media.seekTo((i.playback.timeSeconds * 1000).toInt())
                lastSeek = i.playback.timeSeconds
            }
        }
        val effectiveFocusLostPermanently =
            (audioFocusCoordinator?.mediaFocusLostPermanently?.value ?: focusLostPermanently) &&
                !castConnected &&
                (musicConfigured || mediaConfigured)
        val mediaContinuityActive = ParcelAudioPlaybackControlLogic.shouldRetainMediaContinuity(
            musicConfigured = musicConfigured,
            mediaConfigured = mediaConfigured,
            masterMuted = i.cfg.masterMuted,
            wasContinuityActive = _state.value.mediaContinuityActive,
            reconnectContinuityActive = reconnectContinuityActive,
            awaitingPostReconnectParcel = awaitingPostReconnectParcel,
            connectionState = i.connectionState,
            hasParcelData = i.hasParcelData,
            mutedForBackground = backgroundMuted,
            userPaused = effectivePaused || effectiveFocusLostPermanently,
        )
        awaitingPostReconnectParcel = when {
            !mediaContinuityActive -> false
            reconnectContinuityActive -> true
            i.connectionState == ConnectionState.CONNECTED && !i.hasParcelData -> awaitingPostReconnectParcel
            else -> false
        }
        val resolvedMusicMessage = when {
            musicFilterBlockedDomain != null -> MediaAudioHostBridge.getString(
                appContext,
                MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS,
                musicFilterBlockedDomain,
            )

            musicFilterPendingDomain != null -> MediaAudioHostBridge.getString(
                appContext,
                MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS,
                musicFilterPendingDomain,
            )

            else -> _state.value.musicMessage
        }
        val resolvedMediaMessage = when {
            mediaFilterBlockedDomain != null -> MediaAudioHostBridge.getString(
                appContext,
                MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS,
                mediaFilterBlockedDomain,
            )

            mediaFilterPendingDomain != null -> MediaAudioHostBridge.getString(
                appContext,
                MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS,
                mediaFilterPendingDomain,
            )

            else -> _state.value.mediaMessage
        }
        _state.value = _state.value.copy(
            musicUrl = i.musicUrl,
            customMusicUrl = custom,
            activeMusicUrl = effectiveMusicUrl,
            musicMessage = resolvedMusicMessage,
            media = i.media,
            mediaMessage = resolvedMediaMessage,
            mediaOverride = reconciledOverride,
            mediaWanted = if (castConnected) mediaWanted else (mediaWanted && !effectiveMutedForBackground),
            meteredPaused = meteredPaused,
            meteredOverrideActive = meteredOverride,
            mediaContinuityActive = mediaContinuityActive,
            backgroundMuted = backgroundMuted,
            musicFilterBlockedDomain = musicFilterBlockedDomain,
            musicFilterPendingDomain = musicFilterPendingDomain,
            mediaFilterBlockedDomain = mediaFilterBlockedDomain,
            mediaFilterPendingDomain = mediaFilterPendingDomain,
        )
        syncMediaSession(
            parcelNameOverride = i.parcelName,
            regionNameOverride = regionName,
            hideLocationOverride = locationHidden,
            backgroundMutedOverride = backgroundMuted,
        )
    }

    private fun syncMediaSession(
        parcelNameOverride: String? = null,
        regionNameOverride: String? = null,
        hideLocationOverride: Boolean? = null,
        localeContext: Context = appContext,
        backgroundMutedOverride: Boolean? = null,
    ) {
        val cfg = settings.value
        val standby = headsetPttStandbyActive.value
        val keepSession = ParcelAudioPlaybackControlLogic.shouldKeepSessionActive(
            musicConfigured = lastMusicConfigured,
            mediaConfigured = lastMediaConfigured,
            masterMuted = cfg.masterMuted,
            mutedForBackground = backgroundMutedOverride ?: isBackgroundMuted(cfg = cfg),
        )
        if (!keepSession) {
            if (standby) {
                mediaSessionController.sync(
                    player = null,
                    active = false,
                    meta = StreamMeta(),
                    parcelName = null,
                    regionName = null,
                    fallbackTitle = resolveFallbackTitle(localeContext),
                    isPlaying = false,
                    headsetPttStandby = true,
                )
            } else {
                mediaSessionController.release()
            }
            return
        }
        val st = _state.value
        val castState = castCoordinator?.routeState?.value
        val castPlayer = if (castState?.isConnected == true) castCoordinator.activeCastPlayer else null
        val useMusic = lastMusicConfigured && (castPlayer != null || music.activePlayer != null)
        val activePlayer = castPlayer ?: if (useMusic) music.activePlayer else media.activePlayer
        val activeMeta = if (useMusic) st.musicMeta else st.mediaMeta
        val isPlaying = if (castPlayer != null && castState != null) {
            castState.isRemotePlaying
        } else if (useMusic) {
            st.music == StreamStatus.PLAYING || st.music == StreamStatus.PREPARING
        } else {
            st.mediaStatus == StreamStatus.PLAYING || st.mediaStatus == StreamStatus.PREPARING
        }
        val parcelName = parcelNameOverride ?: session.parcel.value?.name?.takeIf { it.isNotBlank() }
        val regionName = regionNameOverride ?: session.region.value?.name?.takeIf { it.isNotBlank() }
        val locationHidden = hideLocationOverride ?: hideLocation.value
        val fallbackTitle = resolveFallbackTitle(localeContext)

        mediaSessionController.sync(
            player = activePlayer,
            active = activePlayer != null,
            meta = activeMeta,
            parcelName = parcelName,
            regionName = regionName,
            fallbackTitle = fallbackTitle,
            isPlaying = isPlaying,
            hideLocation = locationHidden,
            headsetPttStandby = standby,
        )
    }

    fun resolveFallbackTitle(localeContext: Context = appContext): String = runCatching {
        MediaAudioHostBridge.getString(
            localeContext,
            MediaAudioStringKey.MEDIA_DEFAULT_TITLE,
        )
    }.getOrDefault("Parcel audio")

    /**
     * Re-localizes active parcel audio status messages and re-syncs [MediaSession] metadata on the
     * main thread after an in-app or system locale change so visible banners and fallback strings
     * like [R.string.media_default_title] reflect the active locale.
     */
    fun refreshLocale(refreshContext: Context = appContext) {
        scope.launch(mainDispatcher) {
            val current = _state.value
            val refreshedMusicMessage = when {
                current.musicFilterBlockedDomain != null -> MediaAudioHostBridge.getString(
                    refreshContext,
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS,
                    current.musicFilterBlockedDomain,
                )

                current.musicFilterPendingDomain != null -> MediaAudioHostBridge.getString(
                    refreshContext,
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS,
                    current.musicFilterPendingDomain,
                )

                current.musicMessage != null -> music.resolveCurrentMessage(refreshContext) ?: current.musicMessage

                else -> null
            }
            val refreshedMediaMessage = when {
                current.mediaFilterBlockedDomain != null -> MediaAudioHostBridge.getString(
                    refreshContext,
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_BLOCKED_STATUS,
                    current.mediaFilterBlockedDomain,
                )

                current.mediaFilterPendingDomain != null -> MediaAudioHostBridge.getString(
                    refreshContext,
                    MediaAudioStringKey.WORLD_SOUND_MEDIA_FILTER_PENDING_STATUS,
                    current.mediaFilterPendingDomain,
                )

                current.mediaMessage != null -> media.resolveCurrentMessage(refreshContext) ?: current.mediaMessage

                else -> null
            }
            if (refreshedMusicMessage != current.musicMessage || refreshedMediaMessage != current.mediaMessage) {
                _state.value = current.copy(
                    musicMessage = refreshedMusicMessage,
                    mediaMessage = refreshedMediaMessage,
                )
            }
            syncMediaSession(localeContext = refreshContext)
        }
    }

    fun release() {
        castCoordinator?.removeOnDisconnectListener(onCastDisconnected)
        clearCastDispatchState()
        onMusicPlaybackInactive()
        backgroundMuteOverride.value = false
        lastMusicConfigured = false
        lastMediaConfigured = false
        awaitingPostReconnectParcel = false
        suspendedForCacheReset = false
        _state.value = _state.value.copy(mediaContinuityActive = false, backgroundMuted = false)
        mediaSessionController.release()
        music.release()
        media.release()
        val _ = audioFocusCoordinator?.setMediaPlaybackWanted(false)
    }
}
