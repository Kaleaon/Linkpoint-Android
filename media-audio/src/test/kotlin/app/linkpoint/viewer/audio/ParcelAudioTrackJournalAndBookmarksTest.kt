package app.linkpoint.viewer.audio

import android.content.Context
import android.os.StrictMode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamLibrarySnapshot
import app.linkpoint.viewer.data.StreamLibraryStore
import app.linkpoint.viewer.data.TrackJournalEntry
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.customMusicUrl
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ParcelAudioTrackJournalAndBookmarksTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Harness(
        val player: ParcelAudioPlayer,
        val session: ViewerSession,
        val prefs: Prefs,
        val settings: MutableStateFlow<AudioSettings>,
        val dataSaverActive: MutableStateFlow<Boolean>,
        val hideLocation: MutableStateFlow<Boolean>,
        val trackJournalStore: TrackJournalStore,
        val ioScheduler: TestCoroutineScheduler,
        val mainScheduler: TestCoroutineScheduler,
        val scope: CoroutineScope,
    ) {
        @Suppress("UNCHECKED_CAST")
        fun setConnectionState(state: ConnectionState) {
            val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            val flow = field.get(session) as MutableStateFlow<ConnectionState>
            flow.value = state
        }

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
        trackJournalDir: File = File(tempFolder.root, "track_journal"),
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
        val trackJournalStore = TrackJournalStore(trackJournalDir)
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
            trackJournalStore = trackJournalStore,
            clockMs = clockMs,
        )
        return Harness(
            player = player,
            session = session,
            prefs = prefs,
            settings = settings,
            dataSaverActive = dataSaverFlow,
            hideLocation = hideLocationFlow,
            trackJournalStore = trackJournalStore,
            ioScheduler = ioScheduler,
            mainScheduler = mainScheduler,
            scope = scope,
        )
    }

    @Test
    fun trackJournalPersistsDistinctTracksAcrossRestartAndDeduplicatesConsecutiveUpdates() {
        val storeFile = File(tempFolder.root, "stream_library.json")
        val trackDir = File(tempFolder.root, "track_journal_restart")
        var now = 1_700_000_100_000L
        val first = createHarness(storeFile = storeFile, trackJournalDir = trackDir, clockMs = { now })
        val accountScope = first.prefs.canonicalAccountScope("agni", "Alice Resident")
        try {
            first.setConnectionState(ConnectionState.CONNECTED)
            first.player.bindAccountScope(accountScope)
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

        // Simulate app restart with a fresh ParcelAudioPlayer pointing at the same store.
        val restarted = createHarness(storeFile = storeFile, trackJournalDir = trackDir)
        try {
            // Before login / bindAccountScope, trackJournal starts empty.
            assertTrue(restarted.player.trackJournal.value.isEmpty())

            restarted.setConnectionState(ConnectionState.CONNECTED)
            restarted.player.bindAccountScope(accountScope)
            restarted.ioScheduler.advanceUntilIdle()
            assertEquals(2, restarted.player.trackJournal.value.size)
            assertEquals("Track Two", restarted.player.trackJournal.value[0].title)
            assertEquals("Club Neon", restarted.player.trackJournal.value[0].station)
            assertEquals("https://radio.example/neon.mp3", restarted.player.trackJournal.value[0].streamUrl)

            restarted.player.clearTrackJournal()
            restarted.flushAll()
            assertTrue(restarted.player.trackJournal.value.isEmpty())
            assertTrue(TrackJournalStore(trackDir).load(accountScope).isEmpty())
        } finally {
            restarted.close()
        }
    }

    @Test
    fun hideLocationOmitsParcelAndRegionFromRecordedJournalEntries() {
        val storeFile = File(tempFolder.root, "stream_library_privacy.json")
        val trackDir = File(tempFolder.root, "track_journal_privacy")
        val harness = createHarness(
            storeFile = storeFile,
            trackJournalDir = trackDir,
            hideLocationInitial = true,
        )
        val accountScope = harness.prefs.canonicalAccountScope("agni", "Privacy Resident")
        try {
            harness.setConnectionState(ConnectionState.CONNECTED)
            harness.player.bindAccountScope(accountScope)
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
    fun doesNotRecordTracksWhileDisconnectedOrWithoutBoundAccountScope() {
        val storeFile = File(tempFolder.root, "stream_library_disconnected.json")
        val trackDir = File(tempFolder.root, "track_journal_disconnected")
        val harness = createHarness(storeFile = storeFile, trackJournalDir = trackDir)
        val accountScope = harness.prefs.canonicalAccountScope("agni", "Offline Resident")
        try {
            // 1. Disconnected + unbound -> ignored.
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Offline Radio", resolvedUrl = "https://radio.example/offline.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertTrue(harness.player.trackJournal.value.isEmpty())

            // 2. Connected + unbound -> ignored.
            harness.setConnectionState(ConnectionState.CONNECTED)
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Unbound Track", resolvedUrl = "https://radio.example/unbound.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertTrue(harness.player.trackJournal.value.isEmpty())

            // 3. Disconnected + bound -> ignored.
            harness.player.bindAccountScope(accountScope)
            harness.setConnectionState(ConnectionState.DISCONNECTED)
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "After Disconnect", resolvedUrl = "https://radio.example/disc.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertTrue(TrackJournalStore(trackDir).load(accountScope).isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun switchingAccountsAndGridsIsolatesTrackJournalWhileKeepingBookmarksGlobal() {
        val storeFile = File(tempFolder.root, "stream_library_multi.json")
        val trackDir = File(tempFolder.root, "track_journal_multi")
        val harness = createHarness(storeFile = storeFile, trackJournalDir = trackDir)
        val scopeAgniA = harness.prefs.canonicalAccountScope("agni", "Alice Resident")
        val scopeAgniB = harness.prefs.canonicalAccountScope("agni", "Bob Resident")
        val scopeOsGridA = harness.prefs.canonicalAccountScope("osgrid", "Alice Resident")
        try {
            val globalBookmark = harness.player.addBookmark("Global Radio", "https://radio.example/global.mp3")
            assertNotNull(globalBookmark)

            harness.setConnectionState(ConnectionState.CONNECTED)
            harness.player.bindAccountScope(scopeAgniA)
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Agni Alice Track", resolvedUrl = "https://radio.example/a.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertEquals(listOf("Agni Alice Track"), harness.player.trackJournal.value.map { it.title })

            // Switch to Account B on same grid -> empty journal, global bookmarks intact.
            harness.player.clearAccountScope()
            assertTrue(harness.player.trackJournal.value.isEmpty())
            harness.player.bindAccountScope(scopeAgniB)
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertEquals(1, harness.player.bookmarks.value.size)

            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Agni Bob Track", resolvedUrl = "https://radio.example/b.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertEquals(listOf("Agni Bob Track"), harness.player.trackJournal.value.map { it.title })

            // Switch to Grid 2 (OSGrid) -> empty journal, no Agni tracks visible.
            harness.player.bindAccountScope(scopeOsGridA)
            assertTrue(harness.player.trackJournal.value.isEmpty())

            // Switching back to Account A restores only Account A's track.
            harness.player.bindAccountScope(scopeAgniA)
            assertEquals(listOf("Agni Alice Track"), harness.player.trackJournal.value.map { it.title })

            // In-memory clear helpers only clear matching scope/grid.
            harness.player.clearInMemoryTrackJournalIfAccountMatches(scopeAgniB)
            assertEquals(1, harness.player.trackJournal.value.size)
            harness.player.clearInMemoryTrackJournalIfGridMatches("osgrid")
            assertEquals(1, harness.player.trackJournal.value.size)
            harness.player.clearInMemoryTrackJournalIfGridMatches("agni")
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertEquals(scopeAgniA, harness.player.activeAccountScope())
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
        val trackDir = File(tempFolder.root, "track_journal_async_init")
        val accountScope = "agni_async_init_account"
        assertTrue(
            TrackJournalStore(trackDir).save(
                accountScope,
                listOf(
                    TrackJournalEntry(
                        id = "persisted-track-1",
                        title = "Persisted Track",
                        station = "Night FM",
                        streamUrl = "https://radio.example/night.mp3",
                        recordedAtMs = 1_700_000_001_000L,
                    ),
                ),
            ),
        )
        val seeded = StreamLibrarySnapshot(
            trackJournal = emptyList(),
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

        // Pre-warm Android's shared_prefs directory (created by LinkpointApp in :app) before
        // enabling StrictMode so we strictly assert ParcelAudioPlayer does not perform sync disk I/O.
        val _ = Prefs(ApplicationProvider.getApplicationContext<Context>())

        val previousPolicy = StrictMode.getThreadPolicy()
        val harness = try {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .penaltyDeath()
                    .build(),
            )
            createHarness(storeFile = storeFile, trackJournalDir = trackDir)
        } finally {
            StrictMode.setThreadPolicy(previousPolicy)
        }
        try {
            // Neither trackJournal nor bookmarks are read synchronously during construction.
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertTrue(harness.player.bookmarks.value.isEmpty())

            harness.ioScheduler.advanceUntilIdle()

            // Bookmark hydration does not load the per-account journal into an unbound player.
            assertTrue(harness.player.trackJournal.value.isEmpty())
            harness.player.bindAccountScope(accountScope)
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
        val trackDir = File(tempFolder.root, "track_journal_early_merge")
        val accountScope = "agni_early_merge_account"
        assertTrue(
            TrackJournalStore(trackDir).save(
                accountScope,
                listOf(
                    TrackJournalEntry(
                        id = "persisted-track-1",
                        title = "Old Persisted Track",
                        station = "Retro FM",
                        streamUrl = "https://radio.example/retro.mp3",
                        recordedAtMs = 1_700_000_001_000L,
                    ),
                ),
            ),
        )
        val seeded = StreamLibrarySnapshot(
            trackJournal = emptyList(),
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

        val harness = createHarness(
            storeFile = storeFile,
            trackJournalDir = trackDir,
            clockMs = { 1_700_000_200_000L },
        )
        try {
            harness.setConnectionState(ConnectionState.CONNECTED)
            harness.player.bindAccountScope(accountScope)
            // Mutate before bookmark hydration completes.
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
            assertEquals(
                listOf("Early Live Track", "Old Persisted Track"),
                harness.player.trackJournal.value.map { it.title },
            )
            assertEquals(listOf("Early Club"), harness.player.bookmarks.value.map { it.label })
            val untouchedDisk = StreamLibraryStore(storeFile).load()
            assertTrue(untouchedDisk.trackJournal.isEmpty())
            assertEquals(listOf("Retro FM"), untouchedDisk.bookmarks.map { it.label })
            assertEquals(
                listOf("Old Persisted Track"),
                TrackJournalStore(trackDir).load(accountScope).map { it.title },
            )

            // Advance I/O scheduler: bookmark hydration merges persisted + early bookmarks and
            // persists both sets (journal per-account, bookmarks global).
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
            assertTrue(persistedAfterMerge.trackJournal.isEmpty())
            assertEquals(
                listOf("Early Live Track", "Old Persisted Track"),
                TrackJournalStore(trackDir).load(accountScope).map { it.title },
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
        val trackDir = File(tempFolder.root, "track_journal_early_clear")
        val accountScope = "agni_early_clear_account"
        assertTrue(
            TrackJournalStore(trackDir).save(
                accountScope,
                listOf(
                    TrackJournalEntry(
                        id = "persisted-track-1",
                        title = "Stale Track",
                        station = "Old FM",
                        streamUrl = "https://radio.example/old.mp3",
                        recordedAtMs = 1_700_000_001_000L,
                    ),
                ),
            ),
        )
        val seeded = StreamLibrarySnapshot(
            trackJournal = emptyList(),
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

        val harness = createHarness(storeFile = storeFile, trackJournalDir = trackDir)
        try {
            harness.player.bindAccountScope(accountScope)
            harness.player.clearTrackJournal()
            harness.ioScheduler.advanceUntilIdle()

            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertEquals(listOf("Kept Bookmark"), harness.player.bookmarks.value.map { it.label })

            val persisted = StreamLibraryStore(storeFile).load()
            assertTrue(persisted.trackJournal.isEmpty())
            assertTrue(TrackJournalStore(trackDir).load(accountScope).isEmpty())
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

    @Test
    fun reclaimingActiveTrackJournalClearsInMemoryStateAndPreventsQueuedSaveResurrection() {
        val storeFile = File(tempFolder.root, "stream_library_reclaim.json")
        val trackDir = File(tempFolder.root, "track_journal_reclaim")
        var now = 1_700_000_100_000L
        val harness = createHarness(storeFile = storeFile, trackJournalDir = trackDir, clockMs = { now })
        val accountScope = harness.prefs.canonicalAccountScope("agni", "Reclaim Resident")
        try {
            harness.setConnectionState(ConnectionState.CONNECTED)
            harness.player.bindAccountScope(accountScope)

            // Persist an initial track to disk.
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Track One", resolvedUrl = "https://radio.example/one.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertTrue(harness.trackJournalStore.journalFile(accountScope).isFile)
            assertEquals(listOf("Track One"), harness.player.trackJournal.value.map { it.title })

            // Queue a second track save WITHOUT running ioScheduler yet.
            now += 5_000L
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Track Two Queued", resolvedUrl = "https://radio.example/two.mp3"),
                fallbackStreamUrl = null,
            )
            assertEquals(2, harness.player.trackJournal.value.size)

            // Reclaim storage with the ViewerHost hook wired to ParcelAudioPlayer.
            val reclaimed = harness.trackJournalStore.reclaimBytes(
                bytesToFree = 1_000_000L,
                onAccountReclaimed = { reclaimedScope ->
                    harness.player.clearInMemoryTrackJournalIfAccountMatches(reclaimedScope)
                },
            )
            assertEquals(1, reclaimed.filesRemoved)
            assertTrue(reclaimed.bytesFreed > 0L)
            assertTrue("In-memory trackJournal must be cleared on reclamation", harness.player.trackJournal.value.isEmpty())
            assertFalse(harness.trackJournalStore.journalFile(accountScope).exists())

            // Flushing queued persistTrackJournal coroutines must NOT resurrect journal.json.
            harness.flushAll()
            assertTrue(harness.player.trackJournal.value.isEmpty())
            assertFalse(
                "Queued persistTrackJournal coroutine must not recreate reclaimed journal.json",
                harness.trackJournalStore.journalFile(accountScope).exists(),
            )

            // Subsequent new tracks recorded AFTER reclamation persist cleanly under the new epoch.
            now += 5_000L
            harness.player.recordTrackFromStream(
                meta = StreamMeta(nowPlaying = "Track Three Post-Reclaim", resolvedUrl = "https://radio.example/three.mp3"),
                fallbackStreamUrl = null,
            )
            harness.flushAll()
            assertEquals(listOf("Track Three Post-Reclaim"), harness.player.trackJournal.value.map { it.title })
            assertEquals(
                listOf("Track Three Post-Reclaim"),
                harness.trackJournalStore.load(accountScope).map { it.title },
            )
        } finally {
            harness.close()
        }
    }
}
