package app.linkpoint.viewer.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CastSessionCoordinatorTest {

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
        for (disconnect in listOf(false, true)) {
            val backend = FakeCastSessionBackend()
            lateinit var coordinator: CastSessionCoordinator
            val connected = CastBackendSnapshot(
                isCastAvailable = true,
                isConnected = true,
                deviceName = "First receiver",
            )
            var invalidateDuringValidation = true
            val validator = PreCastUrlValidator(
                okHttpClientOverride = OkHttpClient.Builder().addInterceptor { chain ->
                    if (invalidateDuringValidation) {
                        invalidateDuringValidation = false
                        if (disconnect) {
                            coordinator.disconnect()
                            backend.emitSnapshot(connected.copy(deviceName = "Replacement receiver"))
                        } else {
                            coordinator.stopRemote()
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
            coordinator.release()
        }
    }
}
