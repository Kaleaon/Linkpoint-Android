package app.linkpoint.viewer

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.ImInboxTriageStore
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.notifications.ImSnoozeReminderReceiver
import app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImInboxTriageControllerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager
    private var activeHostForTest: ViewerHost? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        activeHostForTest = null
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
            hostOrNullProvider = { activeHostForTest },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearNotificationState()
        val _ = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        activeHostForTest?.let { host ->
            host.logoutJob?.cancel()
            host.close()
        }
        activeHostForTest = null
        clearNotificationState()
        val _ = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun clearNotificationState() {
        nm.cancelAll()
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
    }

    private fun createReadableToneUri(name: String): String {
        val file = File(app.cacheDir, "$name.ogg")
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file.toURI().toString()
    }

    private fun createHost(): ViewerHost {
        val sp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(app, prefs).also { activeHostForTest = it }
    }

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

    @Test
    fun coldStartPrivacyShieldRedactsPeerNamePreviewAndDeepLinkDisplayName() {
        val sp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val _ = sp.edit().putBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, true).commit()
        assertNull("Precondition: cold start has no active ViewerHost", ViewerHostBridge.hostOrNull(app))

        val peerId = UUID.randomUUID()
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Secret Resident",
            preview = "Private meeting code 4242",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = "agni_cold_shield",
        )

        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        val posted = shadowOf(nm).getNotification(ImSnoozeReminderScheduler.notificationIdFor(snooze.accountScope, peerId))
        assertNotNull(posted)
        val title = posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse("Peer name must be redacted on cold start Privacy Shield", title.contains("Secret Resident"))
        assertFalse("Preview must be redacted on cold start Privacy Shield", text.contains("4242"))

        val launchIntent = shadowOf(posted.contentIntent).savedIntent
        val parsed = NotificationDeepLink.parseFromIntent(launchIntent)
        assertNotNull(parsed)
        assertEquals(NotificationDestination.PRIVATE_IM, parsed!!.destination)
        assertEquals(peerId, parsed.targetId)
        assertNull("Deep link displayName must be omitted when redacted", parsed.displayName)
        assertEquals("agni_cold_shield", parsed.accountScope)
    }

    @Test
    fun notifyPrivateImDisabledSuppressesDeliveryButReceiverStillUnsnoozesThread() = runBlocking {
        val prefs = Prefs(app)
        prefs.notifyPrivateIm = false

        val peerId = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()
        val scope = "agni_muted_im"
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Alice",
            preview = "Check this later",
            snoozeUntilMs = nowMs - 1_000L,
            snoozedAtMs = nowMs - 60_000L,
            accountScope = scope,
        )
        val store = ImSnoozeReminderScheduler.defaultStore(app)
        val _ = store.snoozeThread(scope, snooze)

        val alarmIntent = Intent(ImSnoozeReminderReceiver.ACTION_FIRE_IM_SNOOZE).apply {
            putExtra(ImSnoozeReminderReceiver.EXTRA_ACCOUNT_SCOPE, scope)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_ID, peerId.toString())
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_NAME, snooze.peerName)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PREVIEW, snooze.preview)
            putExtra(ImSnoozeReminderReceiver.EXTRA_SNOOZE_UNTIL_MS, snooze.snoozeUntilMs)
        }
        ImSnoozeReminderReceiver.handleSnoozeAlarmWork(app, alarmIntent)

        assertTrue("Notification must be suppressed when notifyPrivateIm is off", shadowOf(nm).allNotifications.isEmpty())
        assertFalse(
            "Expired snooze must still be unsnoozed when delivery is suppressed",
            peerId in store.load(scope).snoozedThreads,
        )
    }

    @Test
    fun busyDndSuppressesDeliveryButReceiverStillUnsnoozesThread() = runBlocking {
        val host = createHost()
        host.session.setDoNotDisturb(true)

        val peerId = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()
        val scope = host.activeAccountKey()
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Bob",
            preview = "Ping when free",
            snoozeUntilMs = nowMs - 1_000L,
            snoozedAtMs = nowMs - 60_000L,
            accountScope = scope,
        )
        val store = ImSnoozeReminderScheduler.defaultStore(app)
        val _ = store.snoozeThread(scope, snooze)

        val alarmIntent = Intent(ImSnoozeReminderReceiver.ACTION_FIRE_IM_SNOOZE).apply {
            putExtra(ImSnoozeReminderReceiver.EXTRA_ACCOUNT_SCOPE, scope)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_ID, peerId.toString())
            putExtra(ImSnoozeReminderReceiver.EXTRA_PEER_NAME, snooze.peerName)
            putExtra(ImSnoozeReminderReceiver.EXTRA_PREVIEW, snooze.preview)
            putExtra(ImSnoozeReminderReceiver.EXTRA_SNOOZE_UNTIL_MS, snooze.snoozeUntilMs)
        }
        ImSnoozeReminderReceiver.handleSnoozeAlarmWork(app, alarmIntent)

        assertTrue("Notification must be suppressed during Busy/DND", shadowOf(nm).allNotifications.isEmpty())
        assertFalse(
            "Expired snooze must still be unsnoozed during Busy/DND",
            peerId in store.load(scope).snoozedThreads,
        )
    }

    @Test
    fun foregroundDeliveryPostsSilentNotification() {
        val host = createHost()
        host.onActivityStarted()
        assertTrue("Precondition: host must be in foreground", host.appInForeground.value)

        val peerId = UUID.randomUUID()
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Carol",
            preview = "Are you around?",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = host.activeAccountKey(),
        )

        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        val posted = shadowOf(nm).getNotification(ImSnoozeReminderScheduler.notificationIdFor(snooze.accountScope, peerId))
        assertNotNull(posted)
        assertEquals(
            "Foreground snooze notification must set GROUP_ALERT_SUMMARY via setSilent(true)",
            Notification.GROUP_ALERT_SUMMARY,
            posted.groupAlertBehavior,
        )
    }

    @Test
    fun perAccountChannelGroupAndCustomToneCreatedOnColdStart() {
        val prefs = Prefs(app)
        val customTone = createReadableToneUri("snooze_alt_tone")
        val profile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Maya Linden",
            roleBadge = "Main",
            notificationToneUri = customTone,
            useDistinctNotificationGroup = true,
        )
        val _ = prefs.upsertSavedAccount(profile)
        val scope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        prefs.setAccountNotificationChannelRevision(scope, BackgroundNotificationChannel.PRIVATE_IM.channelId, 3)

        val peerId = UUID.randomUUID()
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Dana",
            preview = "Check the store",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = scope,
        )

        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, snooze))
        val expectedChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 3)
        val expectedGroupId = BackgroundNotificationChannel.accountGroupId(scope)
        val posted = shadowOf(nm).getNotification(ImSnoozeReminderScheduler.notificationIdFor(scope, peerId))
        assertNotNull(posted)
        assertEquals(expectedChannelId, posted.channelId)

        val channel = nm.getNotificationChannel(expectedChannelId)
        assertNotNull(channel)
        assertEquals(expectedGroupId, channel.group)
        assertEquals(customTone.toUri(), channel.sound)
        assertTrue(nm.notificationChannelGroups.any { it.id == expectedGroupId })
    }

    @Test
    fun blankScopeAndRemovedAccountFallBackToGlobalVersionedChannelAndGlobalTone() {
        val prefs = Prefs(app)
        val globalTone = createReadableToneUri("snooze_global_tone")
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, globalTone)
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId, 2)

        val peerBlank = UUID.randomUUID()
        val blankSnooze = ImThreadSnooze(
            peerId = peerBlank,
            peerName = "Eve",
            preview = "Legacy snooze",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = "",
        )
        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, blankSnooze))

        val expectedGlobalChannelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(2)
        val postedBlank = shadowOf(nm).getNotification(ImSnoozeReminderScheduler.notificationIdFor("", peerBlank))
        assertNotNull(postedBlank)
        assertEquals(expectedGlobalChannelId, postedBlank.channelId)
        val globalChannel = nm.getNotificationChannel(expectedGlobalChannelId)
        assertNotNull(globalChannel)
        assertNull(globalChannel.group)
        assertEquals(globalTone.toUri(), globalChannel.sound)

        val peerRemoved = UUID.randomUUID()
        val removedSnooze = ImThreadSnooze(
            peerId = peerRemoved,
            peerName = "Frank",
            preview = "Removed account snooze",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = "agni_deleted_account",
        )
        assertTrue(ImSnoozeReminderScheduler.deliverSnoozeNotification(app, removedSnooze))
        val postedRemoved = shadowOf(nm).getNotification(
            ImSnoozeReminderScheduler.notificationIdFor("agni_deleted_account", peerRemoved),
        )
        assertNotNull(postedRemoved)
        assertEquals(expectedGlobalChannelId, postedRemoved.channelId)
    }

    @Test
    fun crossAccountRlvaDoesNotSuppressOrRedactOtherAccountSnooze() {
        val prefs = Prefs(app)
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "AccountA Resident"
        val host = createHost()
        val activeScope = host.activeAccountKey()
        val otherScope = prefs.canonicalAccountScope(Grid.AGNI.key, "AccountB Resident")
        assertFalse(activeScope.equals(otherScope, ignoreCase = true))

        // Enable strict RLVa IM block + name hiding on Account A's active session.
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val collarId = UUID.randomUUID()
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@recvim=n")
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@shownames=n")

        val peerId = UUID.randomUUID()
        val sameAccountSnooze = ImThreadSnooze(
            peerId = peerId,
            peerName = "Grace",
            preview = "Blocked on Account A",
            snoozeUntilMs = System.currentTimeMillis() - 1_000L,
            snoozedAtMs = System.currentTimeMillis() - 60_000L,
            accountScope = activeScope,
        )
        assertFalse(
            "Active account's RLVa recvim=n must still block its own snooze",
            ImSnoozeReminderScheduler.deliverSnoozeNotification(app, sameAccountSnooze),
        )

        val otherAccountSnooze = sameAccountSnooze.copy(
            peerName = "Grace",
            preview = "Visible on Account B",
            accountScope = otherScope,
        )
        assertTrue(
            "Account A's RLVa rules must NOT block Account B's snooze",
            ImSnoozeReminderScheduler.deliverSnoozeNotification(app, otherAccountSnooze),
        )
        val posted = shadowOf(nm).getNotification(ImSnoozeReminderScheduler.notificationIdFor(otherScope, peerId))
        assertNotNull(posted)
        val title = posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Account A's RLVa shownames=n must NOT redact Account B's peerName", title.contains("Grace"))
        assertTrue("Account A's RLVa must NOT redact Account B's preview", text.contains("Visible on Account B"))
    }

    @Test
    fun notificationDeepLinkAccountScopeRoundTripAndCrossAccountTapOpensAccountSwitcher() {
        val peerId = UUID.randomUUID()
        val original = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerId,
            displayName = "Heidi",
            accountScope = "agni_account_b",
        )
        val extras = original.toExtrasMap()
        assertEquals("agni_account_b", extras[NotificationDeepLink.EXTRA_ACCOUNT_SCOPE])

        val intent = original.applyToIntent(Intent())
        assertEquals(original, NotificationDeepLink.parseFromIntent(intent))
        NotificationDeepLink.clearFromIntent(intent)
        assertNull(intent.getStringExtra(NotificationDeepLink.EXTRA_ACCOUNT_SCOPE))
        assertNull(NotificationDeepLink.parseFromIntent(intent))

        val prefs = Prefs(app)
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "AccountA Resident"
        val host = createHost()
        val activeScope = host.activeAccountKey()
        val otherScope = prefs.canonicalAccountScope(Grid.AGNI.key, "AccountB Resident")

        // Cross-account tap must NOT open imTarget in Account A; it must open the account switcher instead.
        host.handleNotificationDeepLink(
            NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Heidi",
                accountScope = otherScope,
            ),
        )
        assertNull("Cross-account deep link must not open imTarget in active session", host.imTarget.value)
        assertTrue("Cross-account deep link must open account switcher / alt monitor sheet", host.altMonitorSheetOpen.value)

        // Same-account tap routes directly to imTarget as expected.
        host.closeAltMonitorSheet()
        host.handleNotificationDeepLink(
            NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = peerId,
                displayName = "Heidi",
                accountScope = activeScope,
            ),
        )
        assertEquals(peerId to "Heidi", host.imTarget.value)
        assertFalse(host.altMonitorSheetOpen.value)
    }
}
