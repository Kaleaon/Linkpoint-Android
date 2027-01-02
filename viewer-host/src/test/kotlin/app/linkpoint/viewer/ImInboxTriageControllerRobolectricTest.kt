package app.linkpoint.viewer

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.ImInboxTriageStore
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ImInboxTriageControllerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun newTempStore(tag: String): ImInboxTriageStore {
        val dir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "triage-$tag-${UUID.randomUUID()}")
        val _ = dir.mkdirs()
        return ImInboxTriageStore(dir)
    }

    @Test
    fun accountIsolationAndLogoutRestorePreservePerAccountState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("isolation")
        val nowMs = 1_700_000_000_000L
        val scheduled = mutableListOf<Pair<String, UUID>>()
        val cancelled = mutableListOf<Pair<String, UUID>>()

        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, snooze, _ ->
                val _ = scheduled.add(snooze.accountScope to snooze.peerId)
                true
            },
            cancelAlarm = { _, scope, peerId, _ -> val _ = cancelled.add(scope to peerId) },
        )

        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()

        controller.bindAccount("agni_account_a")
        assertTrue(controller.togglePin(peerA))
        val snoozeA = controller.snoozeThread(
            peerId = peerA,
            peerName = "Alice",
            preview = "See you at 6",
            snoozeUntilMs = nowMs + 3_600_000L,
        )
        assertNotNull(snoozeA)
        val bookmarkA = ImMessageBookmark(
            id = ImMessageBookmark.computeId(peerA, peerA, nowMs, "Meet at secondlife://Ahern/128/128/24"),
            peerId = peerA,
            peerName = "Alice",
            senderId = peerA,
            senderName = "Alice",
            bodyText = "Meet at secondlife://Ahern/128/128/24",
            timestampMs = nowMs,
            savedAtMs = nowMs,
            slurl = "secondlife://Ahern/128/128/24",
        )
        assertTrue(controller.toggleBookmark(bookmarkA))
        assertEquals(1, controller.state.value.pinnedThreads.size)
        assertEquals(1, controller.state.value.snoozedThreads.size)
        assertEquals(1, controller.state.value.bookmarks.size)

        // Switching to account B isolates all triage state.
        controller.bindAccount("agni_account_b")
        assertTrue(controller.state.value.isEmpty)
        assertTrue(controller.togglePin(peerB))
        assertTrue(controller.state.value.isPinned(peerB))
        assertFalse(controller.state.value.isPinned(peerA))

        // Logout clears in-memory state without wiping persisted files.
        controller.clearSessionState()
        assertTrue(controller.state.value.isEmpty)

        // Re-binding account A restores all pins, snoozes, and bookmarks.
        controller.bindAccount("agni_account_a")
        assertTrue(controller.state.value.isPinned(peerA))
        assertFalse(controller.state.value.isPinned(peerB))
        assertEquals(1, controller.state.value.snoozedThreads.size)
        assertEquals(1, controller.state.value.bookmarks.size)
        assertEquals("secondlife://Ahern/128/128/24", controller.state.value.bookmarks.single().slurl)
    }

    @Test
    fun incomingImWakesSnoozedThreadOnlyWhenNewerThanSnoozedAt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("wake")
        val nowMs = 1_700_000_000_000L
        val cancelled = mutableListOf<UUID>()
        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, _, _ -> true },
            cancelAlarm = { _, _, peerId, _ -> val _ = cancelled.add(peerId) },
        )

        val peerA = UUID.randomUUID()
        controller.bindAccount("agni_wake_test")
        val _ = controller.snoozeThread(
            peerId = peerA,
            peerName = "Alice",
            preview = "Ping later",
            snoozeUntilMs = nowMs + 3_600_000L,
        )
        assertTrue(peerA in controller.state.value.snoozedThreads)

        // Older or equal timestamp (e.g. history replay) must NOT wake the snoozed thread.
        assertFalse(controller.onIncomingIm(peerA, nowMs - 1_000L))
        assertFalse(controller.onIncomingIm(peerA, nowMs))
        assertTrue(peerA in controller.state.value.snoozedThreads)
        assertTrue(cancelled.isEmpty())

        // Newer incoming IM automatically wakes the thread and cancels its alarm.
        assertTrue(controller.onIncomingIm(peerA, nowMs + 5_000L))
        assertFalse(peerA in controller.state.value.snoozedThreads)
        assertEquals(listOf(peerA), cancelled)
    }

    @Test
    fun expireDueSnoozesRemovesOnlyElapsedDeadlines() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("expire")
        var nowMs = 1_700_000_000_000L
        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, _, _ -> true },
            cancelAlarm = { _, _, _, _ -> },
        )
        val peerSoon = UUID.randomUUID()
        val peerLater = UUID.randomUUID()
        controller.bindAccount("agni_expire_test")
        val _ = controller.snoozeThread(peerSoon, "Soon", "Hello", nowMs + 10_000L)
        val _ = controller.snoozeThread(peerLater, "Later", "World", nowMs + 100_000L)

        nowMs += 20_000L
        val expired = controller.expireDueSnoozes(nowMs)
        assertEquals(listOf(peerSoon), expired)
        assertFalse(peerSoon in controller.state.value.snoozedThreads)
        assertTrue(peerLater in controller.state.value.snoozedThreads)
    }

    @Test
    fun schedulerSchedulesAlarmAndSupportsBootReschedule() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)

        val peerId = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Alice",
            preview = "Check parcel",
            snoozeUntilMs = nowMs + 3_600_000L,
            snoozedAtMs = nowMs,
            accountScope = "agni_sched",
        )

        // Persist in default store so rescheduleAllFutureSnoozes can discover it.
        val store = ImSnoozeReminderScheduler.defaultStore(context)
        val _ = store.snoozeThread("agni_sched", snooze)
        val _ = ImSnoozeReminderScheduler.schedule(context, snooze, nowMs = nowMs)

        assertTrue(
            "Expected an alarm to be scheduled for the snoozed IM thread",
            shadowAlarm.scheduledAlarms.isNotEmpty(),
        )
        assertTrue(ImSnoozeReminderScheduler.hasFutureSnoozes(context, nowMs))
        val rescheduled = ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(context, nowMs)
        assertTrue(rescheduled >= 1)

        // Clean up persisted test data.
        val _ = store.unsnoozeThread("agni_sched", peerId)
        ImSnoozeReminderScheduler.cancel(context, "agni_sched", peerId, nowMs)
    }

    @Test
    fun trimMemoryDehydratesBookmarksAndRehydratesOnDemandWithoutLosingSnoozes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("trim_memory")
        val nowMs = 1_700_000_000_000L
        val cancelled = mutableListOf<Pair<String, UUID>>()
        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, _, _ -> true },
            cancelAlarm = { _, scope, peerId, _ -> val _ = cancelled.add(scope to peerId) },
        )

        val peerA = UUID.randomUUID()
        val bookmark = ImMessageBookmark(
            id = "bm-trim-1",
            peerId = peerA,
            peerName = "Alice",
            senderId = peerA,
            senderName = "Alice",
            bodyText = "Important note",
            timestampMs = nowMs,
            savedAtMs = nowMs,
        )

        controller.bindAccount("agni_trim")
        assertTrue(controller.togglePin(peerA))
        assertNotNull(controller.snoozeThread(peerA, "Alice", "Ping", nowMs + 3_600_000L))
        assertTrue(controller.toggleBookmark(bookmark))
        assertEquals(1, controller.state.value.bookmarks.size)

        // Non-aggressive trim preserves in-memory bookmarks.
        controller.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(1, controller.state.value.bookmarks.size)

        // Aggressive trim dehydrates bookmarks while keeping pins, snoozes, and active alarms intact.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.bookmarks.isEmpty())
        assertTrue(controller.state.value.isPinned(peerA))
        assertEquals(1, controller.state.value.snoozedThreads.size)
        assertTrue(cancelled.isEmpty())

        // On-demand access rehydrates bookmarks from disk transparently.
        assertTrue(controller.isBookmarked(bookmark.id))
        assertEquals(1, controller.state.value.bookmarks.size)
        assertEquals(1, controller.state.value.snoozedThreads.size)
    }

    @Test
    fun clearAccountAndClearGridCancelPendingSnoozeAlarmsAndDeleteStorage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("clear_lifecycle")
        val nowMs = 1_700_000_000_000L
        val cancelled = mutableListOf<Pair<String, UUID>>()
        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, _, _ -> true },
            cancelAlarm = { _, scope, peerId, _ -> val _ = cancelled.add(scope to peerId) },
        )

        val scopeAgniA = "agni_${"a".repeat(64)}"
        val scopeAgniB = "agni_${"b".repeat(64)}"
        val scopeAditi = "aditi_${"c".repeat(64)}"
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val peerC = UUID.randomUUID()

        controller.bindAccount(scopeAgniA)
        assertNotNull(controller.snoozeThread(peerA, "Alice", "Snooze A", nowMs + 3_600_000L))
        controller.bindAccount(scopeAgniB)
        assertNotNull(controller.snoozeThread(peerB, "Bob", "Snooze B", nowMs + 3_600_000L))
        controller.bindAccount(scopeAditi)
        assertNotNull(controller.snoozeThread(peerC, "Cara", "Snooze C", nowMs + 3_600_000L))

        // clearAccount cancels alarms and deletes storage for the target account only.
        assertTrue(controller.clearAccount(scopeAgniA))
        assertTrue((ImInboxTriageStore.sanitizeScope(scopeAgniA) to peerA) in cancelled)
        assertTrue(store.load(scopeAgniA).isEmpty)
        assertFalse(store.load(scopeAgniB).isEmpty)

        // clearGrid cancels alarms and deletes storage for all remaining accounts on agni.
        controller.bindAccount(scopeAgniB)
        val removed = controller.clearGrid("agni")
        assertTrue(removed >= 1)
        assertTrue((ImInboxTriageStore.sanitizeScope(scopeAgniB) to peerB) in cancelled)
        assertTrue(controller.state.value.isEmpty)
        assertTrue(store.load(scopeAgniB).isEmpty)
        assertFalse(store.load(scopeAditi).isEmpty)
    }
}
