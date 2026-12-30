package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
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
class StreamLibraryStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripPreservesJournalAndBookmarks() {
        val original = StreamLibrarySnapshot(
            trackJournal = listOf(
                TrackJournalEntry(
                    id = "track-2",
                    title = "Midnight Drive",
                    station = "Neon FM",
                    streamUrl = "https://radio.example/club.mp3",
                    recordedAtMs = 1_700_000_200_000L,
                    parcelName = "Club Neon",
                    regionName = "CyberCity",
                ),
                TrackJournalEntry(
                    id = "track-1",
                    title = "Private Track",
                    station = null,
                    streamUrl = "https://radio.example/chill.ogg",
                    recordedAtMs = 1_700_000_100_000L,
                    parcelName = null,
                    regionName = null,
                ),
            ),
            bookmarks = listOf(
                StreamBookmark(
                    id = "bm-1",
                    label = "Club Neon DJ",
                    url = "https://radio.example/club.mp3",
                    createdAtMs = 1_700_000_000_000L,
                    lastPlayedAtMs = 1_700_000_300_000L,
                ),
                StreamBookmark(
                    id = "bm-2",
                    label = "Ambient Lounge",
                    url = "https://somafm.example/groovesalad.pls",
                    createdAtMs = 1_700_000_050_000L,
                    lastPlayedAtMs = null,
                ),
            ),
        )

        val encoded = StreamLibraryCodec.encode(original)
        val decoded = StreamLibraryCodec.decode(encoded)

        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun corruptAndUnsupportedPayloadsFailClosed() {
        assertNull(StreamLibraryCodec.decode("not json at all"))
        assertNull(StreamLibraryCodec.decode("[]"))
        assertNull(StreamLibraryCodec.decode("""{"schemaVersion":99,"trackJournal":[],"bookmarks":[]}"""))
        assertNull(StreamLibraryCodec.decode("""{"schemaVersion":1,"trackJournal":[]}"""))

        val storageFile = File(tempFolder.root, "stream_library.json")
        storageFile.writeText("{corrupt json", Charsets.UTF_8)

        val store = StreamLibraryStore(storageFile)
        val loaded = store.load()
        assertTrue(loaded.trackJournal.isEmpty())
        assertTrue(loaded.bookmarks.isEmpty())
    }

    @Test
    fun atomicSaveAndReloadPersistsWithoutLeavingTempFile() {
        val storageFile = File(tempFolder.root, "nested/stream_library.json")
        val store = StreamLibraryStore(storageFile)
        val snapshot = StreamLibrarySnapshot(
            trackJournal = listOf(
                TrackJournalEntry(
                    id = "t-1",
                    title = "Synthwave Sunset",
                    station = "Retro Radio",
                    streamUrl = "https://retro.example/stream.mp3",
                    recordedAtMs = 1_700_000_500_000L,
                ),
            ),
            bookmarks = listOf(
                StreamBookmark(
                    id = "b-1",
                    label = "Retro Radio",
                    url = "https://retro.example/stream.mp3",
                    createdAtMs = 1_700_000_400_000L,
                ),
            ),
        )

        assertTrue(store.save(snapshot))
        assertTrue(storageFile.isFile)
        assertFalse(File(storageFile.parentFile, storageFile.name + ".tmp").exists())
        val reloaded = store.load()
        assertTrue("Global stream_library.json must not persist trackJournal entries", reloaded.trackJournal.isEmpty())
        assertEquals(snapshot.bookmarks, reloaded.bookmarks)
    }

