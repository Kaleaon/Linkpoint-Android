package app.linkpoint.viewer

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
    fun clearAccountAndClearGridCancelAlarmsBeforeDeletingFilesAndResetMatchingState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = newTempStore("clear_order")
        val nowMs = 1_700_000_000_000L
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val peerOtherGrid = UUID.randomUUID()
        val events = mutableListOf<String>()

        val controller = ImInboxTriageController(
            appContext = context,
            store = store,
            clock = { nowMs },
            scheduleAlarm = { _, _, _ -> true },
            cancelAlarm = { _, _, _, _ -> },
            cancelAccountAlarms = { _, scope, _, triageStore ->
                val readableBeforeDelete = triageStore.load(scope).snoozedThreads.keys
                val _ = events.add("cancelAccount:$scope:${readableBeforeDelete.size}")
                readableBeforeDelete.size
            },
            cancelGridAlarms = { _, gridScope, _, triageStore ->
                val readableBeforeDelete = triageStore.loadAllPendingSnoozes()
                    .filter { ImInboxTriageStore.matchesGrid(it.accountScope, gridScope) }
                val _ = events.add("cancelGrid:$gridScope:${readableBeforeDelete.size}")
                readableBeforeDelete.size
            },
        )

        val scopeAgniA = "agni_1111111111111111"
        val scopeAgniB = "agni_2222222222222222"
        val scopeCustom = "customgrid_3333333333333333"

        controller.bindAccount(scopeAgniA)
        val _ = controller.togglePin(peerA)
        val _ = controller.snoozeThread(peerA, "Alice", "Hi", nowMs + 60_000L)

        controller.bindAccount(scopeAgniB)
        val _ = controller.snoozeThread(peerB, "Bob", "Yo", nowMs + 60_000L)

        controller.bindAccount(scopeCustom)
        val _ = controller.snoozeThread(peerOtherGrid, "Cara", "Hey", nowMs + 60_000L)

        // Bound to scopeCustom; clearing scopeAgniA must NOT clear scopeCustom's in-memory state.
        assertTrue(controller.clearAccount(scopeAgniA))
        assertEquals(listOf("cancelAccount:$scopeAgniA:1"), events)
        assertFalse(store.accountDirectory(scopeAgniA).exists())
        assertTrue(peerOtherGrid in controller.state.value.snoozedThreads)

        // Clearing customgrid while bound to scopeCustom cancels alarm before delete and resets state.
        assertEquals(1, controller.clearGrid("customgrid"))
        assertEquals(
            listOf("cancelAccount:$scopeAgniA:1", "cancelGrid:customgrid:1"),
            events,
        )
        assertFalse(store.accountDirectory(scopeCustom).exists())
        assertTrue(controller.state.value.isEmpty)

        // scopeAgniB remains untouched.
        assertTrue(store.accountDirectory(scopeAgniB).exists())
    }

    @Test
    fun schedulerCancelForAccountAndCancelForGridRemoveAlarmsAndPreventReschedule() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)
        val store = newTempStore("batch_cancel")
        val nowMs = System.currentTimeMillis()

        val peerAgni = UUID.randomUUID()
        val peerGridA = UUID.randomUUID()
        val peerGridB = UUID.randomUUID()
        val scopeAgni = "agni_aaaaaaaaaaaaaaaa"
        val scopeGridA = "osgrid_bbbbbbbbbbbbbbbb"
        val scopeGridB = "osgrid_cccccccccccccccc"

        val snoozeAgni = ImThreadSnooze(peerAgni, "AgniPeer", "Hi", nowMs + 3_600_000L, nowMs, accountScope = scopeAgni)
        val snoozeGridA = ImThreadSnooze(peerGridA, "GridPeerA", "Hey", nowMs + 3_600_000L, nowMs, accountScope = scopeGridA)
        val snoozeGridB = ImThreadSnooze(peerGridB, "GridPeerB", "Yo", nowMs + 3_600_000L, nowMs, accountScope = scopeGridB)

        val _ = store.snoozeThread(scopeAgni, snoozeAgni)
        val _ = store.snoozeThread(scopeGridA, snoozeGridA)
        val _ = store.snoozeThread(scopeGridB, snoozeGridB)
        val _ = ImSnoozeReminderScheduler.schedule(context, snoozeAgni, nowMs = nowMs)
        val _ = ImSnoozeReminderScheduler.schedule(context, snoozeGridA, nowMs = nowMs)
        val _ = ImSnoozeReminderScheduler.schedule(context, snoozeGridB, nowMs = nowMs)
        val scheduledBefore = shadowAlarm.scheduledAlarms.size
        assertTrue(scheduledBefore >= 3)

        // Cancel single account on agni before deleting its directory.
        assertEquals(1, ImSnoozeReminderScheduler.cancelForAccount(context, scopeAgni, nowMs = nowMs, store = store))
        assertTrue(store.clearAccount(scopeAgni))
        assertEquals(scheduledBefore - 1, shadowAlarm.scheduledAlarms.size)

        // Cancel entire osgrid before deleting its directories.
        assertEquals(2, ImSnoozeReminderScheduler.cancelForGrid(context, "osgrid", nowMs = nowMs, store = store))
        assertEquals(2, store.clearGrid("osgrid"))
        assertEquals(scheduledBefore - 3, shadowAlarm.scheduledAlarms.size)

        // Rescheduling after deletion schedules zero alarms.
        assertEquals(0, ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(context, nowMs = nowMs, store = store))
        assertFalse(ImSnoozeReminderScheduler.hasFutureSnoozes(context, nowMs = nowMs, store = store))
    }
}
