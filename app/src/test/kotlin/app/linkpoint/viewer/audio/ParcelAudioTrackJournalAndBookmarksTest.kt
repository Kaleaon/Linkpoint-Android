package app.linkpoint.viewer.audio

import android.content.Context
import android.os.StrictMode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.TrackJournalEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ParcelAudioTrackJournalAndBookmarksTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Harness(
        val player: ParcelAudioPlayer,
        val prefs: Prefs,
        val settings: MutableStateFlow<AudioSettings>,
        val dataSaverActive: MutableStateFlow<Boolean>,
        val hideLocation: MutableStateFlow<Boolean>,
        val ioScheduler: TestCoroutineScheduler,
        val mainScheduler: TestCoroutineScheduler,
        val scope: CoroutineScope,
    ) {
        fun flushAll() {
            mainScheduler.advanceUntilIdle()
            ioScheduler.advanceUntilIdle()
        }

        fun close() {
            player.release()
            scope.cancel()
        }
    }

    private fun createHarness(
        storeFile: File,
        masterMuted: Boolean = false,
        dataSaver: Boolean = false,
        hideLocationInitial: Boolean = false,
        clockMs: () -> Long = { 1_700_000_000_000L },
    ): Harness {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        prefs.customMusicUrl = ""
        val mainScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val mainDispatcher = StandardTestDispatcher(mainScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        val settings = MutableStateFlow(
            AudioSettings(
                masterMuted = masterMuted,
                masterVolume = 1.0f,
                musicOn = true,
                musicVolume = 0.8f,
                mediaOn = true,
                mediaVolume = 0.6f,
            ),
        )
        val dataSaverFlow = MutableStateFlow(dataSaver)
        val hideLocationFlow = MutableStateFlow(hideLocationInitial)
        val player = ParcelAudioPlayer(
            context = context,
            session = session,
            prefs = prefs,
            scope = scope,
            settings = settings,
            dataSaverActive = dataSaverFlow,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher,
            hideLocation = hideLocationFlow,
            streamLibraryStore = StreamLibraryStore(storeFile),
            clockMs = clockMs,
        )
        return Harness(
            player = player,
            prefs = prefs,
            settings = settings,
            dataSaverActive = dataSaverFlow,
            hideLocation = hideLocationFlow,
            ioScheduler = ioScheduler,
            mainScheduler = mainScheduler,
            scope = scope,
        )
    }

    @Test
    fun trackJournalPersistsDistinctTracksAcrossRestartAndDeduplicatesConsecutiveUpdates() {
        val storeFile = File(tempFolder.root, "stream_library.json")
        var now = 1_700_000_100_000L
        val first = createHarness(storeFile = storeFile, clockMs = { now })
        try {
            first.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "Track One",
                    station = "Club Neon",
                    resolvedUrl = "https://radio.example/neon.mp3",
                ),
                fallbackStreamUrl = null,
            )
            now += 5_000L
            // Consecutive identical title on the same stream URL is deduplicated.
            first.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "Track One",
                    station = "Club Neon",
                    resolvedUrl = "https://radio.example/neon.mp3",
                ),
                fallbackStreamUrl = null,
            )
            now += 5_000L
            // Empty title does not record a blank entry.
            first.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "   ",
                    station = "Club Neon",
                    resolvedUrl = "https://radio.example/neon.mp3",
                ),
                fallbackStreamUrl = null,
            )
            now += 5_000L
            first.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "Track Two",
                    station = "Club Neon",
                    resolvedUrl = "https://radio.example/neon.mp3",
                ),
                fallbackStreamUrl = null,
            )
            first.flushAll()

            assertEquals(2, first.player.trackJournal.value.size)
            assertEquals("Track Two", first.player.trackJournal.value[0].title)
            assertEquals("Track One", first.player.trackJournal.value[1].title)
        } finally {
            first.close()
        }

        // Simulate app restart with a fresh ParcelAudioPlayer pointing at the same store file.
        val restarted = createHarness(storeFile = storeFile)
        try {
            assertTrue(restarted.player.trackJournal.value.isEmpty())
            restarted.ioScheduler.advanceUntilIdle()
            assertEquals(2, restarted.player.trackJournal.value.size)
            assertEquals("Track Two", restarted.player.trackJournal.value[0].title)
            assertEquals("Club Neon", restarted.player.trackJournal.value[0].station)
            assertEquals("https://radio.example/neon.mp3", restarted.player.trackJournal.value[0].streamUrl)

            restarted.player.clearTrackJournal()
            restarted.flushAll()
            assertTrue(restarted.player.trackJournal.value.isEmpty())
        } finally {
            restarted.close()
        }
    }

    @Test
    fun hideLocationOmitsParcelAndRegionFromRecordedJournalEntries() {
        val storeFile = File(tempFolder.root, "stream_library_privacy.json")
        val harness = createHarness(storeFile = storeFile, hideLocationInitial = true)
        try {
            harness.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "Secret Set",
                    station = "Hidden Club FM",
                    resolvedUrl = "https://radio.example/hidden.mp3",
                ),
                fallbackStreamUrl = null,
            )
            harness.flushAll()

            val recorded = harness.player.trackJournal.value.single()
            assertEquals("Secret Set", recorded.title)
            assertNull(recorded.parcelName)
            assertNull(recorded.regionName)

            val browse = harness.player.browseStateSnapshot()
            assertTrue(browse.hideLocation)
            assertNull(browse.parcelName)
            assertNull(browse.regionName)
        } finally {
            harness.close()
        }
    }

    @Test
    fun bookmarkCrudValidatesUrlsSyncsPrefsAndEnforcesMuteAndMeteredGates() {
        val storeFile = File(tempFolder.root, "stream_library_bookmarks.json")
        val harness = createHarness(storeFile = storeFile)
        try {
            // Invalid / non-public URLs are rejected.
            assertNull(harness.player.addBookmark("Local", "http://127.0.0.1:8000/live"))
            assertNull(harness.player.addBookmark("Localhost", "http://localhost/stream"))
            assertNull(harness.player.addBookmark("FTP", "ftp://radio.example/stream.mp3"))
            assertNull(harness.player.addBookmark("Malformed", "not a url"))
            assertTrue(harness.player.bookmarks.value.isEmpty())

            val added = harness.player.addBookmark("Club Neon", "https://radio.example/neon.mp3")
            assertNotNull(added)
            assertEquals("Club Neon", added!!.label)
            assertEquals("https://radio.example/neon.mp3", added.url)

            assertTrue(harness.player.renameBookmark(added.id, "Neon Afterhours"))
            assertFalse(harness.player.renameBookmark(added.id, "   "))
            assertEquals("Neon Afterhours", harness.player.bookmarks.value.single().label)

            // Master mute blocks bookmark playback.
            harness.settings.value = harness.settings.value.copy(masterMuted = true)
            assertFalse(harness.player.playBookmark(added.id))
            assertEquals("", harness.prefs.customMusicUrl)

            // Metered Data Saver blocks bookmark playback without override.
            harness.settings.value = harness.settings.value.copy(masterMuted = false)
            harness.dataSaverActive.value = true
            assertFalse(harness.player.playBookmark(added.id))
            assertEquals("", harness.prefs.customMusicUrl)

            // When unmuted and unmetered, bookmark plays offline and syncs Prefs.customMusicUrl.
            harness.dataSaverActive.value = false
            assertTrue(harness.player.playBookmark(added.id))
            harness.flushAll()
            assertEquals("https://radio.example/neon.mp3", harness.prefs.customMusicUrl)
            assertNotNull(harness.player.bookmarks.value.single().lastPlayedAtMs)

            // Browse snapshot exposes saved bookmarks.
            assertEquals(1, harness.player.browseStateSnapshot().bookmarks.size)

            assertTrue(harness.player.removeBookmark(added.id))
            harness.flushAll()
            assertTrue(harness.player.bookmarks.value.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun constructionDoesNotReadStreamLibrarySynchronouslyBeforeIoSchedulerAdvances() {
        val storeFile = File(tempFolder.root, "stream_library_async_init.json")
        val seeded = StreamLibrarySnapshot(
            trackJournal = listOf(
                TrackJournalEntry(
                    id = "persisted-track-1",
                    title = "Persisted Track",
                    station = "Night FM",
                    streamUrl = "https://radio.example/night.mp3",
                    recordedAtMs = 1_700_000_001_000L,
                ),
            ),
            bookmarks = listOf(
                StreamBookmark(
                    id = "persisted-bm-1",
                    label = "Night FM",
                    url = "https://radio.example/night.mp3",
                    createdAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        assertTrue(StreamLibraryStore(storeFile).save(seeded))

        val previousPolicy = StrictMode.getThreadPolicy()
        val harness = try {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyDeath()
                    .build(),
            )
            createHarness(storeFile = storeFile)
        } finally {
            StrictMode.setThreadPolicy(previousPolicy)
        }
        try {
            // Neither trackJournal nor bookmarks are read synchronously during construction.
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertTrue(harness.player.bookmarks.value.isEmpty())

            harness.ioScheduler.advanceUntilIdle()

            assertEquals(1, harness.player.trackJournal.value.size)
            assertEquals("Persisted Track", harness.player.trackJournal.value.single().title)
            assertEquals(1, harness.player.bookmarks.value.size)
            assertEquals("Night FM", harness.player.bookmarks.value.single().label)
        } finally {
            harness.close()
        }
    }

    @Test
    fun earlyMutationsBeforeHydrationMergeWithPersistedLibraryAndPersistBoth() {
        val storeFile = File(tempFolder.root, "stream_library_early_merge.json")
        val seeded = StreamLibrarySnapshot(
            trackJournal = listOf(
                TrackJournalEntry(
                    id = "persisted-track-1",
                    title = "Old Persisted Track",
                    station = "Retro FM",
                    streamUrl = "https://radio.example/retro.mp3",
                    recordedAtMs = 1_700_000_001_000L,
                ),
            ),
            bookmarks = listOf(
                StreamBookmark(
                    id = "persisted-bm-1",
                    label = "Retro FM",
                    url = "https://radio.example/retro.mp3",
                    createdAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        assertTrue(StreamLibraryStore(storeFile).save(seeded))

        val harness = createHarness(storeFile = storeFile, clockMs = { 1_700_000_200_000L })
        try {
            // Mutate before hydration completes.
            val earlyBookmark = harness.player.addBookmark("Early Club", "https://radio.example/early.mp3")
            assertNotNull(earlyBookmark)
            harness.player.recordTrackFromStream(
                meta = StreamMeta(
                    nowPlaying = "Early Live Track",
                    station = "Early Club",
                    resolvedUrl = "https://radio.example/early.mp3",
                ),
                fallbackStreamUrl = null,
            )

            // In-memory state reflects early mutations immediately, while disk still retains seeded data untouched.
            assertEquals(listOf("Early Live Track"), harness.player.trackJournal.value.map { it.title })
            assertEquals(listOf("Early Club"), harness.player.bookmarks.value.map { it.label })
            val untouchedDisk = StreamLibraryStore(storeFile).load()
            assertEquals(listOf("Old Persisted Track"), untouchedDisk.trackJournal.map { it.title })
            assertEquals(listOf("Retro FM"), untouchedDisk.bookmarks.map { it.label })

            // Advance I/O scheduler: hydration merges persisted + early entries and persists both sets.
            harness.ioScheduler.advanceUntilIdle()

            assertEquals(
                listOf("Early Live Track", "Old Persisted Track"),
                harness.player.trackJournal.value.map { it.title },
            )
            assertEquals(
                listOf("Early Club", "Retro FM"),
                harness.player.bookmarks.value.map { it.label },
            )

            val persistedAfterMerge = StreamLibraryStore(storeFile).load()
            assertEquals(
                listOf("Early Live Track", "Old Persisted Track"),
                persistedAfterMerge.trackJournal.map { it.title },
            )
            assertEquals(
                listOf("Early Club", "Retro FM"),
                persistedAfterMerge.bookmarks.map { it.label },
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun earlyClearTrackJournalBeforeHydrationDoesNotResurrectPersistedTracks() {
        val storeFile = File(tempFolder.root, "stream_library_early_clear.json")
        val seeded = StreamLibrarySnapshot(
            trackJournal = listOf(
                TrackJournalEntry(
                    id = "persisted-track-1",
                    title = "Stale Track",
                    station = "Old FM",
                    streamUrl = "https://radio.example/old.mp3",
                    recordedAtMs = 1_700_000_001_000L,
                ),
            ),
            bookmarks = listOf(
                StreamBookmark(
                    id = "persisted-bm-1",
                    label = "Kept Bookmark",
                    url = "https://radio.example/kept.mp3",
                    createdAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        assertTrue(StreamLibraryStore(storeFile).save(seeded))

        val harness = createHarness(storeFile = storeFile)
        try {
            harness.player.clearTrackJournal()
            harness.ioScheduler.advanceUntilIdle()

            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertEquals(listOf("Kept Bookmark"), harness.player.bookmarks.value.map { it.label })

            val persisted = StreamLibraryStore(storeFile).load()
            assertTrue(persisted.trackJournal.isEmpty())
            assertEquals(listOf("Kept Bookmark"), persisted.bookmarks.map { it.label })
        } finally {
            harness.close()
        }
    }

    @Test
    fun rapidMutationsAfterHydrationPersistFinalStateInStrictOrder() {
        val storeFile = File(tempFolder.root, "stream_library_rapid_order.json")
        val harness = createHarness(storeFile = storeFile)
        try {
            harness.ioScheduler.advanceUntilIdle()

            val first = harness.player.addBookmark("Station A", "https://radio.example/a.mp3")!!
            val second = harness.player.addBookmark("Station B", "https://radio.example/b.mp3")!!
            assertTrue(harness.player.renameBookmark(first.id, "Station A Renamed"))
            assertTrue(harness.player.removeBookmark(second.id))

            harness.ioScheduler.advanceUntilIdle()

            val persisted = StreamLibraryStore(storeFile).load()
            assertEquals(listOf("Station A Renamed"), persisted.bookmarks.map { it.label })
            assertEquals(listOf("https://radio.example/a.mp3"), persisted.bookmarks.map { it.url })
        } finally {
            harness.close()
        }
    }
}