    @Test
    fun legacyStreamLibraryFileScrubsUnattributedTrackJournalWhilePreservingBookmarks() {
        val storageFile = File(tempFolder.root, "stream_library.json")
        val legacyRaw = """
            {
              "schemaVersion": 1,
              "trackJournal": [
                {
                  "id": "legacy-1",
                  "title": "Leaked OpenSim Track",
                  "station": "Private Club FM",
                  "streamUrl": "https://opensim.example/club.mp3",
                  "recordedAtMs": 1700000100000,
                  "parcelName": "Secret Parcel",
                  "regionName": "Secret Region"
                }
              ],
              "bookmarks": [
                {
                  "id": "bm-1",
                  "label": "SomaFM Groove Salad",
                  "url": "https://somafm.example/groovesalad.pls",
                  "createdAtMs": 1700000000000
                },
                {
                  "id": "bm-bad",
                  "label": "Loopback",
                  "url": "http://127.0.0.1:8000/live",
                  "createdAtMs": 1700000001000
                }
              ]
            }
        """.trimIndent()
        storageFile.writeText(legacyRaw, Charsets.UTF_8)

        val store = StreamLibraryStore(storageFile)
        val loaded = store.load()
        assertTrue(loaded.trackJournal.isEmpty())
        assertEquals(1, loaded.bookmarks.size)
        assertEquals("bm-1", loaded.bookmarks[0].id)

        // Disk file must be rewritten without legacy unattributed track entries.
        val scrubbedRaw = storageFile.readText(Charsets.UTF_8)
        assertFalse(scrubbedRaw.contains("Leaked OpenSim Track"))
        assertFalse(scrubbedRaw.contains("Secret Parcel"))
        assertFalse(scrubbedRaw.contains("Secret Region"))
        val decodedDisk = StreamLibraryCodec.decode(scrubbedRaw)
        assertNotNull(decodedDisk)
        assertTrue(decodedDisk!!.trackJournal.isEmpty())
        assertEquals(1, decodedDisk.bookmarks.size)
        assertEquals("bm-1", decodedDisk.bookmarks[0].id)
    }

