package app.linkpoint.viewer.audio

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.customMusicUrl
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.MediaPlayerFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class ParcelAudioBackgroundMuteOverrideTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    private class Harness(
        val player: ParcelAudioPlayer,
        val session: ViewerSession,
        val prefs: Prefs,
        val settings: MutableStateFlow<AudioSettings>,
        val dataSaverActive: MutableStateFlow<Boolean>,
        val appInForeground: MutableStateFlow<Boolean>,
        val sleepTimerActive: MutableStateFlow<Boolean>,
        val focusBridge: FakeFocusBridge,
        val mainScheduler: TestCoroutineScheduler,
        val ioScheduler: TestCoroutineScheduler,
        val scope: CoroutineScope,
    ) {
        @Suppress("UNCHECKED_CAST")
        fun setConnectionState(state: ConnectionState) {
            val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            (field.get(session) as MutableStateFlow<ConnectionState>).value = state
        }

        @Suppress("UNCHECKED_CAST")
        fun setParcel(parcel: ParcelInfo?) {
            val field = ViewerSession::class.java.getDeclaredField("_parcel").apply { isAccessible = true }
            (field.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel
        }

        @Suppress("UNCHECKED_CAST")
        fun setParcelMedia(media: ParcelMedia?) {
            val field = ViewerSession::class.java.getDeclaredField("_parcelMedia").apply { isAccessible = true }
            (field.get(session) as MutableStateFlow<ParcelMedia?>).value = media
        }

        fun flushAll() {
            mainScheduler.advanceUntilIdle()
            ioScheduler.advanceUntilIdle()
            mainScheduler.advanceUntilIdle()
        }

        fun close() {
            player.release()
            scope.cancel()
        }
    }

    private fun createHarness(
        initialForeground: Boolean = true,
        customUrl: String = "",
    ): Harness {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = customUrl
        val mainScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val settings = MutableStateFlow(AudioSettings(muteWhenMinimized = true))
        val dataSaverActive = MutableStateFlow(false)
        val appInForeground = MutableStateFlow(initialForeground)
        val sleepTimerActive = MutableStateFlow(false)
        val focusBridge = FakeFocusBridge()
        val focusCoordinator = AppAudioFocusCoordinator(focusBridge)
        val mediaPlayerFactory = MediaPlayerFactory(
            deviceTierProvider = { DeviceTier.STANDARD },
            memoryBudgetProvider = {
                MemoryBudgetProfile.forDevice(512L * 1024L * 1024L, 6L * 1024L * 1024L * 1024L)
            },
            registry = ActiveExoPlayerRegistry(),
        )
        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = settings,
            audioFocusCoordinator = focusCoordinator,
            dataSaverActive = dataSaverActive,
            mediaPlayerFactory = mediaPlayerFactory,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher,
            streamLibraryStore = StreamLibraryStore(File(tempFolder.root, "stream_library.json")),
            trackJournalStore = TrackJournalStore(File(tempFolder.root, "track_journal")),
            sleepTimerActive = sleepTimerActive,
            appInForeground = appInForeground,
        )
        return Harness(
            player = player,
            session = session,
            prefs = prefs,
            settings = settings,
            dataSaverActive = dataSaverActive,
            appInForeground = appInForeground,
            sleepTimerActive = sleepTimerActive,
            focusBridge = focusBridge,
            mainScheduler = mainScheduler,
            ioScheduler = ioScheduler,
            scope = scope,
        )
    }

    @Test
    fun minimizingWithoutOverrideDropsContinuityReleasesMediaSessionAndMarksBackgroundMuted() {
        val h = createHarness(initialForeground = true, customUrl = "https://stream.example.com/live.mp3")
        try {
            h.flushAll()
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertFalse(h.player.state.value.backgroundMuted)
            assertFalse(h.player.browseStateSnapshot().backgroundMuted)
            assertNotNull("Expected active MediaSession in foreground", h.player.activeMediaSession)
            assertTrue("Expected media audio focus in foreground", h.focusBridge.activeMediaTokens.isNotEmpty())

            h.appInForeground.value = false
            h.flushAll()

            assertTrue(h.player.state.value.backgroundMuted)
            assertTrue(h.player.browseStateSnapshot().backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)
            assertNull("Expected standalone MediaSession to release when background-muted", h.player.activeMediaSession)
            assertFalse(h.player.mediaNotificationState.value.active)
            assertTrue("Expected media audio focus to be abandoned when background-muted", h.focusBridge.activeMediaTokens.isEmpty())
        } finally {
            h.close()
        }
    }

    @Test
    fun sleepTimerActiveOverridesBackgroundMuteUntilTimerExpires() {
        val h = createHarness(initialForeground = true, customUrl = "https://stream.example.com/bedtime.mp3")
        try {
            h.flushAll()
            assertTrue(h.player.state.value.mediaContinuityActive)

            // Start sleep timer and lock screen / minimize app.
            h.sleepTimerActive.value = true
            h.appInForeground.value = false
            h.flushAll()

            assertFalse("Sleep timer must override background mute", h.player.state.value.backgroundMuted)
            assertTrue("Sleep timer must keep mediaContinuityActive true", h.player.state.value.mediaContinuityActive)
            assertNotNull("Sleep timer must preserve MediaSession in background", h.player.activeMediaSession)
            assertTrue("Sleep timer must preserve mediaNotificationState", h.player.mediaNotificationState.value.active)
            assertTrue("Sleep timer must keep audio focus in background", h.focusBridge.activeMediaTokens.isNotEmpty())

            // Timer expires: stopForSleepTimer() + sleepTimerActive = false.
            h.player.stopForSleepTimer()
            h.sleepTimerActive.value = false
            h.flushAll()

            assertFalse(h.player.state.value.mediaContinuityActive)
            assertNull(h.player.activeMediaSession)
            assertFalse(h.player.mediaNotificationState.value.active)
        } finally {
            h.close()
        }
    }

    @Test
    fun mediaControlPlayActionsOverrideBackgroundMuteWhileRespectingMasterMuteAndDataSaver() {
        val h = createHarness(initialForeground = false, customUrl = "https://stream.example.com/custom.mp3")
        try {
            h.setConnectionState(ConnectionState.CONNECTED)
            h.setParcel(
                ParcelInfo(
                    localId = 1,
                    name = "Jazz Club",
                    description = "",
                    areaSqm = 512,
                    ownerId = null,
                    maxPrims = 100,
                    totalPrims = 10,
                    musicUrl = "https://stream.example.com/parcel.mp3",
                    mediaUrl = "",
                ),
            )
            h.setParcelMedia(
                ParcelMedia(
                    url = "https://stream.example.com/media.mp3",
                    mediaId = null,
                    autoScale = false,
                    type = "audio/mpeg",
                    description = "",
                    width = 0,
                    height = 0,
                    loop = false,
                ),
            )
            val bookmark = h.player.addBookmark("LoFi", "https://stream.example.com/lofi.mp3")
            assertNotNull(bookmark)
            h.flushAll()

            // Backgrounded initially with muteWhenMinimized = true: muted and no continuity.
            assertTrue(h.player.state.value.backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)

            // Blocked by masterMuted: playFromMediaControls must not activate override.
            h.settings.value = h.settings.value.copy(masterMuted = true)
            h.flushAll()
            h.player.playFromMediaControls()
            h.flushAll()
            assertFalse(h.player.state.value.mediaContinuityActive)
            h.settings.value = h.settings.value.copy(masterMuted = false)
            h.flushAll()

            // Blocked by Data Saver: playCustomStreamFromMediaControls must not activate override.
            h.dataSaverActive.value = true
            h.flushAll()
            assertFalse(h.player.playCustomStreamFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.mediaContinuityActive)
            h.dataSaverActive.value = false
            h.flushAll()

            // 1. playFromMediaControls() activates override and reactivates MediaSession.
            h.player.playFromMediaControls()
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertNotNull(h.player.activeMediaSession)

            // Clear override via pause, then test 2. playParcelMusicFromMediaControls().
            h.player.pauseFromMediaControls()
            h.flushAll()
            assertTrue(h.player.state.value.backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)

            assertTrue(h.player.playParcelMusicFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertNotNull(h.player.activeMediaSession)

            // Clear override via stop, then test 3. playCustomStreamFromMediaControls().
            h.player.stopFromMediaControls()
            h.flushAll()
            assertFalse(h.player.state.value.mediaContinuityActive)

            assertTrue(h.player.playCustomStreamFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertNotNull(h.player.activeMediaSession)

            // Clear override via stop, then test 4. playBookmark().
            h.player.stopFromMediaControls()
            h.flushAll()
            assertTrue(h.player.playBookmark(bookmark!!.id))
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertNotNull(h.player.activeMediaSession)

            // Clear override via stop, then test 5. playParcelMediaFromMediaControls().
            h.player.stopFromMediaControls()
            h.flushAll()
            assertTrue(h.player.playParcelMediaFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)
            assertNotNull(h.player.activeMediaSession)
        } finally {
            h.close()
        }
    }

    @Test
    fun returningToForegroundMasterMuteAndLogoutClearBackgroundMuteOverride() {
        val h = createHarness(initialForeground = false, customUrl = "https://stream.example.com/custom.mp3")
        try {
            h.setConnectionState(ConnectionState.CONNECTED)
            h.flushAll()

            // Activate override while backgrounded.
            assertTrue(h.player.playCustomStreamFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)
            assertTrue(h.player.state.value.mediaContinuityActive)

            // Returning to foreground clears the transient override so next minimize mutes again.
            h.appInForeground.value = true
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)

            h.appInForeground.value = false
            h.flushAll()
            assertTrue("Subsequent minimize without intent must mute again", h.player.state.value.backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)

            // Activate override again, then toggle masterMuted = true -> must clear override.
            assertTrue(h.player.playCustomStreamFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)

            h.settings.value = h.settings.value.copy(masterMuted = true)
            h.flushAll()
            h.settings.value = h.settings.value.copy(masterMuted = false)
            h.flushAll()
            assertTrue("masterMuted must have cleared backgroundMuteOverride", h.player.state.value.backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)

            // Activate override again, then disconnect on logout -> must clear override.
            assertTrue(h.player.playCustomStreamFromMediaControls())
            h.flushAll()
            assertFalse(h.player.state.value.backgroundMuted)

            h.setConnectionState(ConnectionState.LOGGING_OUT)
            h.flushAll()
            h.setConnectionState(ConnectionState.DISCONNECTED)
            h.flushAll()
            assertTrue("Logout must clear backgroundMuteOverride", h.player.state.value.backgroundMuted)
            assertFalse(h.player.state.value.mediaContinuityActive)
        } finally {
            h.close()
        }
    }
}
