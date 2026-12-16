package app.linkpoint.viewer.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerUriRouteTarget
import app.linkpoint.viewer.ViewerUriRouter
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.EventReminderReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class EventCalendarAndReminderTest {
    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
    }

    @Test
    fun buildCalendarInsertIntentEncodesUtcTimestampsAndDualSlurls() {
        val dateUtcSec = 1_800_000_000L
        val info = EventDirectoryInfo(
            eventId = 4242L,
            creator = "DJ Nova",
            name = "Sunset Jazz Concert",
            category = "Live Music",
            description = "Live sax and piano on the pier.",
            date = "2027-01-15 08:00:00",
            dateUtc = dateUtcSec,
            durationMinutes = 90L,
            cover = 1L,
            amount = 50L,
            simName = "Jazz Bay",
            globalX = 256.0 * 1000 + 120.4,
            globalY = 256.0 * 1000 + 45.8,
            globalZ = 32.0,
            eventFlags = 0L,
        )

        val draft = EventCalendarIntents.fromEventDirectoryInfo(info)
        val intent = EventCalendarIntents.buildCalendarInsertIntent(draft)

        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertEquals(dateUtcSec * 1_000L, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1L))
        assertEquals(
            dateUtcSec * 1_000L + 90L * 60_000L,
            intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1L),
        )
        assertEquals("Sunset Jazz Concert", intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals("Jazz Bay (120, 45, 32)", intent.getStringExtra(CalendarContract.Events.EVENT_LOCATION))

        val description = intent.getStringExtra(CalendarContract.Events.DESCRIPTION).orEmpty()
        assertTrue(description.contains("https://maps.secondlife.com/secondlife/Jazz%20Bay/120/45/32"))
        assertTrue(description.contains("secondlife://Jazz%20Bay/120/45/32"))
        assertTrue(description.contains("Live sax and piano on the pier."))
    }

    @Test
    fun openNativeCalendarFallsBackToIcsWhenNoCalendarAppInstalled() = kotlinx.coroutines.runBlocking {
        val draft = EventCalendarIntents.fromManualEvent(
            title = "Grid Meetup",
            startAt = Instant.parse("2027-02-01T20:00:00Z"),
            durationMinutes = 60L,
            where = "secondlife://SandBox%20Island/128/128/25",
            details = "Bring builds",
        )
        var fallbackFileName: String? = null
        var fallbackIcs: String? = null

        val usedNative = EventCalendarIntents.openNativeCalendarOrFallbackIcs(
            context = app,
            draft = draft,
            fallbackIcs = { _, name, ics ->
                fallbackFileName = name
                fallbackIcs = ics
                Result.success(Unit)
            },
        )

        assertFalse(usedNative)
        assertEquals("Grid-Meetup.ics", fallbackFileName)
        assertTrue(fallbackIcs.orEmpty().contains("BEGIN:VCALENDAR"))
        assertTrue(fallbackIcs.orEmpty().contains("SUMMARY:Grid Meetup"))
    }

    @Test
    fun fromGroupNoticeExtractsSlurlAndDualUrls() {
        val notice = GroupNotice(
            id = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
            groupName = "SL Jazz Club",
            senderName = "Host Resident",
            subject = "Live Show 2027-03-10 19:00 UTC",
            body = "Join us at secondlife://Blue%20Note/64/192/28 for live music!",
            timestampMs = 1_700_000_000_000L,
        )

        val draft = EventCalendarIntents.fromGroupNotice(
            notice = notice,
            defaultZone = ZoneOffset.UTC,
            now = Instant.parse("2027-03-01T00:00:00Z"),
        )

        assertEquals("notice_11111111-2222-3333-4444-555555555555", draft.id)
        assertEquals("Blue Note", draft.regionName)
        assertEquals(64, draft.localX)
        assertEquals(192, draft.localY)
        assertEquals(28, draft.localZ)
        assertEquals("secondlife://Blue%20Note/64/192/28", draft.slurl)
        assertEquals("https://maps.secondlife.com/secondlife/Blue%20Note/64/192/28", draft.webSlurl)
        assertEquals(Instant.parse("2027-03-10T19:00:00Z").toEpochMilli(), draft.startTimeUtcMs)
    }

    @Test
    fun reminderPersistenceSchedulingCancellationAndSnoozeWorkEndToEnd() {
        val nowMs = 1_800_000_000_000L
        val startMs = nowMs + 2L * 60L * 60_000L
        val draft = EventCalendarIntents.fromManualEvent(
            title = "Rooftop DJ Set",
            startAt = Instant.ofEpochMilli(startMs),
            durationMinutes = 60L,
            where = "secondlife://Neon%20Plaza/100/200/35",
            details = "Electronic set",
            id = "event_9001",
        )
        val reminder = ScheduledEventReminder.fromDraft(draft, ReminderLeadTime.MINUTES_15, nowMs = nowMs)

        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val shadowAlarm = shadowOf(alarmManager)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val usedExact = EventReminderScheduler.scheduleReminder(app, reminder, nowMs = nowMs)
        assertFalse(usedExact)
        assertEquals(1, EventReminderStore.loadAll(app).size)
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
        assertEquals(startMs - 15L * 60_000L, shadowAlarm.scheduledAlarms.first().triggerAtMs)

        // Upgrade to exact alarm when system grants canScheduleExactAlarms()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val updated30 = ScheduledEventReminder.fromDraft(draft, ReminderLeadTime.MINUTES_30, nowMs = nowMs)
        val usedExactAfterGrant = EventReminderScheduler.scheduleReminder(app, updated30, nowMs = nowMs)
        assertTrue(usedExactAfterGrant)
        assertEquals(30, EventReminderStore.findById(app, "event_9001")?.leadTimeMinutes)

        // Snooze 10 minutes
        val snoozed = EventReminderScheduler.snoozeReminder(app, "event_9001", snoozeMinutes = 10, nowMs = nowMs)
        assertNotNull(snoozed)
        assertEquals(nowMs + 10L * 60_000L, snoozed?.triggerAtUtcMs)

        // Cancel removes from store and cancels alarm
        EventReminderScheduler.cancelReminder(app, "event_9001")
        assertNull(EventReminderStore.findById(app, "event_9001"))
        assertTrue(EventReminderStore.loadAll(app).isEmpty())
    }

    @Test
    fun bootReceiverReschedulesFutureRemindersAndPrunesExpiredOnes() {
        val nowMs = System.currentTimeMillis()
        val expired = ScheduledEventReminder(
            id = "expired_1",
            title = "Past Event",
            regionName = "Old Region",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Old%20Region/128/128/25",
            startTimeUtcMs = nowMs - 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs - 2L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs - 3L * 60L * 60_000L - 15L * 60_000L,
        )
        val future = ScheduledEventReminder(
            id = "future_2",
            title = "Upcoming Gala",
            regionName = "Grand Ballroom",
            localX = 128,
            localY = 128,
            localZ = 30,
            slurl = "secondlife://Grand%20Ballroom/128/128/30",
            startTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 5L * 60L * 60_000L,
            leadTimeMinutes = 30,
            triggerAtUtcMs = nowMs + 3L * 60L * 60_000L + 30L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, expired)
        val _ = EventReminderStore.upsert(app, future)

        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val shadowAlarm = shadowOf(alarmManager)
        assertTrue(shadowAlarm.scheduledAlarms.isEmpty())

        EventReminderBootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))

        val remaining = EventReminderStore.loadAll(app)
        assertEquals(listOf("future_2"), remaining.map { it.id })
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
    }

    @Test
    fun exactAlarmSchedulingOnApi29And30SucceedsWithoutSpecialPermission() {
        val nowMs = 1_800_000_000_000L
        val startMs = nowMs + 2L * 60L * 60_000L
        val draft = EventCalendarIntents.fromManualEvent(
            title = "Legacy Exact Alarm Party",
            startAt = Instant.ofEpochMilli(startMs),
            durationMinutes = 60L,
            where = "secondlife://Classic%20Plains/128/128/25",
            details = "API 29 and 30 exact alarm test",
            id = "event_api_29_30",
        )
        val reminder = ScheduledEventReminder.fromDraft(draft, ReminderLeadTime.MINUTES_15, nowMs = nowMs)

        // Even when API 31+ canScheduleExactAlarms() would report false, API 29 and 30 must schedule exact alarms.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertTrue(EventReminderScheduler.canScheduleExactAlarms(app, Build.VERSION_CODES.Q))
        assertTrue(EventReminderScheduler.canScheduleExactAlarms(app, Build.VERSION_CODES.R))

        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val shadowAlarm = shadowOf(alarmManager)

        val usedExactApi29 = EventReminderScheduler.scheduleReminder(
            context = app,
            reminder = reminder,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.Q,
        )
        assertTrue(usedExactApi29)
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
        assertTrue(shadowAlarm.scheduledAlarms.last().isAllowWhileIdle)
        assertEquals(0L, shadowAlarm.scheduledAlarms.last().windowLengthMs)

        val usedExactApi30 = EventReminderScheduler.scheduleReminder(
            context = app,
            reminder = reminder,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.R,
        )
        assertTrue(usedExactApi30)
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
        assertTrue(shadowAlarm.scheduledAlarms.last().isAllowWhileIdle)
        assertEquals(0L, shadowAlarm.scheduledAlarms.last().windowLengthMs)
    }

    @Test
    fun exactAlarmSettingsIntentScopesToPackageAndFallsBackSafely() {
        val expectedUri = Uri.fromParts("package", app.packageName, null)

        val api35Intent = EventReminderScheduler.buildExactAlarmSettingsIntent(app)
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, api35Intent.action)
        assertEquals(expectedUri, api35Intent.data)

        val api30Intent = EventReminderScheduler.buildExactAlarmSettingsIntent(app, Build.VERSION_CODES.R)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, api30Intent.action)
        assertEquals(expectedUri, api30Intent.data)

        // When no settings activity resolves on an OEM device, openExactAlarmSettings is a safe no-op.
        assertFalse(EventReminderScheduler.openExactAlarmSettings(app))

        // When only ACTION_APPLICATION_DETAILS_SETTINGS resolves, openExactAlarmSettings falls back to it.
        val shadowPm = shadowOf(app.packageManager)
        val fallbackComponent = ComponentName("com.android.settings", "com.android.settings.AppDetails")
        val activityInfo = ActivityInfo().apply {
            packageName = fallbackComponent.packageName
            name = fallbackComponent.className
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        shadowPm.addIntentFilterForActivity(
            fallbackComponent,
            IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("package")
            },
        )
        assertTrue(EventReminderScheduler.openExactAlarmSettings(app))
        val launched = shadowOf(app).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launched.action)
        assertEquals(expectedUri, launched.data)
    }

    @Test
    fun bootReceiverUpgradesPendingRemindersOnExactAlarmPermissionStateChanged() {
        val nowMs = System.currentTimeMillis()
        val expired = ScheduledEventReminder(
            id = "expired_upgrade_1",
            title = "Past Concert",
            regionName = "Old Stage",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Old%20Stage/128/128/25",
            startTimeUtcMs = nowMs - 3L * 60L * 60_000L,
            endTimeUtcMs = nowMs - 2L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs - 3L * 60L * 60_000L - 15L * 60_000L,
        )
        val future = ScheduledEventReminder(
            id = "future_upgrade_2",
            title = "Skyline Symphony",
            regionName = "Skyline Isle",
            localX = 128,
            localY = 128,
            localZ = 30,
            slurl = "secondlife://Skyline%20Isle/128/128/30",
            startTimeUtcMs = nowMs + 4L * 60L * 60_000L,
            endTimeUtcMs = nowMs + 5L * 60L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 3L * 60L * 60_000L + 45L * 60_000L,
        )
        val _ = EventReminderStore.upsert(app, expired)

        // Schedule initially while exact alarms are denied on API 35.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(EventReminderScheduler.canScheduleExactAlarms(app))
        assertFalse(EventReminderScheduler.scheduleReminder(app, future, nowMs = nowMs))

        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val shadowAlarm = shadowOf(alarmManager)
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
        assertTrue(shadowAlarm.scheduledAlarms.first().isAllowWhileIdle)
        assertTrue(shadowAlarm.scheduledAlarms.first().windowLengthMs != 0L)

        // Clear recorded alarms, grant exact-alarm permission, and deliver system broadcast.
        shadowAlarm.scheduledAlarms.clear()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(EventReminderScheduler.canScheduleExactAlarms(app))

        EventReminderBootReceiver().onReceive(
            app,
            Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
        )

        val remaining = EventReminderStore.loadAll(app)
        assertEquals(listOf("future_upgrade_2"), remaining.map { it.id })
        assertEquals(1, shadowAlarm.scheduledAlarms.size)
        assertTrue(shadowAlarm.scheduledAlarms.first().isAllowWhileIdle)
        assertEquals(0L, shadowAlarm.scheduledAlarms.first().windowLengthMs)
        assertEquals(future.triggerAtUtcMs, shadowAlarm.scheduledAlarms.first().triggerAtMs)
    }

    @Test
    fun reminderNotificationPostsOnEventRemindersChannelAndRoutesTeleportNowThroughViewerUriRouter() {
        val shadowApp = shadowOf(app)
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val nowMs = System.currentTimeMillis()
        val reminder = ScheduledEventReminder(
            id = "event_777",
            title = "Midnight Concert",
            regionName = "Music Island",
            localX = 90,
            localY = 140,
            localZ = 22,
            slurl = "secondlife://Music%20Island/90/140/22",
            startTimeUtcMs = nowMs + 15L * 60_000L,
            endTimeUtcMs = nowMs + 75L * 60_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs,
        )
        val _ = EventReminderStore.upsert(app, reminder)

        val receiverIntent = Intent(app, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            putExtra(EventReminderReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        EventReminderReceiver().onReceive(app, receiverIntent)

        val nm = app.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        assertEquals(1, shadowNm.allNotifications.size)
        val posted = shadowNm.allNotifications.first()
        assertEquals(
            BackgroundNotificationChannel.EVENT_REMINDERS.versionedChannelId(1),
            posted.channelId,
        )
        assertEquals(2, posted.actions.size)

        // Verify Teleport Now PendingIntent targets MainActivity with ACTION_VIEW + SLURL
        val teleportAction = posted.actions[0]
        val teleportIntent = shadowOf(teleportAction.actionIntent).savedIntent
        assertEquals(Intent.ACTION_VIEW, teleportIntent.action)
        assertEquals(MainActivity::class.java.name, teleportIntent.component?.className)
        assertEquals("secondlife://Music%20Island/90/140/22", teleportIntent.dataString)

        // Verify Snooze 10 min PendingIntent targets EventReminderReceiver with ACTION_SNOOZE_REMINDER
        val snoozeAction = posted.actions[1]
        val snoozeIntent = shadowOf(snoozeAction.actionIntent).savedIntent
        assertEquals(EventReminderReceiver.ACTION_SNOOZE_REMINDER, snoozeIntent.action)
        assertEquals(reminder.id, snoozeIntent.getStringExtra(EventReminderReceiver.EXTRA_REMINDER_ID))

        // Verify ViewerUriRouter routes the Teleport Now SLURL to onConfirmTeleport when connected
        // and onDisconnectedTeleport when logged out.
        var confirmedDest: SlurlDestination? = null
        var disconnectedDest: SlurlDestination? = null
        var connected = true
        val router = ViewerUriRouter(
            object : ViewerUriRouteTarget {
                override val isConnected: Boolean get() = connected
                override val customGrids = emptyList<app.linkpoint.core.login.Grid>()
                override fun onRecordBreadcrumb(category: String, message: String) {}
                override fun onDisconnectedTeleport(destination: SlurlDestination, resolvedGridKey: String?) {
                    disconnectedDest = destination
                }
                override fun onConfirmTeleport(destination: SlurlDestination) {
                    confirmedDest = destination
                }
                override fun onOpenWorldMap(destination: SlurlDestination) {}
                override fun onOpenProfile(agentId: UUID) {}
                override fun onOpenIm(agentId: UUID) {}
                override fun onOpenGroupProfile(groupId: UUID) {}
                override fun onOpenGroupChat(groupId: UUID) {}
                override fun onOpenParcelInfo(parcelId: UUID) {}
                override fun onConfirmChatCommand(channel: Int, message: String) {}
                override fun onOpenWebUrlCaution(url: String, host: String, sourceLabel: String?) {}
            },
        )

        val slurl = requireNotNull(teleportIntent.dataString)
        assertTrue(router.route(slurl))
        assertEquals("Music Island", confirmedDest?.region)
        assertEquals(90, confirmedDest?.x)
        assertNull(disconnectedDest)

        connected = false
        assertTrue(router.route(slurl))
        assertEquals("Music Island", disconnectedDest?.region)
        assertEquals(140, disconnectedDest?.y)
    }
}
