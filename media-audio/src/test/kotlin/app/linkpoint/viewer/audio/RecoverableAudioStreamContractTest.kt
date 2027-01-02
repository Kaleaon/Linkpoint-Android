package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.media.CastSessionCoordinator
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.media.PlayServicesAvailabilityChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.UnknownServiceException

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class RecoverableAudioStreamContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        val activeMediaTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestRingtoneFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonRingtoneFocus(token: Long) = Unit
        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            val _ = activeMediaTokens.put(token, onFocusChange)
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            val _ = activeMediaTokens.remove(token)
        }
    }

    private fun testMediaPlayerFactory(): MediaPlayerFactory = MediaPlayerFactory(
        deviceTierProvider = { DeviceTier.STANDARD },
        memoryBudgetProvider = {
            MemoryBudgetProfile.forDevice(512L * 1024L * 1024L, 6L * 1024L * 1024L * 1024L)
        },
        registry = ActiveExoPlayerRegistry(),
    )

    private fun httpResponseClient(code: Int, contentType: String = "audio/mpeg"): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("HTTP $code")
                .body("".toResponseBody(contentType.toMediaType()))
                .build()
        }
        .build()

    private fun throwingClient(exceptionFactory: () -> IOException): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { throw exceptionFactory() }
        .build()

    private fun playbackException(
        errorCode: Int = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        cause: Throwable? = IOException("Connection reset"),
    ): PlaybackException = PlaybackException("Simulated playback failure", cause, errorCode)

    private fun httpPlaybackException(url: String, responseCode: Int): PlaybackException {
        val httpError = HttpDataSource.InvalidResponseCodeException(
            responseCode,
            "HTTP $responseCode",
            null,
            emptyMap(),
            DataSpec(url.toUri()),
            ByteArray(0),
        )
        return playbackException(
            errorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            cause = httpError,
        )
    }

    private data class ParcelHarness(
        val player: ParcelAudioPlayer,
        val settings: MutableStateFlow<AudioSettings>,
        val appInForeground: MutableStateFlow<Boolean>,
        val mainScheduler: TestCoroutineScheduler,
        val scope: CoroutineScope,
        val castCoordinator: CastSessionCoordinator? = null,
    ) {
        fun drainMain() {
            mainScheduler.runCurrent()
        }

        fun close() {
            player.release()
            castCoordinator?.release()
            scope.cancel()
        }
    }

    private fun createParcelHarness(
        customMusicUrl: String = "https://radio.example/live.mp3",
        withCastCoordinator: Boolean = false,
        muteWhenMinimized: Boolean = false,
        initialForeground: Boolean = true,
    ): ParcelHarness {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = customMusicUrl
        val mainScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val coordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val castCoordinator = if (withCastCoordinator) {
            CastSessionCoordinator(
                context = context,
                audioFocusCoordinator = coordinator,
                playServicesChecker = PlayServicesAvailabilityChecker { false },
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            )
        } else {
            null
        }
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                musicOn = true,
                musicVolume = 0.8f,
                mediaOn = true,
                mediaVolume = 0.6f,
                muteWhenMinimized = muteWhenMinimized,
            ),
        )
        val appInForeground = MutableStateFlow(initialForeground)
        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = settings,
            audioFocusCoordinator = coordinator,
            mediaPlayerFactory = testMediaPlayerFactory(),
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher,
            castCoordinator = castCoordinator,
            appInForeground = appInForeground,
        )
        return ParcelHarness(
            player = player,
            settings = settings,
            appInForeground = appInForeground,
            mainScheduler = mainScheduler,
            scope = scope,
            castCoordinator = castCoordinator,
        )
    }

    @Test
    fun streamPlayerTransientErrorExhaustionRemainsRecoverable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mainScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        var lastStatus = StreamStatus.IDLE
        try {
            val stream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            ) { status, _, _ ->
                lastStatus = status
            }
            val url = "https://radio.example/live.mp3"
            stream.update(url = url, play = true, loop = true, volume = 0.8f)
            assertEquals(StreamStatus.PREPARING, lastStatus)

            // Exhaust all 3 transient retry attempts (1.5s + 3.0s + 4.5s) then hit final error.
            repeat(3) {
                stream.handlePlayerError(url, playbackException())
                assertEquals(StreamStatus.PREPARING, lastStatus)
                assertTrue(stream.canReconnect)
                assertTrue(stream.isRecoverable)
            }
            stream.handlePlayerError(url, playbackException())

            assertEquals(StreamStatus.ERROR, lastStatus)
            assertTrue("Transient error exhaustion must preserve canReconnect", stream.canReconnect)
            assertTrue("Transient error exhaustion must remain recoverable", stream.isRecoverable)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun streamPlayerPermanentPlayerErrorsAreNotRecoverable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mainScheduler = TestCoroutineScheduler()
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val url = "https://radio.example/live.mp3"
        try {
            for (httpCode in listOf(403, 404, 410)) {
                var lastStatus = StreamStatus.IDLE
                val stream = StreamPlayer(
                    context = context,
                    scope = scope,
                    mediaPlayerFactory = testMediaPlayerFactory(),
                    ioDispatcher = ioDispatcher,
                    mainDispatcher = mainDispatcher,
                ) { status, _, _ ->
                    lastStatus = status
                }
                stream.update(url = url, play = true, loop = true, volume = 0.8f)
                stream.handlePlayerError(url, httpPlaybackException(url, httpCode))

                assertEquals("HTTP $httpCode should enter ERROR", StreamStatus.ERROR, lastStatus)
                assertFalse("HTTP $httpCode must clear canReconnect", stream.canReconnect)
                assertFalse("HTTP $httpCode must not be recoverable", stream.isRecoverable)
            }

            var cleartextStatus = StreamStatus.IDLE
            val cleartextStream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            ) { status, _, _ ->
                cleartextStatus = status
            }
            val httpUrl = "http://radio.example/live.mp3"
            cleartextStream.update(url = httpUrl, play = true, loop = true, volume = 0.8f)
            cleartextStream.handlePlayerError(
                httpUrl,
                playbackException(
                    cause = UnknownServiceException("CLEARTEXT communication to radio.example not permitted by network security policy"),
                ),
            )
            assertEquals(StreamStatus.ERROR, cleartextStatus)
            assertFalse("Cleartext policy rejection must clear canReconnect", cleartextStream.canReconnect)
            assertFalse("Cleartext policy rejection must not be recoverable", cleartextStream.isRecoverable)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun streamPlayerUnsupportedNonPublicAndProbePermanentErrorsAreNotRecoverableWhileHttp503IsRecoverable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            // 1. Unsupported URL scheme.
            var unsupportedStatus = StreamStatus.IDLE
            val unsupportedStream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
            ) { status, _, _ -> unsupportedStatus = status }
            unsupportedStream.update(url = "ftp://radio.example/live.mp3", play = true, loop = true, volume = 0.8f)
            assertEquals(StreamStatus.ERROR, unsupportedStatus)
            assertFalse(unsupportedStream.canReconnect)
            assertFalse(unsupportedStream.isRecoverable)

            // 2. Non-public / invalid host from domain filter.
            var nonPublicStatus = StreamStatus.IDLE
            val nonPublicStream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                domainFilterEvaluator = { MediaDomainEvaluation.INVALID_HOST },
            ) { status, _, _ -> nonPublicStatus = status }
            nonPublicStream.update(url = "https://radio.example/live.mp3", play = true, loop = true, volume = 0.8f)
            assertEquals(StreamStatus.ERROR, nonPublicStatus)
            assertFalse(nonPublicStream.canReconnect)
            assertFalse(nonPublicStream.isRecoverable)

            // 3. Probe HTTP 403 / 404 / 410 -> permanent failure.
            for (code in listOf(403, 404, 410)) {
                var probeStatus = StreamStatus.IDLE
                val probeStream = StreamPlayer(
                    context = context,
                    scope = scope,
                    mediaPlayerFactory = testMediaPlayerFactory(),
                    ioDispatcher = dispatcher,
                    mainDispatcher = dispatcher,
                    okHttpOverride = httpResponseClient(code),
                ) { status, _, _ -> probeStatus = status }
                probeStream.update(url = "https://radio.example/live.mp3", play = true, loop = true, volume = 0.8f)
                scheduler.runCurrent()
                assertEquals("Probe HTTP $code should enter ERROR", StreamStatus.ERROR, probeStatus)
                assertFalse("Probe HTTP $code must clear canReconnect", probeStream.canReconnect)
                assertFalse("Probe HTTP $code must not be recoverable", probeStream.isRecoverable)
            }

            // 4. Probe cleartext policy rejection -> permanent failure.
            var probeCleartextStatus = StreamStatus.IDLE
            val probeCleartextStream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                okHttpOverride = throwingClient {
                    UnknownServiceException("CLEARTEXT communication to radio.example not permitted by network security policy")
                },
            ) { status, _, _ -> probeCleartextStatus = status }
            probeCleartextStream.update(url = "http://radio.example/live.mp3", play = true, loop = true, volume = 0.8f)
            scheduler.runCurrent()
            assertEquals(StreamStatus.ERROR, probeCleartextStatus)
            assertFalse(probeCleartextStream.canReconnect)
            assertFalse(probeCleartextStream.isRecoverable)

            // 5. Probe transient HTTP 503 -> ERROR, but still recoverable.
            var transientProbeStatus = StreamStatus.IDLE
            val transientProbeStream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                okHttpOverride = httpResponseClient(503),
            ) { status, _, _ -> transientProbeStatus = status }
            transientProbeStream.update(url = "https://radio.example/live.mp3", play = true, loop = true, volume = 0.8f)
            scheduler.runCurrent()
            assertEquals(StreamStatus.ERROR, transientProbeStatus)
            assertTrue("Transient HTTP 503 should remain canReconnect", transientProbeStream.canReconnect)
            assertTrue("Transient HTTP 503 should remain recoverable", transientProbeStream.isRecoverable)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun parcelAudioPlayerHasRecoverableStreamAfterTransientErrorExhaustionAndReconnects() {
        val harness = createParcelHarness(customMusicUrl = "https://radio.example/live.mp3")
        try {
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.hasRecoverableStream())

            val url = "https://radio.example/live.mp3"
            repeat(4) {
                harness.player.music.handlePlayerError(url, playbackException())
            }
            harness.drainMain()

            assertEquals(StreamStatus.ERROR, harness.player.state.value.music)
            assertFalse(
                "isAnyStreamActive must stay false during StreamStatus.ERROR",
                harness.player.state.value.isAnyStreamActive,
            )
            assertTrue(
                "hasRecoverableStream() must be true after transient retry exhaustion",
                harness.player.hasRecoverableStream(),
            )

            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.hasRecoverableStream())
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioPlayerHasRecoverableStreamReturnsFalseForPermanentErrors() {
        val harness = createParcelHarness(customMusicUrl = "https://radio.example/live.mp3")
        try {
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            harness.player.music.handlePlayerError(
                "https://radio.example/live.mp3",
                httpPlaybackException("https://radio.example/live.mp3", 404),
            )
            harness.drainMain()

            assertEquals(StreamStatus.ERROR, harness.player.state.value.music)
            assertFalse(harness.player.hasRecoverableStream())

            // reconnectActiveStreams() must not restart a permanently errored stream.
            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(StreamStatus.ERROR, harness.player.state.value.music)
            assertFalse(harness.player.hasRecoverableStream())
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioPlayerHasRecoverableStreamRespectsPauseStopMuteBackgroundMuteAndCast() {
        val harness = createParcelHarness(
            customMusicUrl = "https://radio.example/live.mp3",
            withCastCoordinator = true,
            muteWhenMinimized = true,
            initialForeground = true,
        )
        try {
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            // 1. User pause.
            harness.player.pauseFromMediaControls()
            harness.drainMain()
            assertFalse("Paused stream must not be recoverable", harness.player.hasRecoverableStream())

            harness.player.playFromMediaControls()
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            // 2. Master mute.
            harness.settings.value = harness.settings.value.copy(masterMuted = true)
            harness.drainMain()
            assertFalse("Master-muted stream must not be recoverable", harness.player.hasRecoverableStream())

            harness.settings.value = harness.settings.value.copy(masterMuted = false)
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            // 3. Background mute.
            harness.appInForeground.value = false
            harness.drainMain()
            assertFalse("Background-muted stream must not be recoverable", harness.player.hasRecoverableStream())

            harness.appInForeground.value = true
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            // 4. Active Cast session.
            val castCoordinator = requireNotNull(harness.castCoordinator)
            castCoordinator.setRouteStateForTesting(
                CastRouteState(
                    isPlayServicesAvailable = true,
                    isCastAvailable = true,
                    isConnected = true,
                    deviceName = "Living Room Speaker",
                    activeSource = CastMediaSource.PARCEL_MUSIC,
                ),
            )
            harness.drainMain()
            assertFalse("Cast-routed stream must not be recoverable locally", harness.player.hasRecoverableStream())

            castCoordinator.setRouteStateForTesting(CastRouteState())
            harness.drainMain()
            assertTrue(harness.player.hasRecoverableStream())

            // 5. Explicit stop.
            harness.player.stopFromMediaControls()
            harness.drainMain()
            assertFalse("Stopped stream must not be recoverable", harness.player.hasRecoverableStream())
        } finally {
            harness.close()
        }
    }
}
