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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class ImInboxTriageStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripPreservesPinsSnoozesAndEscapedBookmarks() {
        val peerA = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val peerB = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val bookmarkId = ImMessageBookmark.computeId(peerA, peerA, 1_700_000_000_000L, "Price | L$450\nsecondlife://Caledon/128/128/25")
        val original = ImInboxTriageSnapshot(
            pinnedThreads = mapOf(peerA to 1_000L),
            snoozedThreads = mapOf(
                peerB to ImThreadSnooze(
                    peerId = peerB,
                    peerName = "Nyx | Thorne",
                    preview = "Final price is L$450\\net",
                    snoozeUntilMs = 2_000_000L,
                    snoozedAtMs = 1_500_000L,
                    deliveredAtMs = 0L,
                    accountScope = "agni_acc1",
                ),
            ),
            bookmarks = listOf(
                ImMessageBookmark(
                    id = bookmarkId,
                    peerId = peerA,
                    peerName = "Aria Vance",
                    senderId = peerA,
                    senderName = "Aria | Vance",
                    bodyText = "Price | L$450\nsecondlife://Caledon/128/128/25",
                    timestampMs = 1_700_000_000_000L,
                    savedAtMs = 1_700_000_050_000L,
                    slurl = "secondlife://Caledon/128/128/25",
                    isOutgoing = false,
                ),
            ),
        )

        val encoded = ImInboxTriageCodec.encode(original)
        val decoded = ImInboxTriageCodec.decode(encoded, accountScope = "agni_acc1")

        assertEquals(original.pinnedThreads, decoded.pinnedThreads)
        assertEquals(original.snoozedThreads, decoded.snoozedThreads)
        assertEquals(original.bookmarks, decoded.bookmarks)
    }

    @Test
    fun storeIsolatesAccountsAndPersistsAcrossReload() {
        val root = tempFolder.newFolder("triage")
        val store = ImInboxTriageStore(root)
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()

        val _ = store.setPinned("agni_alice", peerA, pinned = true, nowMs = 10_000L)
        val _ = store.snoozeThread(
            "agni_alice",
            ImThreadSnooze(
                peerId = peerB,
                peerName = "Bob",
                preview = "Check this out",
                snoozeUntilMs = 50_000L,
                snoozedAtMs = 10_000L,
            ),
        )
        val bookmark = ImMessageBookmark(
            id = ImMessageBookmark.computeId(peerA, peerA, 12_000L, "Meet at secondlife://Ahern/128/128/24"),
            peerId = peerA,
            peerName = "Alice",
            senderId = peerA,
            senderName = "Alice",
            bodyText = "Meet at secondlife://Ahern/128/128/24",
            timestampMs = 12_000L,
            savedAtMs = 15_000L,
            slurl = "secondlife://Ahern/128/128/24",
        )
        val (_, saved) = store.toggleBookmark("agni_alice", bookmark)
        assertTrue(saved)

        // Different account sees empty state.
        val otherAccount = store.load("agni_other")
        assertTrue(otherAccount.isEmpty)

        // Fresh store instance reads persisted state for agni_alice.
        val reloaded = ImInboxTriageStore(root).load("agni_alice")
        assertTrue(reloaded.isPinned(peerA))
        assertNotNull(reloaded.activeSnoozeFor(peerB, nowMs = 20_000L))
        assertNull(reloaded.activeSnoozeFor(peerB, nowMs = 60_000L))
        assertEquals(1, reloaded.bookmarks.size)
        assertEquals(bookmark.id, reloaded.bookmarks.first().id)

        // Toggle bookmark again removes it.
        val (afterRemove, stillSaved) = store.toggleBookmark("agni_alice", bookmark)
        assertFalse(stillSaved)
        assertTrue(afterRemove.bookmarks.isEmpty())
    }

    @Test
    fun pruneExpiredSnoozesRemovesOnlyElapsedEntries() {
        val store = ImInboxTriageStore(tempFolder.newFolder("triage_prune"))
        val expiredPeer = UUID.randomUUID()
        val futurePeer = UUID.randomUUID()

        val _ = store.snoozeThread(
            "agni_user",
            ImThreadSnooze(expiredPeer, "Expired", "Old", snoozeUntilMs = 1_000L, snoozedAtMs = 500L),
        )
        val _ = store.snoozeThread(
            "agni_user",
            ImThreadSnooze(futurePeer, "Future", "Later", snoozeUntilMs = 5_000L, snoozedAtMs = 500L),
        )

        val pruned = store.pruneExpiredSnoozes("agni_user", nowMs = 2_000L)
        assertFalse(expiredPeer in pruned.snoozedThreads)
        assertTrue(futurePeer in pruned.snoozedThreads)
    }

    @Test
    fun computeImSnoozeUntilMsHandlesAllPresets() {
        val zone = ZoneId.of("UTC")
        val noon = ZonedDateTime.of(2027, 1, 1, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

        assertEquals(noon + 3_600_000L, computeImSnoozeUntilMs(ImSnoozePreset.ONE_HOUR, noon, zone))
        assertEquals(noon + 3L * 3_600_000L, computeImSnoozeUntilMs(ImSnoozePreset.THREE_HOURS, noon, zone))

        val expectedTonight = ZonedDateTime.of(2027, 1, 1, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedTonight, computeImSnoozeUntilMs(ImSnoozePreset.TONIGHT, noon, zone))

        val expectedTomorrow = ZonedDateTime.of(2027, 1, 2, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedTomorrow, computeImSnoozeUntilMs(ImSnoozePreset.TOMORROW, noon, zone))
    }
}
