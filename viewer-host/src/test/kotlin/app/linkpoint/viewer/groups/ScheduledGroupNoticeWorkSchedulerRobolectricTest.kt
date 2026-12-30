package app.linkpoint.viewer.groups

import android.app.AlarmManager
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.ScheduledGroupNoticeReceiver
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class ScheduledGroupNoticeWorkSchedulerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var store: GroupNoticeComposerStore

    private val accountScope = "agni:officer"
    private val groupId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        store = GroupNoticeComposerStore(tempFolder.newFolder("sched_alarm_store"))
        EventReminderStore.clearAllForTesting(app)
        ScheduledGroupNoticeWorkScheduler.cancelOverrideForTest = null
        ScheduledGroupNoticeWorkScheduler.exactAlarmSetterForTest = null
        ScheduledGroupNoticeWorkScheduler.storeProviderForTest = { store }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        ScheduledGroupNoticeWorkScheduler.cancelOverrideForTest = null
        ScheduledGroupNoticeWorkScheduler.exactAlarmSetterForTest = null
        ScheduledGroupNoticeWorkScheduler.storeProviderForTest = null
        EventReminderStore.clearAllForTesting(app)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun makePendingNotice(
        id: String,
        scheduledAtMs: Long,
        status: ScheduledNoticeStatus = ScheduledNoticeStatus.PENDING,
    ): ScheduledGroupNotice = ScheduledGroupNotice(
        id = id,
        accountScope = accountScope,
        groupId = groupId.toString(),
        groupName = "Builders Guild",
        subject = "Meeting $id",
        body = "Meet at sandbox",
        attachmentItemId = null,
        attachmentName = null,
        scheduledAtMs = scheduledAtMs,
        status = status,
        lastError = null,
        createdAtMs = 1_000L,
        sentAtMs = null,
    )

    @Test
    fun scheduleUsesExactAllowWhileIdleWhenPermitted() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val nowMs = 10_000L
        val triggerAtMs = nowMs + 60_000L

        val usedExact = ScheduledGroupNoticeWorkScheduler.scheduleAlarmOnly(
            context = app,
            noticeId = "notice-exact",
            scheduledAtMs = triggerAtMs,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.S,
        )

        assertTrue("Expected exact allow-while-idle alarm when permitted", usedExact)
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val scheduled = shadowOf(alarmManager).scheduledAlarms.single()
        assertTrue(scheduled.isAllowWhileIdle)
        assertEquals(triggerAtMs, scheduled.triggerAtMs)
        @Suppress("DEPRECATION")
        val savedIntent = shadowOf(scheduled.operation).savedIntent
        assertEquals(ScheduledGroupNoticeReceiver.ACTION_FIRE_SCHEDULED_NOTICE, savedIntent.action)
        assertEquals("notice-exact", savedIntent.getStringExtra(ScheduledGroupNoticeReceiver.EXTRA_NOTICE_ID))
        assertEquals(ScheduledGroupNoticeWorkScheduler.noticeIntentUri("notice-exact"), savedIntent.data)
    }

    @Test
    fun scheduleFallsBackToInexactAllowWhileIdleWhenExactPermissionDenied() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val nowMs = 10_000L
        val triggerAtMs = nowMs + 60_000L

        val usedExact = ScheduledGroupNoticeWorkScheduler.scheduleAlarmOnly(
            context = app,
            noticeId = "notice-inexact-denied",
            scheduledAtMs = triggerAtMs,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.S,
        )

        assertFalse("Expected inexact fallback when exact alarm permission is denied", usedExact)
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val scheduled = shadowOf(alarmManager).scheduledAlarms.single()
        assertTrue(scheduled.isAllowWhileIdle)
        assertEquals(triggerAtMs, scheduled.triggerAtMs)
    }

    @Test
    fun scheduleFallsBackToInexactAllowWhileIdleOnSecurityException() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ScheduledGroupNoticeWorkScheduler.exactAlarmSetterForTest = { _, _, _, _ ->
            throw SecurityException("Exact alarm permission revoked concurrently")
        }
        val nowMs = 10_000L
        val triggerAtMs = nowMs + 60_000L

        val usedExact = ScheduledGroupNoticeWorkScheduler.scheduleAlarmOnly(
            context = app,
            noticeId = "notice-sec-ex",
            scheduledAtMs = triggerAtMs,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.S,
        )

        assertFalse("Expected inexact fallback on SecurityException", usedExact)
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        val scheduled = shadowOf(alarmManager).scheduledAlarms.single()
        assertTrue(scheduled.isAllowWhileIdle)
        assertEquals(triggerAtMs, scheduled.triggerAtMs)
    }

    @Test
    fun cancelRemovesScheduledAlarmAndUpdatesBootReceiverState() {
        val nowMs = 10_000L
        val notice = makePendingNotice(id = "notice-cancel", scheduledAtMs = nowMs + 120_000L)
        val _ = store.scheduleNotice(notice)

        val _ = ScheduledGroupNoticeWorkScheduler.schedule(
            context = app,
            noticeId = notice.id,
            scheduledAtMs = notice.scheduledAtMs,
            nowMs = nowMs,
        )
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)

        val component = ComponentName(app, EventReminderBootReceiver::class.java)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            app.packageManager.getComponentEnabledSetting(component),
        )

        val _ = store.deleteScheduledNotice(accountScope, notice.id)
        ScheduledGroupNoticeWorkScheduler.cancel(app, notice.id, nowMs = nowMs)

        assertTrue("AlarmManager alarm must be cancelled", shadowOf(alarmManager).scheduledAlarms.isEmpty())
        assertEquals(
            "Boot receiver should disable once neither event reminders nor pending notices remain",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            app.packageManager.getComponentEnabledSetting(component),
        )
    }

    @Test
    fun bootReceiverStaysEnabledWhenOnlyPendingScheduledNoticesExistAndReschedulesOnBootAndPermissionEvents() {
        val nowMs = System.currentTimeMillis()
        val futureNotice = makePendingNotice(id = "notice-boot-future", scheduledAtMs = nowMs + 300_000L)
        val _ = store.scheduleNotice(futureNotice)

        // Even with zero event reminders, syncBootReceiverState must keep EventReminderBootReceiver enabled.
        assertTrue(EventReminderScheduler.syncBootReceiverState(app, nowMs = nowMs))
        val component = ComponentName(app, EventReminderBootReceiver::class.java)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            app.packageManager.getComponentEnabledSetting(component),
        )

        val actions = listOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
        val alarmManager = app.getSystemService(AlarmManager::class.java)
        for (action in actions) {
            shadowOf(alarmManager).scheduledAlarms.clear()
            EventReminderBootReceiver().onReceive(app, Intent(action))
            runBlocking { EventReminderBootReceiver.awaitPendingWorkForTesting() }
            val scheduled = shadowOf(alarmManager).scheduledAlarms
            assertEquals("Expected pending notice rescheduled for $action", 1, scheduled.size)
            @Suppress("DEPRECATION")
            val savedIntent = shadowOf(scheduled.single().operation).savedIntent
            assertEquals(futureNotice.id, savedIntent.getStringExtra(ScheduledGroupNoticeReceiver.EXTRA_NOTICE_ID))
        }
    }

    @Test
    fun receiverUsesGoAsyncAndRunsWorkOffCallerThread() {
        val callerThread = Thread.currentThread()
        val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-sched-notice-receiver-io")
        }
        val ioDispatcher = workerExecutor.asCoroutineDispatcher()
        val finished = AtomicBoolean(false)
        val finishedLatch = CountDownLatch(1)
        val workThread = AtomicReference<Thread?>(null)
        val handledNoticeId = AtomicReference<String?>(null)

        try {
            val receiver = ScheduledGroupNoticeReceiver(
                ioDispatcher = ioDispatcher,
                timeoutMs = 5_000L,
                beginAsync = {
                    {
                        finished.set(true)
                        finishedLatch.countDown()
                    }
                },
                workHandler = { _, noticeId ->
                    workThread.set(Thread.currentThread())
                    handledNoticeId.set(noticeId)
                },
            )

            // Unrelated action is ignored without starting async work.
            receiver.onReceive(app, Intent("app.linkpoint.viewer.action.OTHER"))
            assertFalse(finished.get())

            val fireIntent = Intent(app, ScheduledGroupNoticeReceiver::class.java).apply {
                action = ScheduledGroupNoticeReceiver.ACTION_FIRE_SCHEDULED_NOTICE
                putExtra(ScheduledGroupNoticeReceiver.EXTRA_NOTICE_ID, "notice-async-1")
            }
            receiver.onReceive(app, fireIntent)

            assertTrue("Expected goAsync PendingResult.finish() to be called", finishedLatch.await(5, TimeUnit.SECONDS))
            assertEquals("notice-async-1", handledNoticeId.get())
            assertNotNull(workThread.get())
            assertFalse("Receiver work must run off caller thread", workThread.get() === callerThread)
        } finally {
            workerExecutor.shutdownNow()
        }
    }
}
