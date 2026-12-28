package app.linkpoint.viewer.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor

/** Identifies which Linkpoint media surface currently owns the active Google Cast queue. */
enum class CastMediaSource {
    NONE,
    PARCEL_MUSIC,
    PARCEL_MEDIA_AUDIO,
    PARCEL_VIDEO,
    SHARED_MEDIA_VIDEO,
}

/** Immutable snapshot of Google Cast availability, route connection, and remote playback state. */
data class CastRouteState(
    val isPlayServicesAvailable: Boolean = false,
    val isCastAvailable: Boolean = false,
    val hasAvailableRoutes: Boolean = false,
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val deviceName: String? = null,
    val activeSource: CastMediaSource = CastMediaSource.NONE,
    val activeMediaUrl: String? = null,
    val activeMediaTitle: String? = null,
    val activeMediaSubtitle: String? = null,
    val isRemotePlaying: Boolean = false,
    val remoteVolume: Float = 1f,
    val isRemoteMuted: Boolean = false,
    val lastError: String? = null,
) {
    /** True when a Cast receiver session is actively connected. */
    val isCastingRemotely: Boolean
        get() = isConnected
}

/** Checks Google Play Services availability without crashing on non-GMS builds or emulators. */
fun interface PlayServicesAvailabilityChecker {
    fun isPlayServicesAvailable(context: Context): Boolean

    companion object {
        val DEFAULT = PlayServicesAvailabilityChecker { context ->
            runCatching {
                GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
            }.getOrDefault(false)
        }
    }
}

/** Thin abstraction over Media3 [CastPlayer] for deterministic unit testing. */
interface CastPlayerHandle {
    val isPlaying: Boolean
    fun asPlayer(): Player?
    fun setMediaItem(mediaItem: MediaItem)
    fun prepare()
    fun play()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setStateListener(onPlayingChanged: (Boolean) -> Unit)
    fun release()
}

/** Snapshot produced by [CastSessionBackend] whenever session or route availability changes. */
data class CastBackendSnapshot(
    val isCastAvailable: Boolean = false,
    val hasAvailableRoutes: Boolean = false,
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val deviceName: String? = null,
    val remoteVolume: Float = 1f,
    val isRemoteMuted: Boolean = false,
    // Opaque process-local identity. Never placed into UI state or logs.
    val sessionIdentity: Any? = null,
)

/** Abstraction over Google Cast SDK (`CastContext`, `CastSession`, `MediaRouter`, and `CastPlayer`). */
interface CastSessionBackend {
    val castPlayer: CastPlayerHandle?
    fun currentSnapshot(): CastBackendSnapshot
    fun start(onSnapshotChanged: (CastBackendSnapshot) -> Unit)
    fun setRemoteVolume(volume: Float)
    fun setRemoteMuted(muted: Boolean)
    fun disconnect(stopCasting: Boolean = true)
    fun release()
}

@OptIn(UnstableApi::class)
private class Media3CastPlayerHandle(
    private val delegate: CastPlayer,
) : CastPlayerHandle {
    private var listener: Player.Listener? = null

    override val isPlaying: Boolean
        get() = runCatching { delegate.isPlaying || delegate.playWhenReady }.getOrDefault(false)

    override fun asPlayer(): Player = delegate

    override fun setMediaItem(mediaItem: MediaItem) {
        delegate.setMediaItem(mediaItem)
    }

    override fun prepare() {
        delegate.prepare()
    }

    override fun play() {
        delegate.play()
    }

    override fun pause() {
        delegate.pause()
    }

    override fun stop() {
        delegate.stop()
        delegate.clearMediaItems()
    }

    override fun seekTo(positionMs: Long) {
        delegate.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun setStateListener(onPlayingChanged: (Boolean) -> Unit) {
        listener?.let { existing -> delegate.removeListener(existing) }
        val created = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onPlayingChanged(isPlaying)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                onPlayingChanged(playWhenReady)
            }
        }
        listener = created
        delegate.addListener(created)
    }

    override fun release() {
        listener?.let { existing ->
            val _ = runCatching { delegate.removeListener(existing) }
        }
        listener = null
        val _ = runCatching { delegate.setSessionAvailabilityListener(null) }
        val _ = runCatching { delegate.release() }
    }
}