    @Test
    fun trackJournalStoreIsolatesAccountsAndSupportsGridAndAccountCleanup() {
        val rootDir = File(tempFolder.root, "track_journal")
        val store = TrackJournalStore(rootDir)

        val agniAlice = "agni_${"a".repeat(64)}"
        val agniBob = "agni_${"b".repeat(64)}"
        val osgridAlice = "osgrid_${"c".repeat(64)}"

        val entryA = TrackJournalEntry(
            id = "t-a",
            title = "Agni Alice Song",
            station = "SL Radio",
            streamUrl = "https://radio.example/agni-a.mp3",
            recordedAtMs = 1_700_000_100_000L,
            parcelName = "Alice Club",
            regionName = "Agni Region",
        )
        val entryB = TrackJournalEntry(
            id = "t-b",
            title = "Agni Bob Song",
            station = "Bob FM",
            streamUrl = "https://radio.example/agni-b.mp3",
            recordedAtMs = 1_700_000_200_000L,
            parcelName = "Bob Club",
            regionName = "Agni Region 2",
        )
        val entryOs = TrackJournalEntry(
            id = "t-os",
            title = "OSGrid Song",
            station = "OS Radio",
            streamUrl = "https://radio.example/os.mp3",
            recordedAtMs = 1_700_000_300_000L,
            parcelName = "OS Parcel",
            regionName = "OS Region",
        )

        // Blank scopes and grid keys are rejected safely.
        assertFalse(store.save("   ", listOf(entryA)))
        assertTrue(store.load("   ").isEmpty())
        assertFalse(store.clearAccount("   "))
        assertEquals(0, store.clearGrid("   "))

        assertTrue(store.save(agniAlice, listOf(entryA)))
        assertTrue(store.save(agniBob, listOf(entryB)))
        assertTrue(store.save(osgridAlice, listOf(entryOs)))

        assertFalse(File(store.accountDirectory(agniAlice), TrackJournalStore.JOURNAL_FILE_NAME + ".tmp").exists())
        assertEquals(listOf(entryA), store.load(agniAlice))
        assertEquals(listOf(entryB), store.load(agniBob))
        assertEquals(listOf(entryOs), store.load(osgridAlice))

        // Per-grid byte metrics aggregate accounts under each grid.
        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) > 0L)
        assertTrue((perGrid["osgrid"] ?: 0L) > 0L)
        assertEquals((perGrid["agni"] ?: 0L) + (perGrid["osgrid"] ?: 0L), store.totalBytesOnDisk())

        // Corrupt JSON fails closed.
        store.journalFile(agniBob).writeText("{not valid json", Charsets.UTF_8)
        assertTrue(store.load(agniBob).isEmpty())
        assertTrue(store.save(agniBob, listOf(entryB)))

        // clearAccount removes only the targeted account.
        assertTrue(store.clearAccount(agniAlice))
        assertTrue(store.load(agniAlice).isEmpty())
        assertFalse(store.accountDirectory(agniAlice).exists())
        assertEquals(listOf(entryB), store.load(agniBob))
        assertEquals(listOf(entryOs), store.load(osgridAlice))

        // clearGrid removes all remaining accounts on agni without touching osgrid.
        assertEquals(1, store.clearGrid("agni"))
        assertTrue(store.load(agniBob).isEmpty())
        assertEquals(listOf(entryOs), store.load(osgridAlice))
        assertFalse(store.perGridBytesOnDisk().containsKey("agni"))

        // clearAllGrids removes everything.
        assertEquals(1, store.clearAllGrids())
        assertTrue(store.load(osgridAlice).isEmpty())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun appendTrackDeduplicatesConsecutiveSameTitleOnSameStreamAndAllowsDifferentStreamOrNonConsecutive() {
        var journal = emptyList<TrackJournalEntry>()
        journal = StreamLibraryCodec.appendTrack(
            journal = journal,
            title = "Track A",
            station = null,
            streamUrl = "https://radio.example/a.mp3",
            recordedAtMs = 1_000L,
            parcelName = "Club A",
            regionName = "Region A",
            idGenerator = { "id-1" },
        )
        // Consecutive duplicate on same URL with new station enriches station without adding duplicate.
        journal = StreamLibraryCodec.appendTrack(
            journal = journal,
            title = "Track A",
            station = "Station A",
            streamUrl = "https://radio.example/a.mp3",
            recordedAtMs = 2_000L,
            parcelName = "Club A",
            regionName = "Region A",
            idGenerator = { "id-2" },
        )
        assertEquals(1, journal.size)
        assertEquals("id-1", journal[0].id)
        assertEquals("Station A", journal[0].station)

        // Same title on a DIFFERENT stream URL is recorded.
        journal = StreamLibraryCodec.appendTrack(
            journal = journal,
            title = "Track A",
            station = "Station B",
            streamUrl = "https://radio.example/b.mp3",
            recordedAtMs = 3_000L,
            parcelName = "Club B",
            regionName = "Region B",
            idGenerator = { "id-3" },
        )
        assertEquals(2, journal.size)
        assertEquals("id-3", journal[0].id)

        // Blank title is ignored.
        journal = StreamLibraryCodec.appendTrack(
            journal = journal,
            title = "   ",
            station = "Station B",
            streamUrl = "https://radio.example/b.mp3",
            recordedAtMs = 4_000L,
            parcelName = null,
            regionName = null,
            idGenerator = { "id-4" },
        )
        assertEquals(2, journal.size)
    }

    @Test
    fun appendTrackEvictsOldestEntriesBeyond200Cap() {
        var journal = emptyList<TrackJournalEntry>()
        for (i in 1..205) {
            journal = StreamLibraryCodec.appendTrack(
                journal = journal,
                title = "Track $i",
                station = "DJ Station",
                streamUrl = "https://radio.example/live.mp3",
                recordedAtMs = i * 1_000L,
                parcelName = null,
                regionName = null,
                idGenerator = { "id-$i" },
            )
        }
        assertEquals(StreamLibraryCodec.MAX_JOURNAL_ENTRIES, journal.size)
        assertEquals("Track 205", journal.first().title)
        assertEquals("Track 6", journal.last().title)
    }

    @Test
    fun decodeFiltersOutInvalidAndNonPublicBookmarkUrls() {
        val raw = """
            {
              "schemaVersion": 1,
              "trackJournal": [],
              "bookmarks": [
                {"id": "ok", "label": "Valid", "url": "https://radio.example/live.mp3", "createdAtMs": 1000},
                {"id": "loopback", "label": "Local", "url": "http://127.0.0.1:8000/stream", "createdAtMs": 1001},
                {"id": "localhost", "label": "Localhost", "url": "http://localhost/live", "createdAtMs": 1002},
                {"id": "private", "label": "LAN", "url": "http://192.168.1.5/live", "createdAtMs": 1003},
                {"id": "ftp", "label": "FTP", "url": "ftp://radio.example/file.mp3", "createdAtMs": 1004}
              ]
            }
        """.trimIndent()

        val decoded = StreamLibraryCodec.decode(raw)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.bookmarks.size)
        assertEquals("ok", decoded.bookmarks[0].id)
    }

    @Test
    fun decodeToleratesUnknownKeysLegacyPayloadsAndPrettyPrintsWithTwoSpaces() {
        val legacyPayload = """
            {
              "schemaVersion": 1,
              "futureTopLevelKey": "ignored",
              "trackJournal": [
                {
                  "id": "track-legacy",
                  "title": "  Legacy Groove  ",
                  "station": null,
                  "streamUrl": "  https://radio.example/legacy.mp3  ",
                  "recordedAtMs": 1700000100000,
                  "parcelName": "   ",
                  "regionName": "OldRegion",
                  "extraTrackField": 42
                }
              ],
              "bookmarks": [
                {
                  "id": "bm-legacy",
                  "label": "  Legacy FM  ",
                  "url": "https://radio.example/legacy.mp3",
                  "createdAtMs": 1700000000000,
                  "lastPlayedAtMs": null,
                  "extraBookmarkField": true
                }
              ]
            }
        """.trimIndent()

        val decoded = StreamLibraryCodec.decode(legacyPayload)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.trackJournal.size)
        val track = decoded.trackJournal[0]
        assertEquals("track-legacy", track.id)
        assertEquals("Legacy Groove", track.title)
        assertNull(track.station)
        assertEquals("https://radio.example/legacy.mp3", track.streamUrl)
        assertEquals(1_700_000_100_000L, track.recordedAtMs)
        assertNull(track.parcelName)
        assertEquals("OldRegion", track.regionName)

        assertEquals(1, decoded.bookmarks.size)
        val bookmark = decoded.bookmarks[0]
        assertEquals("bm-legacy", bookmark.id)
        assertEquals("Legacy FM", bookmark.label)
        assertEquals("https://radio.example/legacy.mp3", bookmark.url)
        assertEquals(1_700_000_000_000L, bookmark.createdAtMs)
        assertNull(bookmark.lastPlayedAtMs)

        val encoded = StreamLibraryCodec.encode(decoded)
        assertTrue(encoded.contains("\n  \"schemaVersion\": 1"))
        assertFalse(encoded.contains("\"station\""))
        assertFalse(encoded.contains("\"lastPlayedAtMs\""))
    }

    @Test
    fun decodeSkipsMalformedJournalAndBookmarkEntriesWhilePreservingValidOnes() {
        val raw = """
            {
              "schemaVersion": 1,
              "trackJournal": [
                "not-an-object",
                {"id": "   ", "title": "Blank ID", "streamUrl": "https://radio.example/a.mp3", "recordedAtMs": 1000},
                {"id": "no-title", "title": "", "streamUrl": "https://radio.example/a.mp3", "recordedAtMs": 1000},
                {"id": "no-ts", "title": "Missing TS", "streamUrl": "https://radio.example/a.mp3"},
                {"id": "bad-ts", "title": "Bad TS", "streamUrl": "https://radio.example/a.mp3", "recordedAtMs": "oops"},
                {"id": "ok-track", "title": "Valid Track", "streamUrl": "https://radio.example/ok.mp3", "recordedAtMs": 12345}
              ],
              "bookmarks": [
                123,
                {"id": "", "label": "Blank ID", "url": "https://radio.example/ok.mp3", "createdAtMs": 1000},
                {"id": "no-label", "label": "   ", "url": "https://radio.example/ok.mp3", "createdAtMs": 1000},
                {"id": "no-ts", "label": "No TS", "url": "https://radio.example/ok.mp3"},
                {"id": "bad-ts", "label": "Bad TS", "url": "https://radio.example/ok.mp3", "createdAtMs": null},
                {
                  "id": "ok-bm",
                  "label": "Valid Bookmark",
                  "url": "https://radio.example/ok.mp3",
                  "createdAtMs": 2000,
                  "lastPlayedAtMs": "not-a-long"
                }
              ]
            }
        """.trimIndent()

        val decoded = StreamLibraryCodec.decode(raw)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.trackJournal.size)
        assertEquals("ok-track", decoded.trackJournal[0].id)
        assertEquals(1, decoded.bookmarks.size)
        assertEquals("ok-bm", decoded.bookmarks[0].id)
        assertNull(decoded.bookmarks[0].lastPlayedAtMs)
    }

    @Test
    fun trackJournalStoreReclaimBytesRemovesOldestJournalsFirstAndPrunesEmptyDirs() {
        val rootDir = File(tempFolder.root, "track_journal_reclaim")
        val store = TrackJournalStore(rootDir)

        val oldestScope = "agni_${"1".repeat(64)}"
        val middleScope = "agni_${"2".repeat(64)}"
        val newestScope = "osgrid_${"3".repeat(64)}"

        assertTrue(
            store.save(
                oldestScope,
                listOf(
                    TrackJournalEntry(
                        id = "old-1",
                        title = "Oldest Track",
                        streamUrl = "https://radio.example/old.mp3",
                        recordedAtMs = 1_700_000_100_000L,
                    ),
                ),
            ),
        )
        assertTrue(
            store.save(
                middleScope,
                listOf(
                    TrackJournalEntry(
                        id = "mid-1",
                        title = "Middle Track",
                        streamUrl = "https://radio.example/mid.mp3",
                        recordedAtMs = 1_700_000_200_000L,
                    ),
                ),
            ),
        )
        assertTrue(
            store.save(
                newestScope,
                listOf(
                    TrackJournalEntry(
                        id = "new-1",
                        title = "Newest Track",
                        streamUrl = "https://radio.example/new.mp3",
                        recordedAtMs = 1_700_000_300_000L,
                    ),
                ),
            ),
        )

        val oldestFile = store.journalFile(oldestScope)
        val middleFile = store.journalFile(middleScope)
        val newestFile = store.journalFile(newestScope)
        val _ = oldestFile.setLastModified(1_000L)
        val _ = middleFile.setLastModified(2_000L)
        val _ = newestFile.setLastModified(3_000L)

        val oldestSize = oldestFile.length()
        val middleSize = middleFile.length()
        val newestSize = newestFile.length()
        assertTrue(oldestSize > 0L && middleSize > 0L && newestSize > 0L)

        // Non-positive request is a no-op.
        val zeroRes = store.reclaimBytes(0L)
        assertEquals(0, zeroRes.filesRemoved)
        assertEquals(0L, zeroRes.bytesFreed)

        // Requesting oldestSize reclaims only the oldest journal and prunes its empty account directory.
        val firstRes = store.reclaimBytes(oldestSize)
        assertEquals(1, firstRes.filesRemoved)
        assertEquals(oldestSize, firstRes.bytesFreed)
        assertFalse("Oldest journal should be deleted", oldestFile.exists())
        assertFalse("Empty account directory should be pruned", store.accountDirectory(oldestScope).exists())
        assertTrue("Middle journal must survive", middleFile.exists())
        assertTrue("Newest journal must survive", newestFile.exists())
        assertEquals(middleSize + newestSize, store.totalBytesOnDisk())

        // Requesting more than remaining bytes reclaims middle and newest journals and prunes both directories.
        val secondRes = store.reclaimBytes(1_000_000L)
        assertEquals(2, secondRes.filesRemoved)
        assertEquals(middleSize + newestSize, secondRes.bytesFreed)
        assertFalse(store.accountDirectory(middleScope).exists())
        assertFalse(store.accountDirectory(newestScope).exists())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun trackJournalStoreReclaimBytesInvokesCallbackOutsideLockAndFencesStaleSaves() {
        val rootDir = File(tempFolder.root, "track_journal_reclaim_fence")
        val store = TrackJournalStore(rootDir)

        val oldestScope = "agni_${"a".repeat(64)}"
        val newestScope = "agni_${"b".repeat(64)}"
        val oldestEntries = listOf(
            TrackJournalEntry(
                id = "old-track",
                title = "Old Track",
                streamUrl = "https://radio.example/old.mp3",
                recordedAtMs = 1_700_000_100_000L,
            ),
        )
        val newestEntries = listOf(
            TrackJournalEntry(
                id = "new-track",
                title = "New Track",
                streamUrl = "https://radio.example/new.mp3",
                recordedAtMs = 1_700_000_200_000L,
            ),
        )

        assertTrue(store.save(oldestScope, oldestEntries))
        assertTrue(store.save(newestScope, newestEntries))
        val oldestFile = store.journalFile(oldestScope)
        val newestFile = store.journalFile(newestScope)
        val _ = oldestFile.setLastModified(1_000L)
        val _ = newestFile.setLastModified(2_000L)
        val oldestSize = oldestFile.length()

        val epochBeforeOldest = store.reclamationEpoch(oldestScope)
        val epochBeforeNewest = store.reclamationEpoch(newestScope)
        assertEquals(0L, epochBeforeOldest)
        assertEquals(0L, epochBeforeNewest)

        val reclaimedScopes = ArrayList<String>()
        var lockReleasedDuringCallback = false
        val res = store.reclaimBytes(oldestSize) { reclaimedScope ->
            val _ = reclaimedScopes.add(reclaimedScope)
            // Verify TrackJournalStore.lock is NOT held by acquiring it on a worker thread.
            var workerObservedEpoch = -1L
            val worker = Thread {
                workerObservedEpoch = store.reclamationEpoch(reclaimedScope)
            }
            worker.start()
            worker.join(2_000L)
            lockReleasedDuringCallback = !worker.isAlive && workerObservedEpoch == epochBeforeOldest + 1L
        }

        assertEquals(1, res.filesRemoved)
        assertEquals(listOf(TrackJournalStore.sanitizeScope(oldestScope)), reclaimedScopes)
        assertTrue("onAccountReclaimed must execute after TrackJournalStore.lock is released", lockReleasedDuringCallback)
        assertEquals(epochBeforeOldest + 1L, store.reclamationEpoch(oldestScope))
        assertEquals(epochBeforeNewest, store.reclamationEpoch(newestScope))

        // A stale save carrying the pre-reclamation epoch must be rejected and leave disk deleted.
        assertFalse(
            store.save(
                accountScope = oldestScope,
                entries = oldestEntries,
                expectedReclamationEpoch = epochBeforeOldest,
            ),
        )
        assertFalse("Stale save must not resurrect reclaimed journal.json", oldestFile.exists())

        // A fresh save carrying the post-reclamation epoch succeeds cleanly.
        assertTrue(
            store.save(
                accountScope = oldestScope,
                entries = oldestEntries,
                expectedReclamationEpoch = store.reclamationEpoch(oldestScope),
            ),
        )
        assertTrue(oldestFile.isFile)

        // Unreclaimed account's epoch was not disturbed, so its in-flight save still succeeds.
        assertTrue(
            store.save(
                accountScope = newestScope,
                entries = newestEntries,
                expectedReclamationEpoch = epochBeforeNewest,
            ),
        )
    }
}
