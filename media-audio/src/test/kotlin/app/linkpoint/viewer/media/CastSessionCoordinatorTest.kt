package app.linkpoint.viewer.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MediaPlayback
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.customMusicUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CastSessionCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeCastPlayerHandle : CastPlayerHandle {
        val loadedItems = mutableListOf<MediaItem>()
        var playing: Boolean = false
        var prepareCalls: Int = 0
        var playCalls: Int = 0
        var pauseCalls: Int = 0
        var stopCalls: Int = 0
        var released: Boolean = false
        private var stateListener: ((Boolean) -> Unit)? = null

        override val isPlaying: Boolean
            get() = playing

        override fun asPlayer(): Player? = null

        override fun setMediaItem(mediaItem: MediaItem) {
            loadedItems += mediaItem
        }

        override fun prepare() {
            prepareCalls++
        }

        override fun play() {
            playCalls++
            playing = true
            stateListener?.invoke(true)
        }

        override fun pause() {
            pauseCalls++
            playing = false
            stateListener?.invoke(false)
        }

        override fun stop() {
            stopCalls++
            playing = false
            stateListener?.invoke(false)
        }

        override fun seekTo(positionMs: Long) = Unit

        override fun setStateListener(onPlayingChanged: (Boolean) -> Unit) {
            stateListener = onPlayingChanged
        }

        fun emitLatePlaybackEvent(playing: Boolean) {
            stateListener?.invoke(playing)
        }

        override fun release() {
            released = true
            playing = false
        }
    }

    private class FakeCastSessionBackend(
        val playerHandle: FakeCastPlayerHandle = FakeCastPlayerHandle(),
    ) : CastSessionBackend {
        private var snapshotCallback: ((CastBackendSnapshot) -> Unit)? = null
        private var snapshot = CastBackendSnapshot(isCastAvailable = true, hasAvailableRoutes = true)
        var disconnectCalls: Int = 0
        var lastVolume: Float = 1f
        var lastMuted: Boolean = false
        var released: Boolean = false

        override val castPlayer: CastPlayerHandle
            get() = playerHandle

        override fun currentSnapshot(): CastBackendSnapshot = snapshot

        override fun start(onSnapshotChanged: (CastBackendSnapshot) -> Unit) {
            snapshotCallback = onSnapshotChanged
            onSnapshotChanged(snapshot)
        }

        fun emitSnapshot(next: CastBackendSnapshot) {
            snapshot = next
            snapshotCallback?.invoke(next)
        }

        override fun setRemoteVolume(volume: Float) {
            lastVolume = volume
        }

        override fun setRemoteMuted(muted: Boolean) {
            lastMuted = muted
        }

        override fun disconnect(stopCasting: Boolean) {
            disconnectCalls++
            emitSnapshot(
                snapshot.copy(
                    isConnecting = false,
                    isConnected = false,
                    deviceName = null,
                ),
            )
        }

        override fun release() {
            released = true
            playerHandle.release()
        }
    }

    private fun validatorAllowingPublic(): PreCastUrlValidator {
        val client = OkHttpClient.Builder()
            .dns(Dns { listOf(InetAddress.getByName("93.184.216.34")) })
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                Response.Builder()
                    .request(Request.Builder().url(url).build())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            .build()
        return PreCastUrlValidator(okHttpClientOverride = client)
    }

    @Test
    fun reportsUnavailableCleanlyWhenPlayServicesAbsent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var factoryCalls = 0
        val coordinator = CastSessionCoordinator(
            context = context,
            audioFocusCoordinator = null,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { false },
            backendFactory = {
                factoryCalls++
                FakeCastSessionBackend()
            },
        )

        coordinator.initializeIfAvailable()
        assertEquals(0, factoryCalls)
        assertFalse(coordinator.routeState.value.isPlayServicesAvailable)
        assertFalse(coordinator.routeState.value.isCastAvailable)
        assertFalse(coordinator.routeState.value.isConnected)
    }

    @Test
    fun rejectsUnvalidatedOrBlockedUrlBeforeCallingCastPlayer() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val backend = FakeCastSessionBackend()
        val coordinator = CastSessionCoordinator(
            context = context,
            audioFocusCoordinator = null,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )

        coordinator.initializeIfAvailable()
        backend.emitSnapshot(
            CastBackendSnapshot(
                isCastAvailable = true,
                hasAvailableRoutes = true,
                isConnected = true,
                deviceName = "Living Room Speaker",
                remoteVolume = 0.7f,
            ),
        )

        val privateResult = coordinator.castMedia(
            rawUrl = "http://127.0.0.1:8000/internal.mp3",
            source = CastMediaSource.PARCEL_MUSIC,
            title = "Local",
            isVideo = false,
        )
        assertTrue(privateResult is PreCastValidationResult.Rejected)
        assertTrue(backend.playerHandle.loadedItems.isEmpty())

        val blockedResult = coordinator.castMedia(
            rawUrl = "https://blocked.example.com/stream.mp3",
            source = CastMediaSource.PARCEL_MUSIC,
            title = "Blocked",
            isVideo = false,
            domainFilterEvaluator = { MediaDomainEvaluation.BLOCKED },
        )
        assertTrue(blockedResult is PreCastValidationResult.Rejected)
        assertTrue(backend.playerHandle.loadedItems.isEmpty())
    }

    @Test
    fun dispatchesValidatedUrlAndForwardsRemoteControlsAndDisconnect() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val backend = FakeCastSessionBackend()
        val focusCoordinator = AppAudioFocusCoordinator(context)
        var disconnectCallbacks = 0
        val coordinator = CastSessionCoordinator(
            context = context,
            audioFocusCoordinator = focusCoordinator,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        coordinator.addOnDisconnectListener { disconnectCallbacks++ }

        coordinator.initializeIfAvailable()
        backend.emitSnapshot(
            CastBackendSnapshot(
                isCastAvailable = true,
                hasAvailableRoutes = true,
                isConnected = true,
                deviceName = "Living Room TV",
                remoteVolume = 0.65f,
            ),
        )
        assertTrue(coordinator.routeState.value.isConnected)
        assertEquals("Living Room TV", coordinator.routeState.value.deviceName)
        assertTrue(focusCoordinator.isRemoteCastingActive)

        val allowed = coordinator.castMedia(
            rawUrl = "https://stream.example.com/live.mp3",
            source = CastMediaSource.PARCEL_MUSIC,
            title = "Midnight Jazz",
            subtitle = "Jazz Club Parcel",
            isVideo = false,
            domainFilterEvaluator = { MediaDomainEvaluation.ALLOWED },
        )
        assertTrue(allowed is PreCastValidationResult.Allowed)
        assertEquals(1, backend.playerHandle.loadedItems.size)
        assertEquals(
            "https://stream.example.com/live.mp3",
            backend.playerHandle.loadedItems.single().localConfiguration?.uri?.toString(),
        )
        assertEquals(CastMediaSource.PARCEL_MUSIC, coordinator.routeState.value.activeSource)
        assertEquals("Midnight Jazz", coordinator.routeState.value.activeMediaTitle)
        assertTrue(coordinator.routeState.value.isRemotePlaying)

        coordinator.togglePlayPauseRemote()
        assertEquals(1, backend.playerHandle.pauseCalls)
        assertFalse(coordinator.routeState.value.isRemotePlaying)

        coordinator.togglePlayPauseRemote()
        assertEquals(2, backend.playerHandle.playCalls)
        assertTrue(coordinator.routeState.value.isRemotePlaying)

        coordinator.setRemoteVolume(0.4f)
        assertEquals(0.4f, backend.lastVolume, 0.001f)
        assertEquals(0.4f, coordinator.routeState.value.remoteVolume, 0.001f)

        coordinator.stopRemote()
        assertEquals(1, backend.playerHandle.stopCalls)
        assertFalse(coordinator.routeState.value.isRemotePlaying)

        coordinator.disconnect()
        assertEquals(1, backend.disconnectCalls)
        assertEquals(1, disconnectCallbacks)
        assertFalse(coordinator.routeState.value.isConnected)
        assertFalse(focusCoordinator.isRemoteCastingActive)
    }

    @Test
    fun validationCannotRestartStoppedMediaOrSendItToAReplacementReceiver() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        for (invalidation in listOf("stop", "pause", "disconnect", "same-name-replacement")) {
            val backend = FakeCastSessionBackend()
            lateinit var coordinator: CastSessionCoordinator
            val connected = CastBackendSnapshot(
                isCastAvailable = true,
                isConnected = true,
                deviceName = "First receiver",
                sessionIdentity = Any(),
            )
            var invalidateDuringValidation = true
            val validator = PreCastUrlValidator(
                okHttpClientOverride = OkHttpClient.Builder().addInterceptor { chain ->
                    if (invalidateDuringValidation) {
                        invalidateDuringValidation = false
                        when (invalidation) {
                            "stop" -> coordinator.stopRemote()

                            "pause" -> coordinator.pauseRemote()

                            "disconnect" -> {
                                coordinator.disconnect()
                                backend.emitSnapshot(connected.copy(deviceName = "Replacement receiver", sessionIdentity = Any()))
                            }

                            else -> backend.emitSnapshot(connected.copy(sessionIdentity = Any()))
                        }
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody("audio/mpeg".toMediaType()))
                        .build()
                }.build(),
            )
            coordinator = CastSessionCoordinator(
                context = context,
                urlValidator = validator,
                playServicesChecker = PlayServicesAvailabilityChecker { true },
                backendFactory = { backend },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
            )
            coordinator.initializeIfAvailable()
            backend.emitSnapshot(connected)
            val result = runCatching {
                coordinator.castMedia("https://stream.example.com/old.mp3", CastMediaSource.PARCEL_MUSIC)
            }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertTrue(backend.playerHandle.loadedItems.isEmpty())
            assertEquals(CastMediaSource.NONE, coordinator.routeState.value.activeSource)

            // A fresh explicit request on the current route still succeeds.
            val fresh = coordinator.castMedia("https://stream.example.com/new.mp3", CastMediaSource.PARCEL_MUSIC)
            assertTrue(fresh is PreCastValidationResult.Allowed)
            assertEquals(1, backend.playerHandle.loadedItems.size)
            assertEquals("https://stream.example.com/new.mp3", coordinator.routeState.value.activeMediaUrl)
            coordinator.stopRemote()
            backend.playerHandle.emitLatePlaybackEvent(true)
            val callsAfterStop = backend.playerHandle.playCalls
            coordinator.playRemote()
            assertEquals(callsAfterStop, backend.playerHandle.playCalls)
            assertFalse(coordinator.routeState.value.isRemotePlaying)
            assertEquals(CastMediaSource.NONE, coordinator.routeState.value.activeSource)
            coordinator.release()
        }
    }

    @Test
    fun parcelAudioExplicitStopStaysStoppedAndPlayRevalidatesSelectedCustomStream() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val prefs = Prefs(context)
        val custom = "https://stream.example.com/custom.mp3"
        prefs.customMusicUrl = custom
        val backend = FakeCastSessionBackend()
        val cast = CastSessionCoordinator(
            context = context,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        cast.initializeIfAvailable()
        backend.emitSnapshot(CastBackendSnapshot(isCastAvailable = true, isConnected = true, deviceName = "Receiver"))
        val player = ParcelAudioPlayer(
            context = context,
            session = ViewerSession(UrlConnectionHttp(), scope),
            prefs = prefs,
            scope = scope,
            settings = MutableStateFlow(AudioSettings(masterMuted = false, musicOn = true, musicVolume = 0.8f)),
            castCoordinator = cast,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        try {
            runCurrent()
            assertEquals(custom, cast.routeState.value.activeMediaUrl)
            val initialLoads = backend.playerHandle.loadedItems.size
            player.stopFromMediaControls()
            runCurrent()
            assertEquals(initialLoads, backend.playerHandle.loadedItems.size)
            assertEquals(CastMediaSource.NONE, cast.routeState.value.activeSource)

            player.playFromMediaControls()
            runCurrent()
            assertEquals(custom, cast.routeState.value.activeMediaUrl)
            assertTrue(backend.playerHandle.loadedItems.size > initialLoads)
            assertTrue(cast.routeState.value.isRemotePlaying)
        } finally {
            player.release()
            scope.cancel()
            cast.release()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> sessionMutableFlow(session: ViewerSession, fieldName: String): MutableStateFlow<T> {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        return field.get(session) as MutableStateFlow<T>
    }

    @Test
    fun parcelAudioCastRedactsParcelTitleAndSubtitleWhenHideLocationEnabledInitially() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val prefs = Prefs(context).apply { customMusicUrl = "" }
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val hideLocation = MutableStateFlow(true)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                musicOn = true,
                musicVolume = 0.8f,
                mediaOn = true,
                mediaVolume = 0.8f,
            ),
        )
        val backend = FakeCastSessionBackend()
        val cast = CastSessionCoordinator(
            context = context,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        cast.initializeIfAvailable()
        backend.emitSnapshot(CastBackendSnapshot(isCastAvailable = true, isConnected = true, deviceName = "Receiver"))

        val musicUrl = "https://stream.example.com/parcel-music.mp3"
        val mediaUrl = "https://stream.example.com/parcel-media.mp3"
        val parcel = ParcelInfo(
            localId = 7,
            name = "Secret Jazz Club",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 10,
            musicUrl = musicUrl,
            mediaUrl = mediaUrl,
        )
        sessionMutableFlow<ConnectionState>(session, "_state").value = ConnectionState.CONNECTED
        sessionMutableFlow<ParcelInfo?>(session, "_parcel").value = parcel
        sessionMutableFlow<RegionInfo?>(session, "_region").value = RegionInfo(
            name = "Hidden Isle",
            access = 0,
            handle = 1L,
        )

        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = settings,
            hideLocation = hideLocation,
            castCoordinator = cast,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        try {
            runCurrent()
            val fallbackTitle = player.resolveFallbackTitle()
            assertEquals(musicUrl, cast.routeState.value.activeMediaUrl)
            assertEquals(CastMediaSource.PARCEL_MUSIC, cast.routeState.value.activeSource)
            assertEquals(fallbackTitle, cast.routeState.value.activeMediaTitle)
            assertNull(cast.routeState.value.activeMediaSubtitle)
            val musicItem = backend.playerHandle.loadedItems.last()
            assertEquals(fallbackTitle, musicItem.mediaMetadata.title?.toString())
            assertEquals(fallbackTitle, musicItem.mediaMetadata.displayTitle?.toString())
            assertNull(musicItem.mediaMetadata.subtitle)

            // Switch to PARCEL_MEDIA_AUDIO with a blank media description; title must still redact parcelName.
            sessionMutableFlow<ParcelMedia?>(session, "_parcelMedia").value = ParcelMedia(
                url = mediaUrl,
                mediaId = null,
                autoScale = false,
                type = "audio/mpeg",
                description = "   ",
                width = 0,
                height = 0,
                loop = false,
            )
            sessionMutableFlow<MediaPlayback>(session, "_mediaPlayback").value = MediaPlayback(state = MediaState.PLAYING)
            settings.value = settings.value.copy(musicOn = false, mediaOn = true)
            runCurrent()

            assertEquals(mediaUrl, cast.routeState.value.activeMediaUrl)
            assertEquals(CastMediaSource.PARCEL_MEDIA_AUDIO, cast.routeState.value.activeSource)
            assertEquals(fallbackTitle, cast.routeState.value.activeMediaTitle)
            assertNull(cast.routeState.value.activeMediaSubtitle)
            val mediaItem = backend.playerHandle.loadedItems.last()
            assertEquals(fallbackTitle, mediaItem.mediaMetadata.title?.toString())
            assertEquals(fallbackTitle, mediaItem.mediaMetadata.displayTitle?.toString())
            assertNull(mediaItem.mediaMetadata.subtitle)
        } finally {
            player.release()
            scope.cancel()
            cast.release()
        }
    }

    @Test
    fun parcelAudioCastRedispatchesWhenHideLocationTogglesMidStream() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val prefs = Prefs(context).apply { customMusicUrl = "" }
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val hideLocation = MutableStateFlow(false)
        val backend = FakeCastSessionBackend()
        val cast = CastSessionCoordinator(
            context = context,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        cast.initializeIfAvailable()
        backend.emitSnapshot(CastBackendSnapshot(isCastAvailable = true, isConnected = true, deviceName = "Receiver"))

        val musicUrl = "https://stream.example.com/toggle.mp3"
        sessionMutableFlow<ConnectionState>(session, "_state").value = ConnectionState.CONNECTED
        sessionMutableFlow<ParcelInfo?>(session, "_parcel").value = ParcelInfo(
            localId = 8,
            name = "Secret Jazz Club",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 10,
            musicUrl = musicUrl,
            mediaUrl = "",
        )
        sessionMutableFlow<RegionInfo?>(session, "_region").value = RegionInfo(
            name = "Hidden Isle",
            access = 0,
            handle = 2L,
        )

        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = MutableStateFlow(AudioSettings(masterMuted = false, musicOn = true, musicVolume = 0.8f)),
            hideLocation = hideLocation,
            castCoordinator = cast,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        try {
            runCurrent()
            val fallbackTitle = player.resolveFallbackTitle()
            assertEquals(1, backend.playerHandle.loadedItems.size)
            assertEquals("Secret Jazz Club", cast.routeState.value.activeMediaTitle)
            assertEquals("Secret Jazz Club · Hidden Isle", cast.routeState.value.activeMediaSubtitle)

            // Enabling Privacy Shield / RLVa @showloc=n mid-stream re-dispatches with redacted metadata.
            hideLocation.value = true
            runCurrent()
            assertEquals(2, backend.playerHandle.loadedItems.size)
            assertEquals(fallbackTitle, cast.routeState.value.activeMediaTitle)
            assertNull(cast.routeState.value.activeMediaSubtitle)
            val redactedItem = backend.playerHandle.loadedItems.last()
            assertEquals(fallbackTitle, redactedItem.mediaMetadata.title?.toString())
            assertNull(redactedItem.mediaMetadata.subtitle)

            // Disabling hideLocation mid-stream restores parcel and region metadata on the receiver.
            hideLocation.value = false
            runCurrent()
            assertEquals(3, backend.playerHandle.loadedItems.size)
            assertEquals("Secret Jazz Club", cast.routeState.value.activeMediaTitle)
            assertEquals("Secret Jazz Club · Hidden Isle", cast.routeState.value.activeMediaSubtitle)
        } finally {
            player.release()
            scope.cancel()
            cast.release()
        }
    }

    @Test
    fun parcelAudioCastStopsRemoteAndClearsMetadataWhenHideLocationEnabledWhilePaused() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val prefs = Prefs(context).apply { customMusicUrl = "" }
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val hideLocation = MutableStateFlow(false)
        val backend = FakeCastSessionBackend()
        val cast = CastSessionCoordinator(
            context = context,
            urlValidator = validatorAllowingPublic(),
            playServicesChecker = PlayServicesAvailabilityChecker { true },
            backendFactory = { backend },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        cast.initializeIfAvailable()
        backend.emitSnapshot(CastBackendSnapshot(isCastAvailable = true, isConnected = true, deviceName = "Receiver"))

        val musicUrl = "https://stream.example.com/paused.mp3"
        sessionMutableFlow<ConnectionState>(session, "_state").value = ConnectionState.CONNECTED
        sessionMutableFlow<ParcelInfo?>(session, "_parcel").value = ParcelInfo(
            localId = 9,
            name = "Secret Jazz Club",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 10,
            musicUrl = musicUrl,
            mediaUrl = "",
        )
        sessionMutableFlow<RegionInfo?>(session, "_region").value = RegionInfo(
            name = "Hidden Isle",
            access = 0,
            handle = 3L,
        )

        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = MutableStateFlow(AudioSettings(masterMuted = false, musicOn = true, musicVolume = 0.8f)),
            hideLocation = hideLocation,
            castCoordinator = cast,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        try {
            runCurrent()
            assertEquals(1, backend.playerHandle.loadedItems.size)
            assertEquals("Secret Jazz Club", cast.routeState.value.activeMediaTitle)
            assertTrue(cast.routeState.value.isRemotePlaying)

            player.pauseFromMediaControls()
            runCurrent()
            assertFalse(cast.routeState.value.isRemotePlaying)
            assertEquals("Secret Jazz Club", cast.routeState.value.activeMediaTitle)
            val stopsBeforePrivacyToggle = backend.playerHandle.stopCalls

            // Enabling hideLocation while paused clears leaked receiver metadata without resuming playback.
            hideLocation.value = true
            runCurrent()
            assertTrue(backend.playerHandle.stopCalls > stopsBeforePrivacyToggle)
            assertEquals(1, backend.playerHandle.loadedItems.size)
            assertFalse(cast.routeState.value.isRemotePlaying)
            assertEquals(CastMediaSource.NONE, cast.routeState.value.activeSource)
            assertNull(cast.routeState.value.activeMediaUrl)
            assertNull(cast.routeState.value.activeMediaTitle)
            assertNull(cast.routeState.value.activeMediaSubtitle)

            // Resuming playback re-dispatches with redacted metadata.
            player.playFromMediaControls()
            runCurrent()
            val fallbackTitle = player.resolveFallbackTitle()
            assertEquals(2, backend.playerHandle.loadedItems.size)
            assertTrue(cast.routeState.value.isRemotePlaying)
            assertEquals(fallbackTitle, cast.routeState.value.activeMediaTitle)
            assertNull(cast.routeState.value.activeMediaSubtitle)
        } finally {
            player.release()
            scope.cancel()
            cast.release()
        }
    }
}