@OptIn(UnstableApi::class)
private class GoogleCastSessionBackend(
    private val appContext: Context,
) : CastSessionBackend {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { runnable ->
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
        } else {
            val _ = mainHandler.post(runnable)
        }
    }

    @Volatile private var castContext: CastContext? = null

    @Volatile private var playerHandle: Media3CastPlayerHandle? = null

    @Volatile private var mediaRouter: MediaRouter? = null

    @Volatile private var routeSelector: MediaRouteSelector? = null

    @Volatile private var callback: ((CastBackendSnapshot) -> Unit)? = null

    @Volatile private var started = false

    @Volatile private var released = false

    private val sessionManagerListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = notifySnapshot()
        override fun onSessionStarted(session: CastSession, sessionId: String) = notifySnapshot()
        override fun onSessionStartFailed(session: CastSession, error: Int) = notifySnapshot()
        override fun onSessionEnding(session: CastSession) = notifySnapshot()
        override fun onSessionEnded(session: CastSession, error: Int) = notifySnapshot()
        override fun onSessionResuming(session: CastSession, sessionId: String) = notifySnapshot()
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = notifySnapshot()
        override fun onSessionResumeFailed(session: CastSession, error: Int) = notifySnapshot()
        override fun onSessionSuspended(session: CastSession, reason: Int) = notifySnapshot()
    }

    private val mediaRouterCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = notifySnapshot()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = notifySnapshot()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = notifySnapshot()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = notifySnapshot()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = notifySnapshot()
    }

    override val castPlayer: CastPlayerHandle?
        get() = playerHandle

    override fun currentSnapshot(): CastBackendSnapshot {
        val ctx = castContext ?: return CastBackendSnapshot()
        val session = runCatching { ctx.sessionManager.currentCastSession }.getOrNull()
        val connected = session?.isConnected == true
        val connecting = session?.isConnecting == true
        val deviceName = runCatching { session?.castDevice?.friendlyName }.getOrNull()
        val remoteVolume = runCatching { session?.volume?.toFloat()?.coerceIn(0f, 1f) }.getOrNull() ?: 1f
        val isMuted = runCatching { session?.isMute }.getOrNull() ?: false
        val selector = routeSelector ?: runCatching { ctx.mergedSelector }.getOrNull()
        val router = mediaRouter
        val hasRoutes = if (router != null && selector != null) {
            runCatching {
                router.isRouteAvailable(selector, MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE)
            }.getOrDefault(false) || connected
        } else {
            connected
        }
        return CastBackendSnapshot(
            isCastAvailable = true,
            hasAvailableRoutes = hasRoutes,
            isConnecting = connecting,
            isConnected = connected,
            deviceName = deviceName,
            remoteVolume = remoteVolume,
            isRemoteMuted = isMuted,
            sessionIdentity = session,
        )
    }

    override fun start(onSnapshotChanged: (CastBackendSnapshot) -> Unit) {
        callback = onSnapshotChanged
        if (started || released) return
        started = true
        mainExecutor.execute {
            if (released) return@execute
            val task = runCatching {
                CastContext.getSharedInstance(appContext, mainExecutor)
            }.getOrElse { err ->
                Log.w(TAG, "CastContext unavailable: ${err.message}")
                notifySnapshot()
                return@execute
            }
            val _ = task.addOnSuccessListener(mainExecutor) { ctx ->
                if (released) return@addOnSuccessListener
                castContext = ctx
                val _ = runCatching {
                    ctx.sessionManager.addSessionManagerListener(sessionManagerListener, CastSession::class.java)
                }
                val selector = runCatching { ctx.mergedSelector }.getOrNull()
                    ?: MediaRouteSelector.Builder()
                        .addControlCategory(
                            CastMediaControlIntent.categoryForCast(
                                CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID,
                            ),
                        )
                        .build()
                routeSelector = selector
                val _ = runCatching {
                    val router = MediaRouter.getInstance(appContext)
                    mediaRouter = router
                    router.addCallback(
                        selector,
                        mediaRouterCallback,
                        MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY,
                    )
                }
                val _ = runCatching {
                    val cast = CastPlayer(ctx)
                    cast.setSessionAvailabilityListener(object : SessionAvailabilityListener {
                        override fun onCastSessionAvailable() = notifySnapshot()
                        override fun onCastSessionUnavailable() = notifySnapshot()
                    })
                    playerHandle = Media3CastPlayerHandle(cast)
                }
                notifySnapshot()
            }.addOnFailureListener(mainExecutor) { err ->
                Log.w(TAG, "CastContext initialization failed: ${err.message}")
                notifySnapshot()
            }
        }
    }

    override fun setRemoteVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f).toDouble()
        mainExecutor.execute {
            val session = runCatching { castContext?.sessionManager?.currentCastSession }.getOrNull()
            if (session != null && session.isConnected) {
                val _ = runCatching { session.volume = clamped }
                notifySnapshot()
            }
        }
    }

    override fun setRemoteMuted(muted: Boolean) {
        mainExecutor.execute {
            val session = runCatching { castContext?.sessionManager?.currentCastSession }.getOrNull()
            if (session != null && session.isConnected) {
                val _ = runCatching { session.isMute = muted }
                notifySnapshot()
            }
        }
    }

    override fun disconnect(stopCasting: Boolean) {
        mainExecutor.execute {
            val _ = runCatching {
                castContext?.sessionManager?.endCurrentSession(stopCasting)
            }
            notifySnapshot()
        }
    }

    override fun release() {
        released = true
        callback = null
        mainExecutor.execute {
            val router = mediaRouter
            mediaRouter = null
            if (router != null) {
                val _ = runCatching { router.removeCallback(mediaRouterCallback) }
            }
            val ctx = castContext
            castContext = null
            if (ctx != null) {
                val _ = runCatching {
                    ctx.sessionManager.removeSessionManagerListener(sessionManagerListener, CastSession::class.java)
                }
            }
            playerHandle?.release()
            playerHandle = null
        }
    }

    private fun notifySnapshot() {
        val cb = callback ?: return
        cb(currentSnapshot())
    }

    companion object {
        private const val TAG = "GoogleCastBackend"
    }
}

