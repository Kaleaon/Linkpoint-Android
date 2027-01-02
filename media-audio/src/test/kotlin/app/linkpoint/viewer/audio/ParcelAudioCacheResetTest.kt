package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class ParcelAudioCacheResetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var voiceRequestCount: Int = 0
        var voiceAbandonCount: Int = 0
        var ringtoneRequestCount: Int = 0
        var ringtoneAbandonCount: Int = 0
        var mediaRequestCount: Int = 0
        var mediaAbandonCount: Int = 0
        var nextMediaResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextVoiceResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        var nextRingtoneResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val activeMediaTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeVoiceTokens = LinkedHashMap<Long, (Int) -> Unit>()
        val activeRingtoneTokens = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            voiceRequestCount++
            if (nextVoiceResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeVoiceTokens.put(token, onFocusChange)
            }
            return nextVoiceResult
        }

        override fun abandonVoiceFocus(token: Long) {
            if (activeVoiceTokens.remove(token) != null) {
                voiceAbandonCount++
            }
        }

        override fun requestRingtoneFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            ringtoneRequestCount++
            if (nextRingtoneResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeRingtoneTokens.put(token, onFocusChange)
            }
            return nextRingtoneResult
        }

        override fun abandonRingtoneFocus(token: Long) {
            if (activeRingtoneTokens.remove(token) != null) {
                ringtoneAbandonCount++
            }
        }

        override fun requestMediaFocus(
            token: Long,
            onFocusChange: (Int) -> Unit,
        ): Int {
            mediaRequestCount++
            if (nextMediaResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeMediaTokens.put(token, onFocusChange)
            }
            return nextMediaResult
        }

        override fun abandonMediaFocus(token: Long) {
            if (activeMediaTokens.remove(token) != null) {
                mediaAbandonCount++
            }
        }
    }

    private fun testMediaPlayerFactory(): MediaPlayerFactory = MediaPlayerFactory(
        deviceTierProvider = { DeviceTier.STANDARD },
        memoryBudgetProvider = {
            MemoryBudgetProfile.forDevice(512L * 1024L * 1024L, 6L * 1024L * 1024L * 1024L)
        },
        registry = ActiveExoPlayerRegistry(),
    )

    private data class ParcelHarness(
        val player: ParcelAudioPlayer,
        val coordinator: AppAudioFocusCoordinator,
        val bridge: FakeFocusBridge,
        val settings: MutableStateFlow<AudioSettings>,
        val mainScheduler: TestCoroutineScheduler,
        val scope: CoroutineScope,
        val session: ViewerSession,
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
        musicVolume: Float = 0.8f,
        mediaVolume: Float = 0.6f,
        customMusicUrl: String = "https://radio.example/live.mp3",
        withCastCoordinator: Boolean = false,
    ): ParcelHarness {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = customMusicUrl
        val mainScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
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
                musicVolume = musicVolume,
                mediaOn = true,
                mediaVolume = mediaVolume,
            ),
        )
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
        )
        return ParcelHarness(
            player = player,
            coordinator = coordinator,
            bridge = bridge,
            settings = settings,
            mainScheduler = mainScheduler,
            scope = scope,
            session = session,
            castCoordinator = castCoordinator,
        )
    }

    @Test
    fun streamPlayerReleaseForCacheResetPreservesUrlAndAllowsReconnect() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val mainDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val statuses = mutableListOf<StreamStatus>()
        try {
            val stream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            ) { status, _, _ ->
                val _ = statuses.add(status)
            }

            stream.update(
                url = "https://radio.example/stream.mp3",
                play = true,
                loop = true,
                volume = 0.75f,
            )
            assertTrue(stream.canReconnect)
            assertEquals(0.75f, stream.volume, 0.0001f)
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PREPARING), statuses)

            stream.releaseForCacheReset()
            assertTrue("releaseForCacheReset must keep canReconnect true", stream.canReconnect)
            assertEquals(0.75f, stream.volume, 0.0001f)
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PREPARING, StreamStatus.IDLE), statuses)

            stream.reconnect()
            assertEquals(
                listOf(StreamStatus.IDLE, StreamStatus.PREPARING, StreamStatus.IDLE, StreamStatus.PREPARING),
                statuses,
            )

            // Explicit release clears requestedUrl so reconnect is a no-op.
            stream.release()
            assertFalse("release must clear requestedUrl", stream.canReconnect)
            val statusCountAfterRelease = statuses.size
            stream.reconnect()
            assertEquals(statusCountAfterRelease, statuses.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun streamPlayerPausedStreamStaysStoppedAcrossCacheResetAndReconnect() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val mainDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val statuses = mutableListOf<StreamStatus>()
        try {
            val stream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            ) { status, _, _ ->
                val _ = statuses.add(status)
            }

            stream.update(
                url = "https://radio.example/stream.mp3",
                play = false,
                loop = true,
                volume = 0.5f,
            )
            assertFalse(stream.canReconnect)
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PAUSED), statuses)

            stream.releaseForCacheReset()
            assertFalse(stream.canReconnect)
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PAUSED, StreamStatus.IDLE), statuses)

            stream.reconnect()
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PAUSED, StreamStatus.IDLE), statuses)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun parcelAudioCacheResetRestoresFocusAndRestartsActiveStream() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)
            assertEquals(1, harness.bridge.mediaRequestCount)
            assertEquals(1, harness.bridge.activeMediaTokens.size)

            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)
            assertEquals(1, harness.bridge.mediaAbandonCount)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())

            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(2, harness.bridge.mediaRequestCount)
            assertEquals(1, harness.bridge.activeMediaTokens.size)
            assertEquals(0.8f, harness.player.music.volume, 0.0001f)
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioPausedStreamDoesNotAcquireFocusOrRestartOnReconnect() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            harness.drainMain()
            assertEquals(1, harness.bridge.mediaRequestCount)

            harness.player.pauseFromMediaControls()
            harness.drainMain()
            assertFalse(harness.player.music.canReconnect)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())

            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            val requestsBeforeReconnect = harness.bridge.mediaRequestCount

            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(requestsBeforeReconnect, harness.bridge.mediaRequestCount)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioSkipsReconnectWhenFocusIsPausedByExternalApp() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)

            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)

            // Simulate an external app holding exclusive audio focus so request is denied -> PAUSED.
            harness.bridge.nextMediaResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
            harness.player.reconnectActiveStreams()
            harness.drainMain()

            assertEquals(MediaFocusState.PAUSED, harness.coordinator.mediaFocusState.value)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioReconnectsAtDuckedVolumeWhenVoiceHoldsFocus() {
        val harness = createParcelHarness(musicVolume = 0.8f, mediaVolume = 0.6f)
        try {
            harness.drainMain()
            assertEquals(0.8f, harness.player.music.volume, 0.0001f)

            // Voice becomes active before cache reset, moving media focus to DUCKED.
            val voiceFocusResult = harness.coordinator.requestVoiceFocus(owner = Any()) { }
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, voiceFocusResult)
            harness.drainMain()
            assertEquals(MediaFocusState.DUCKED, harness.coordinator.mediaFocusState.value)

            // Release for cache reset: even though coordinator resets state while media is unwanted,
            // ParcelAudioPlayer must stay suspended until reconnectActiveStreams().
            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)

            // Reconnect while voice still holds focus -> restores DUCKED focus and applies ducked volume.
            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(MediaFocusState.DUCKED, harness.coordinator.mediaFocusState.value)
            assertEquals(
                0.8f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER,
                harness.player.music.volume,
                0.0001f,
            )
            assertEquals(
                0.6f * AppAudioFocusCoordinator.DUCK_VOLUME_MULTIPLIER,
                harness.player.media.volume,
                0.0001f,
            )
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioExplicitReleaseClearsUrlsSoFutureReconnectDoesNotRestart() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            harness.drainMain()
            assertTrue(harness.player.music.canReconnect)

            harness.player.release()
            harness.drainMain()
            assertFalse(harness.player.music.canReconnect)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            val requestsBeforeReconnect = harness.bridge.mediaRequestCount

            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(requestsBeforeReconnect, harness.bridge.mediaRequestCount)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertFalse(harness.player.state.value.mediaContinuityActive)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioMediaContinuitySurvivesTransientPauseAndClearsOnStopOrMute() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>
            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED

            harness.drainMain()
            assertTrue(harness.player.state.value.mediaContinuityActive)
            assertTrue(harness.player.state.value.isAnyStreamActive)

            // Transient user pause via media controls keeps mediaContinuityActive true while CONNECTED.
            harness.player.pauseFromMediaControls()
            harness.drainMain()
            assertTrue(
                "Transient media-control pause must retain mediaContinuityActive while connected",
                harness.player.state.value.mediaContinuityActive,
            )

            // Master mute clears mediaContinuityActive immediately so FGS demotes.
            harness.settings.value = harness.settings.value.copy(masterMuted = true)
            harness.drainMain()
            assertFalse(
                "Master mute must clear mediaContinuityActive",
                harness.player.state.value.mediaContinuityActive,
            )

            // Unmuting restores continuity; explicit stop clears it immediately.
            harness.settings.value = harness.settings.value.copy(masterMuted = false)
            harness.drainMain()
            assertTrue(harness.player.state.value.mediaContinuityActive)

            harness.player.stopFromMediaControls()
            assertFalse(
                "Explicit stop must clear mediaContinuityActive synchronously",
                harness.player.state.value.mediaContinuityActive,
            )
            harness.drainMain()
            assertFalse(harness.player.state.value.mediaContinuityActive)
            assertFalse(harness.player.state.value.isAnyStreamActive)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioRetainsMediaContinuityAcrossFullAutoReconnectAndClearsOnAbortOrSilentParcel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = ""
        val mainScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                musicOn = true,
                musicVolume = 0.8f,
                mediaOn = true,
                mediaVolume = 0.6f,
            ),
        )
        val autoReconnectActive = MutableStateFlow(false)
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
            autoReconnectActive = autoReconnectActive,
        )
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            val sessionParcelField = ViewerSession::class.java.getDeclaredField("_parcel").apply { isAccessible = true }
            val snapshotActiveField = ViewerSession::class.java.getDeclaredField("_reconnectSnapshotActive").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            @Suppress("UNCHECKED_CAST")
            val sessionParcel = sessionParcelField.get(session) as MutableStateFlow<app.linkpoint.core.model.ParcelInfo?>

            @Suppress("UNCHECKED_CAST")
            val snapshotActive = snapshotActiveField.get(session) as MutableStateFlow<Boolean>

            val parcelWithMusic = app.linkpoint.core.model.ParcelInfo(
                localId = 1,
                name = "Jazz Club",
                description = "",
                areaSqm = 512,
                ownerId = java.util.UUID.randomUUID(),
                maxPrims = 117,
                totalPrims = 10,
                musicUrl = "https://parcel.example/jazz.mp3",
                mediaUrl = "",
            )
            val silentParcel = parcelWithMusic.copy(localId = 2, name = "Quiet Park", musicUrl = "")

            // 1. Connected on a parcel with music -> continuity active.
            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            sessionParcel.value = parcelWithMusic
            mainScheduler.runCurrent()
            assertTrue(player.state.value.mediaContinuityActive)

            // 2. Involuntary teardown sets reconnectSnapshotActive BEFORE clearing parcel and setting DISCONNECTED.
            snapshotActive.value = true
            sessionParcel.value = null
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            mainScheduler.runCurrent()
            assertTrue(
                "mediaContinuityActive must stay true during DISCONNECTED while reconnectSnapshotActive is true",
                player.state.value.mediaContinuityActive,
            )

            // 3. AutoReconnectController starts and enters CONNECTING.
            autoReconnectActive.value = true
            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTING
            mainScheduler.runCurrent()
            assertTrue(
                "mediaContinuityActive must stay true during CONNECTING auto-reconnect",
                player.state.value.mediaContinuityActive,
            )

            // 4. Reconnect reaches CONNECTED and consumes snapshot before first ParcelProperties arrives.
            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            snapshotActive.value = false
            autoReconnectActive.value = false
            mainScheduler.runCurrent()
            assertTrue(
                "mediaContinuityActive must stay latched in CONNECTED until first ParcelProperties arrives",
                player.state.value.mediaContinuityActive,
            )

            // 5. First ParcelProperties arrives with no music -> continuity cleanly clears.
            sessionParcel.value = silentParcel
            mainScheduler.runCurrent()
            assertFalse(
                "mediaContinuityActive must clear once reconnected parcel has no active audio",
                player.state.value.mediaContinuityActive,
            )

            // 6. Start music again, enter auto-reconnect, then call clearReconnectMediaContinuity() -> drops immediately.
            sessionParcel.value = parcelWithMusic
            mainScheduler.runCurrent()
            assertTrue(player.state.value.mediaContinuityActive)

            snapshotActive.value = true
            autoReconnectActive.value = true
            sessionParcel.value = null
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            mainScheduler.runCurrent()
            assertTrue(player.state.value.mediaContinuityActive)

            player.clearReconnectMediaContinuity()
            assertFalse(
                "clearReconnectMediaContinuity must drop mediaContinuityActive immediately without waiting for another emission",
                player.state.value.mediaContinuityActive,
            )
            snapshotActive.value = false
            autoReconnectActive.value = false
            mainScheduler.runCurrent()
            assertFalse(player.state.value.mediaContinuityActive)
        } finally {
            player.release()
            scope.cancel()
        }
    }

    @Test
    fun streamPlayerSuspendForRemoteCastClearsCanReconnectAndBlocksReconnectUntilResumed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val mainDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val statuses = mutableListOf<StreamStatus>()
        try {
            val stream = StreamPlayer(
                context = context,
                scope = scope,
                mediaPlayerFactory = testMediaPlayerFactory(),
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
            ) { status, _, _ ->
                val _ = statuses.add(status)
            }

            stream.update(
                url = "https://radio.example/stream.mp3",
                play = true,
                loop = true,
                volume = 0.75f,
            )
            assertTrue(stream.canReconnect)
            assertEquals(listOf(StreamStatus.IDLE, StreamStatus.PREPARING), statuses)

            stream.suspendForRemoteCast()
            assertFalse("suspendForRemoteCast must clear canReconnect", stream.canReconnect)

            // Reconnect must be a no-op while suspended for remote Cast.
            val statusCountAfterSuspend = statuses.size
            stream.reconnect()
            assertEquals(statusCountAfterSuspend, statuses.size)
            assertFalse(stream.canReconnect)

            // Calling update(play = true) with the same URL (as apply() does when Cast disconnects)
            // restores wantPlaying and resumes local resolution without re-clearing requestedUrl.
            stream.update(
                url = "https://radio.example/stream.mp3",
                play = true,
                loop = true,
                volume = 0.75f,
            )
            assertTrue(stream.canReconnect)
            assertEquals(
                listOf(StreamStatus.IDLE, StreamStatus.PREPARING, StreamStatus.PREPARING),
                statuses,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun parcelAudioReconnectsDoNotRestartLocalStreamsOrAcquireFocusDuringActiveCast() {
        val harness = createParcelHarness(musicVolume = 0.8f, mediaVolume = 0.6f, withCastCoordinator = true)
        try {
            val castCoordinator = requireNotNull(harness.castCoordinator)
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            val parcelMediaField = ViewerSession::class.java.getDeclaredField("_parcelMedia").apply { isAccessible = true }
            val mediaPlaybackField = ViewerSession::class.java.getDeclaredField("_mediaPlayback").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            @Suppress("UNCHECKED_CAST")
            val parcelMedia = parcelMediaField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ParcelMedia?>

            @Suppress("UNCHECKED_CAST")
            val mediaPlayback = mediaPlaybackField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.MediaPlayback>

            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            parcelMedia.value = app.linkpoint.core.model.ParcelMedia(
                url = "https://media.example/audio.mp3",
                mediaId = null,
                autoScale = false,
                type = "audio/mpeg",
                description = "Parcel Audio",
                width = 0,
                height = 0,
                loop = true,
            )
            mediaPlayback.value = app.linkpoint.core.model.MediaPlayback(
                state = app.linkpoint.core.model.MediaState.PLAYING,
                loop = true,
            )

            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.mediaStatus)
            assertTrue(harness.player.music.canReconnect)
            assertTrue(harness.player.media.canReconnect)
            assertEquals(1, harness.bridge.mediaRequestCount)
            assertEquals(1, harness.bridge.activeMediaTokens.size)

            // Connect Google Cast: local streams suspend and local OS media focus is abandoned.
            castCoordinator.setRouteStateForTesting(
                CastRouteState(
                    isPlayServicesAvailable = true,
                    isCastAvailable = true,
                    isConnected = true,
                    deviceName = "Living Room TV",
                    activeSource = CastMediaSource.PARCEL_VIDEO,
                ),
            )
            harness.drainMain()
            assertFalse(harness.player.music.canReconnect)
            assertFalse(harness.player.media.canReconnect)
            assertEquals(1, harness.bridge.mediaAbandonCount)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())

            // Reset local streams to IDLE so any unintended restart is immediately observable.
            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.mediaStatus)

            val requestsBeforeReconnects = harness.bridge.mediaRequestCount
            var reconnectHookCount = 0
            harness.player.onCacheResetReconnectForTesting = { reconnectHookCount++ }

            // Background reconnects (Doze exit, network handover, cache reset) must not restart local playback.
            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(1, reconnectHookCount)
            assertEquals(requestsBeforeReconnects, harness.bridge.mediaRequestCount)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.mediaStatus)
            assertFalse(harness.player.music.canReconnect)
            assertFalse(harness.player.media.canReconnect)

            // Manual retries must also stay silent locally while Cast is connected.
            harness.player.reconnectMusic()
            harness.player.reloadMedia()
            harness.drainMain()
            assertEquals(requestsBeforeReconnects, harness.bridge.mediaRequestCount)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.mediaStatus)
            assertFalse(harness.player.music.canReconnect)
            assertFalse(harness.player.media.canReconnect)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioResumesLocalPlaybackWhenCastDisconnectsAfterCacheReset() {
        val harness = createParcelHarness(musicVolume = 0.8f, withCastCoordinator = true)
        try {
            val castCoordinator = requireNotNull(harness.castCoordinator)
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)
            assertEquals(1, harness.bridge.mediaRequestCount)
            assertEquals(1, harness.bridge.activeMediaTokens.size)

            // Connect Cast -> suspends local music and abandons local OS focus.
            castCoordinator.setRouteStateForTesting(
                CastRouteState(
                    isPlayServicesAvailable = true,
                    isCastAvailable = true,
                    isConnected = true,
                    deviceName = "Living Room TV",
                    activeSource = CastMediaSource.PARCEL_VIDEO,
                ),
            )
            harness.drainMain()
            assertFalse(harness.player.music.canReconnect)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())

            // Cache reset completes during Cast: clears suspendedForCacheReset without starting local playback.
            harness.player.releaseActivePlayersForCacheReset()
            harness.drainMain()
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)

            val requestsBeforeReconnect = harness.bridge.mediaRequestCount
            harness.player.reconnectActiveStreams()
            harness.drainMain()
            assertEquals(requestsBeforeReconnect, harness.bridge.mediaRequestCount)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertTrue(harness.bridge.activeMediaTokens.isEmpty())

            // Disconnect Cast -> apply() is not blocked by suspendedForCacheReset and resumes local playback.
            castCoordinator.setRouteStateForTesting(
                CastRouteState(
                    isPlayServicesAvailable = true,
                    isCastAvailable = true,
                    isConnected = false,
                ),
            )
            harness.drainMain()
            assertEquals(StreamStatus.PREPARING, harness.player.state.value.music)
            assertTrue(harness.player.music.canReconnect)
            assertEquals(requestsBeforeReconnect + 1, harness.bridge.mediaRequestCount)
            assertEquals(1, harness.bridge.activeMediaTokens.size)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioPausedCustomStreamClearsContinuityOnOfflinePauseAndLogoutWhilePreservingUrl() {
        val customUrl = "https://radio.example/offline-logout.mp3"
        val harness = createParcelHarness(musicVolume = 0.8f, customMusicUrl = customUrl)
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            // 1. Offline (DISCONNECTED) custom radio playing -> mediaContinuityActive is true.
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // Pausing while already DISCONNECTED with no auto-reconnect drops mediaContinuityActive.
            harness.player.pauseFromMediaControls()
            harness.drainMain()
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertFalse(
                "Pausing an offline custom radio stream while DISCONNECTED must drop mediaContinuityActive",
                harness.player.state.value.mediaContinuityActive,
            )

            // 2. Resume while CONNECTED, then pause -> transient pause retains continuity in-world.
            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            harness.player.playFromMediaControls()
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            harness.player.pauseFromMediaControls()
            harness.drainMain()
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // 3. Logout sequence: clearReconnectMediaContinuity + stopInactivePlaybackForLogout + LOGGING_OUT -> DISCONNECTED.
            harness.player.clearReconnectMediaContinuity()
            assertFalse(
                "clearReconnectMediaContinuity must drop mediaContinuityActive when paused",
                harness.player.state.value.mediaContinuityActive,
            )
            harness.player.stopInactivePlaybackForLogout()
            sessionState.value = app.linkpoint.core.model.ConnectionState.LOGGING_OUT
            harness.drainMain()
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            harness.drainMain()

            assertFalse(harness.player.state.value.mediaContinuityActive)
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertEquals(StreamStatus.IDLE, harness.player.state.value.music)
            assertEquals(
                "stopInactivePlaybackForLogout must preserve the saved custom radio URL",
                customUrl,
                harness.player.state.value.customMusicUrl,
            )
            assertTrue(harness.player.activeMediaSession == null)
        } finally {
            harness.close()
        }
    }

    @Test
    fun parcelAudioPausedCustomStreamRetainsContinuityDuringAutoReconnectAndClearsOnTerminalDisconnect() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = "https://radio.example/reconnect-paused.mp3"
        val mainScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(TestCoroutineScheduler())
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val bridge = FakeFocusBridge()
        val coordinator = AppAudioFocusCoordinator(bridge)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = false,
                masterVolume = 1.0f,
                musicOn = true,
                musicVolume = 0.8f,
                mediaOn = true,
                mediaVolume = 0.6f,
            ),
        )
        val autoReconnectActive = MutableStateFlow(false)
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
            autoReconnectActive = autoReconnectActive,
        )
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            val snapshotActiveField = ViewerSession::class.java.getDeclaredField("_reconnectSnapshotActive").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            @Suppress("UNCHECKED_CAST")
            val snapshotActive = snapshotActiveField.get(session) as MutableStateFlow<Boolean>

            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            mainScheduler.runCurrent()
            assertTrue(player.state.value.mediaContinuityActive)

            player.pauseFromMediaControls()
            mainScheduler.runCurrent()
            assertFalse(player.state.value.isAnyStreamActive)
            assertTrue(player.state.value.mediaContinuityActive)

            // Involuntary disconnect with auto-reconnect active retains paused continuity.
            snapshotActive.value = true
            autoReconnectActive.value = true
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            mainScheduler.runCurrent()
            assertTrue(
                "Paused custom stream must retain mediaContinuityActive while auto-reconnecting",
                player.state.value.mediaContinuityActive,
            )

            // Terminal disconnect drops reconnect continuity and clears paused mediaContinuityActive.
            player.clearReconnectMediaContinuity()
            assertFalse(
                "Terminal disconnect must drop paused mediaContinuityActive immediately",
                player.state.value.mediaContinuityActive,
            )
            snapshotActive.value = false
            autoReconnectActive.value = false
            mainScheduler.runCurrent()
            assertFalse(player.state.value.mediaContinuityActive)
        } finally {
            player.release()
            scope.cancel()
        }
    }

    @Test
    fun parcelAudioStopInactivePlaybackForLogoutPreservesActiveOfflineCustomStream() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // Active stream must survive stopInactivePlaybackForLogout and DISCONNECTED transition.
            harness.player.clearReconnectMediaContinuity()
            harness.player.stopInactivePlaybackForLogout()
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            harness.drainMain()

            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)
        } finally {
            harness.close()
        }
    }

    @Test
    fun offlineCustomRadioPermanentFocusLossAndNoisyDisconnectClearContinuityWhileTransientLossRetainsIt() {
        val harness = createParcelHarness(musicVolume = 0.8f)
        try {
            // Starts DISCONNECTED with offline custom radio playing.
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)
            assertFalse(harness.coordinator.mediaFocusLostPermanently.value)

            // Transient focus loss pauses output but retains mediaContinuityActive.
            val token1 = harness.bridge.activeMediaTokens.keys.single()
            harness.bridge.activeMediaTokens.getValue(token1).invoke(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            harness.drainMain()
            assertFalse(harness.coordinator.mediaFocusLostPermanently.value)
            assertTrue(
                "Transient AUDIOFOCUS_LOSS_TRANSIENT must retain mediaContinuityActive in offline radio mode",
                harness.player.state.value.mediaContinuityActive,
            )

            // Focus gain resumes offline radio cleanly.
            harness.bridge.activeMediaTokens.getValue(token1).invoke(AudioManager.AUDIOFOCUS_GAIN)
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // Noisy disconnect (headphones unplugged) sets permanent loss and clears mediaContinuityActive.
            harness.coordinator.onMediaAudioBecomingNoisy()
            harness.drainMain()
            assertTrue(harness.coordinator.mediaFocusLostPermanently.value)
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertFalse(
                "Noisy disconnect in offline radio mode must clear mediaContinuityActive",
                harness.player.state.value.mediaContinuityActive,
            )

            // Explicit user Play resets permanent loss, re-acquires focus, and restores continuity.
            val requestsBeforePlay = harness.bridge.mediaRequestCount
            harness.player.playFromMediaControls()
            harness.drainMain()
            assertFalse(harness.coordinator.mediaFocusLostPermanently.value)
            assertEquals(requestsBeforePlay + 1, harness.bridge.mediaRequestCount)
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // External permanent AUDIOFOCUS_LOSS sets permanent loss and clears mediaContinuityActive.
            val token2 = harness.bridge.activeMediaTokens.keys.single()
            harness.bridge.activeMediaTokens.getValue(token2).invoke(AudioManager.AUDIOFOCUS_LOSS)
            harness.drainMain()
            assertTrue(harness.coordinator.mediaFocusLostPermanently.value)
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertFalse(
                "External AUDIOFOCUS_LOSS in offline radio mode must clear mediaContinuityActive",
                harness.player.state.value.mediaContinuityActive,
            )

            // Explicit reconnect restores playback and continuity.
            val requestsBeforeReconnect = harness.bridge.mediaRequestCount
            harness.player.reconnectMusic()
            harness.drainMain()
            assertFalse(harness.coordinator.mediaFocusLostPermanently.value)
            assertEquals(requestsBeforeReconnect + 1, harness.bridge.mediaRequestCount)
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)
        } finally {
            harness.close()
        }
    }

    @Test
    fun connectedPermanentFocusLossDoesNotStealFocusOnParcelChangeAndClearsOnDisconnect() {
        val harness = createParcelHarness(musicVolume = 0.8f, customMusicUrl = "")
        try {
            val sessionStateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            val sessionParcelField = ViewerSession::class.java.getDeclaredField("_parcel").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val sessionState = sessionStateField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ConnectionState>

            @Suppress("UNCHECKED_CAST")
            val sessionParcel = sessionParcelField.get(harness.session) as MutableStateFlow<app.linkpoint.core.model.ParcelInfo?>

            val parcelA = app.linkpoint.core.model.ParcelInfo(
                localId = 10,
                name = "Club Alpha",
                description = "",
                areaSqm = 512,
                ownerId = java.util.UUID.randomUUID(),
                maxPrims = 117,
                totalPrims = 10,
                musicUrl = "https://parcel.example/alpha.mp3",
                mediaUrl = "",
            )
            val parcelB = parcelA.copy(
                localId = 11,
                name = "Club Beta",
                musicUrl = "https://parcel.example/beta.mp3",
            )

            sessionState.value = app.linkpoint.core.model.ConnectionState.CONNECTED
            sessionParcel.value = parcelA
            harness.drainMain()
            assertTrue(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // External permanent focus loss while connected pauses audio but retains continuity.
            val token = harness.bridge.activeMediaTokens.keys.single()
            harness.bridge.activeMediaTokens.getValue(token).invoke(AudioManager.AUDIOFOCUS_LOSS)
            harness.drainMain()
            assertTrue(harness.coordinator.mediaFocusLostPermanently.value)
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // Teleporting to another parcel with a new music URL must NOT steal audio focus back.
            val requestsBeforeTeleport = harness.bridge.mediaRequestCount
            sessionParcel.value = parcelB
            harness.drainMain()
            assertEquals(
                "Parcel music URL change during permanent focus loss must not request audio focus",
                requestsBeforeTeleport,
                harness.bridge.mediaRequestCount,
            )
            assertTrue(harness.coordinator.mediaFocusLostPermanently.value)
            assertEquals(MediaFocusState.PAUSED, harness.coordinator.mediaFocusState.value)
            assertFalse(harness.player.state.value.isAnyStreamActive)
            assertTrue(harness.player.state.value.mediaContinuityActive)

            // Disconnecting clears continuity immediately.
            harness.player.clearReconnectMediaContinuity()
            assertFalse(
                "clearReconnectMediaContinuity must clear mediaContinuityActive while permanently focus-lost",
                harness.player.state.value.mediaContinuityActive,
            )
            sessionState.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
            harness.drainMain()
            assertFalse(harness.player.state.value.mediaContinuityActive)
        } finally {
            harness.close()
        }
    }
}