/**
 * Coordinates Google Cast session discovery, pre-cast URL security validation, Media3 [CastPlayer]
 * dispatch, and [AppAudioFocusCoordinator] remote-casting arbitration.
 *
 * Lazily initializes `CastContext` only when Google Play Services is available; on non-GMS devices
 * it reports [CastRouteState.isCastAvailable] as `false` cleanly without throwing.
 */
class CastSessionCoordinator(
    context: Context,
    private val audioFocusCoordinator: AppAudioFocusCoordinator? = null,
    private val urlValidator: PreCastUrlValidator = PreCastUrlValidator(),
    private val playServicesChecker: PlayServicesAvailabilityChecker = PlayServicesAvailabilityChecker.DEFAULT,
    private val backendFactory: (Context) -> CastSessionBackend = { GoogleCastSessionBackend(it) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val appContext = context.applicationContext
    private val _routeState = MutableStateFlow(CastRouteState())
    val routeState: StateFlow<CastRouteState> = _routeState.asStateFlow()

    private val lock = Any()
    private var initialized = false
    private var released = false
    private var backend: CastSessionBackend? = null
    private var wasConnected = false
    private val mediaRequests = CastMediaRequestFence()
    private var backendSessionIdentity: Any? = null

    private val disconnectListeners = mutableListOf<() -> Unit>()

    /** Active Media3 [Player] backed by `CastPlayer` when a Cast session is connected, or `null`. */
    val activeCastPlayer: Player?
        get() = if (_routeState.value.isConnected) {
            synchronized(lock) { backend?.castPlayer?.asPlayer() }
        } else {
            null
        }

    /**
     * Lazily checks Google Play Services availability and starts Cast route/session observation.
     * Safe to invoke multiple times; no-ops cleanly when Google Play Services is unavailable.
     */
    fun initializeIfAvailable() {
        val toStart: CastSessionBackend?
        synchronized(lock) {
            if (initialized || released) return
            initialized = true
            val playServicesAvailable = playServicesChecker.isPlayServicesAvailable(appContext)
            if (!playServicesAvailable) {
                _routeState.value = CastRouteState(
                    isPlayServicesAvailable = false,
                    isCastAvailable = false,
                )
                return
            }
            _routeState.update { it.copy(isPlayServicesAvailable = true) }
            toStart = backendFactory(appContext).also { backend = it }
        }
        toStart?.start { snapshot ->
            applyBackendSnapshot(snapshot)
        }
    }

    /** Registers a callback invoked when an active Cast session disconnects. */
    fun addOnDisconnectListener(listener: () -> Unit) {
        synchronized(lock) {
            val _ = disconnectListeners.add(listener)
        }
    }

    /** Removes a previously registered Cast disconnect listener. */
    fun removeOnDisconnectListener(listener: () -> Unit) {
        synchronized(lock) {
            val _ = disconnectListeners.remove(listener)
        }
    }

    /**
     * Validates [rawUrl] via [PreCastUrlValidator] (`ParcelMediaHttpGuard` + `MediaDomainPolicy`)
     * before calling `CastPlayer.setMediaItem`. Never sends unvalidated, private, or blocked URLs
     * to the Cast receiver.
     */
    suspend fun castMedia(
        rawUrl: String,
        source: CastMediaSource,
        title: String? = null,
        subtitle: String? = null,
        mimeType: String? = null,
        isVideo: Boolean = false,
        domainFilterEvaluator: ((String) -> MediaDomainEvaluation)? = null,
    ): PreCastValidationResult {
        initializeIfAvailable()
        val requestGeneration = synchronized(lock) {
            if (released || !_routeState.value.isConnected || backend?.castPlayer == null) {
                return PreCastValidationResult.Rejected(
                    reason = PreCastRejectionReason.NETWORK_OR_HTTP_ERROR,
                    detail = "No active Cast session",
                )
            }
            mediaRequests.begin()
        }
        val validation = withContext(ioDispatcher) {
            urlValidator.validate(rawUrl, domainFilterEvaluator)
        }
        ensureCurrentMediaRequest(requestGeneration)
        if (validation is PreCastValidationResult.Rejected) {
            synchronized(lock) {
                ensureCurrentMediaRequest(requestGeneration)
                _routeState.update {
                    it.copy(lastError = validation.detail ?: validation.reason.name)
                }
            }
            return validation
        }
        val allowed = validation as PreCastValidationResult.Allowed
        val resolvedMimeType = mimeType?.takeIf { it.isNotBlank() }
            ?: allowed.mimeType?.takeIf { it.isNotBlank() }
            ?: inferMimeType(allowed.resolvedUrl, allowed.isHls, isVideo)
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: allowed.title
        val resolvedSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }

        val mediaMetadata = MediaMetadata.Builder().apply {
            resolvedTitle?.let {
                val _ = setTitle(it)
                val _ = setDisplayTitle(it)
            }
            resolvedSubtitle?.let { val _ = setSubtitle(it) }
        }.build()

        val mediaItem = MediaItem.Builder()
            .setUri(allowed.resolvedUrl.toUri())
            .setMimeType(resolvedMimeType)
            .setMediaMetadata(mediaMetadata)
            .build()

        return withContext(mainDispatcher) {
            synchronized(lock) {
                // Fence the SDK effects and state publication against route/stop supersession,
                // including a replacement receiver with the same visible device name.
                ensureCurrentMediaRequest(requestGeneration)
                val handle = backend?.castPlayer ?: throw CancellationException("Cast media player replaced")
                // Ignore callbacks from the outgoing item and from preparation of the
                // incoming item until all dispatch steps have succeeded.
                mediaRequests.unbindPlayback()
                handle.setStateListener { playing ->
                    synchronized(lock) {
                        if (mediaRequests.acceptsPlayback(requestGeneration)) {
                            _routeState.update { current ->
                                if (current.isConnected) current.copy(isRemotePlaying = playing) else current
                            }
                        }
                    }
                }
                ensureCurrentMediaRequest(requestGeneration)
                handle.setMediaItem(mediaItem)
                ensureCurrentMediaRequest(requestGeneration)
                handle.prepare()
                ensureCurrentMediaRequest(requestGeneration)
                handle.play()
                ensureCurrentMediaRequest(requestGeneration)
                mediaRequests.bindPlayback(requestGeneration)
                audioFocusCoordinator?.setRemoteCastingActive(true)
                _routeState.update {
                    it.copy(
                        activeSource = source,
                        activeMediaUrl = allowed.resolvedUrl,
                        activeMediaTitle = resolvedTitle,
                        activeMediaSubtitle = resolvedSubtitle,
                        isRemotePlaying = true,
                        lastError = null,
                    )
                }
                allowed
            }
        }
    }

    private fun ensureCurrentMediaRequest(generation: Long) {
        synchronized(lock) {
            if (released || !_routeState.value.isConnected || !mediaRequests.isCurrent(generation)) {
                // Supersession is cancellation, not a validation rejection; a stale caller
                // must not clear/stop a newer successful request in its error handler.
                throw CancellationException("Cast media request superseded")
            }
        }
    }

    /** Resumes remote playback on the connected Cast receiver. */
    fun playRemote() {
        synchronized(lock) {
            val handle = backend?.castPlayer ?: return
            if (!_routeState.value.isConnected || _routeState.value.activeMediaUrl == null) return
            handle.play()
            _routeState.update { it.copy(isRemotePlaying = true) }
        }
    }

    /** Pauses remote playback on the connected Cast receiver. */
    fun pauseRemote() {
        synchronized(lock) {
            mediaRequests.supersedePending()
            val handle = backend?.castPlayer ?: return
            if (!_routeState.value.isConnected) return
            handle.pause()
            _routeState.update { it.copy(isRemotePlaying = false) }
        }
    }

    /** Toggles remote play/pause on the connected Cast receiver. */
    fun togglePlayPauseRemote() {
        if (_routeState.value.isRemotePlaying) {
            pauseRemote()
        } else {
            playRemote()
        }
    }

    /** Stops remote media playback without necessarily ending the Cast session. */
    fun stopRemote() {
        synchronized(lock) {
            mediaRequests.clearPlayback()
            backend?.castPlayer?.stop()
            _routeState.update {
                it.copy(
                    activeSource = CastMediaSource.NONE,
                    activeMediaUrl = null,
                    activeMediaTitle = null,
                    activeMediaSubtitle = null,
                    isRemotePlaying = false,
                )
            }
        }
    }

    /** Seeks remote playback on the connected Cast receiver. */
    fun seekRemote(positionMs: Long) {
        val handle = synchronized(lock) { backend?.castPlayer } ?: return
        if (!_routeState.value.isConnected) return
        handle.seekTo(positionMs.coerceAtLeast(0L))
    }

    /** Adjusts the Cast receiver volume in `[0f, 1f]`. */
    fun setRemoteVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        synchronized(lock) { backend }?.setRemoteVolume(clamped)
        _routeState.update { it.copy(remoteVolume = clamped, isRemoteMuted = clamped == 0f) }
    }

    /** Disconnects from the active Cast receiver and releases remote casting focus state. */
    fun disconnect(stopCasting: Boolean = true) {
        val b = synchronized(lock) {
            mediaRequests.clearPlayback()
            backend
        }
        b?.castPlayer?.stop()
        b?.disconnect(stopCasting)
        handleDisconnectedTransition()
    }

    /**
     * Test hook for Compose UI tests to drive deterministic [CastRouteState] snapshots without
     * requiring Google Play Services or a real Chromecast device.
     */
    fun setRouteStateForTesting(state: CastRouteState) {
        synchronized(lock) {
            initialized = true
        }
        _routeState.value = state
        audioFocusCoordinator?.setRemoteCastingActive(state.isConnected)
    }

    /** Releases all Cast SDK listeners, MediaRouter callbacks, and the underlying [CastPlayer]. */
    fun release() {
        val toRelease: CastSessionBackend?
        synchronized(lock) {
            released = true
            mediaRequests.clearPlayback()
            toRelease = backend
            backend = null
            backendSessionIdentity = null
            disconnectListeners.clear()
        }
        toRelease?.release()
        audioFocusCoordinator?.setRemoteCastingActive(false)
        _routeState.value = CastRouteState()
    }

    private fun applyBackendSnapshot(snapshot: CastBackendSnapshot) {
        val disconnectedNow: Boolean
        synchronized(lock) {
            if (released) return
            disconnectedNow = wasConnected && !snapshot.isConnected
            val routeChanged = wasConnected != snapshot.isConnected ||
                backendSessionIdentity !== snapshot.sessionIdentity ||
                _routeState.value.deviceName != snapshot.deviceName
            if (routeChanged) mediaRequests.clearPlayback()
            backendSessionIdentity = snapshot.sessionIdentity
            wasConnected = snapshot.isConnected
            _routeState.update { current ->
                if (snapshot.isConnected) {
                    current.copy(
                        isPlayServicesAvailable = true,
                        isCastAvailable = snapshot.isCastAvailable,
                        hasAvailableRoutes = snapshot.hasAvailableRoutes,
                        isConnecting = snapshot.isConnecting,
                        isConnected = true,
                        deviceName = snapshot.deviceName,
                        activeSource = if (routeChanged) CastMediaSource.NONE else current.activeSource,
                        activeMediaUrl = if (routeChanged) null else current.activeMediaUrl,
                        activeMediaTitle = if (routeChanged) null else current.activeMediaTitle,
                        activeMediaSubtitle = if (routeChanged) null else current.activeMediaSubtitle,
                        isRemotePlaying = !routeChanged && current.isRemotePlaying,
                        lastError = if (routeChanged) null else current.lastError,
                        remoteVolume = snapshot.remoteVolume,
                        isRemoteMuted = snapshot.isRemoteMuted,
                    )
                } else {
                    current.copy(
                        isPlayServicesAvailable = current.isPlayServicesAvailable || snapshot.isCastAvailable,
                        isCastAvailable = snapshot.isCastAvailable,
                        hasAvailableRoutes = snapshot.hasAvailableRoutes,
                        isConnecting = snapshot.isConnecting,
                        isConnected = false,
                        deviceName = null,
                        activeSource = CastMediaSource.NONE,
                        activeMediaUrl = null,
                        activeMediaTitle = null,
                        activeMediaSubtitle = null,
                        isRemotePlaying = false,
                        remoteVolume = snapshot.remoteVolume,
                        isRemoteMuted = snapshot.isRemoteMuted,
                    )
                }
            }
        }
        audioFocusCoordinator?.setRemoteCastingActive(snapshot.isConnected)
        if (disconnectedNow) {
            notifyDisconnectListeners()
        }
    }

    private fun handleDisconnectedTransition() {
        val wasActive: Boolean
        synchronized(lock) {
            wasActive = wasConnected || _routeState.value.isConnected
            mediaRequests.clearPlayback()
            wasConnected = false
            backendSessionIdentity = null
        }
        audioFocusCoordinator?.setRemoteCastingActive(false)
        _routeState.update { current ->
            current.copy(
                isConnecting = false,
                isConnected = false,
                deviceName = null,
                activeSource = CastMediaSource.NONE,
                activeMediaUrl = null,
                activeMediaTitle = null,
                activeMediaSubtitle = null,
                isRemotePlaying = false,
            )
        }
        if (wasActive) {
            notifyDisconnectListeners()
        }
    }

    private fun notifyDisconnectListeners() {
        val snapshot = synchronized(lock) { disconnectListeners.toList() }
        for (listener in snapshot) {
            val _ = runCatching { listener() }
        }
    }

    private fun inferMimeType(
        url: String,
        isHls: Boolean,
        isVideo: Boolean,
    ): String {
        if (isHls) return "application/x-mpegURL"
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".m3u8") -> "application/x-mpegURL"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".webm") -> if (isVideo) "video/webm" else "audio/webm"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".ogg") || lower.endsWith(".oga") -> "audio/ogg"
            lower.endsWith(".opus") -> "audio/opus"
            lower.endsWith(".mp3") -> "audio/mpeg"
            isVideo -> "video/mp4"
            else -> "audio/mpeg"
        }
    }
}
