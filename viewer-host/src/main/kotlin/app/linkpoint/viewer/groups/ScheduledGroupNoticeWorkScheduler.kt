package app.linkpoint.viewer.groups

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.work.WorkManager
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.notifications.ScheduledGroupNoticeReceiver
import java.io.File

/**
 * `:viewer-host`-owned scheduling adapter for scheduled group notices so `:app` keeps
 * `androidx.work:work-runtime` off its compile classpath while delivering notices via
 * [AlarmManager] allow-while-idle alarms and canceling any legacy WorkManager jobs.
 */
object ScheduledGroupNoticeWorkScheduler {
    const val WORK_DATA_NOTICE_ID = "scheduled_notice_id"
    private const val REQUEST_CODE_BASE = 760_000
    private const val REQUEST_CODE_MASK = 0x3FFF

    @Volatile
    internal var cancelOverrideForTest: ((Context, String) -> Unit)? = null

    @Volatile
    internal var storeProviderForTest: ((Context) -> GroupNoticeComposerStore)? = null

    @Volatile
    internal var exactAlarmSetterForTest: ((AlarmManager, Int, Long, PendingIntent) -> Unit)? = null

    fun uniqueWorkName(noticeId: String): String = "scheduled_group_notice_$noticeId"

    /** Unique data URI for scheduled notice alarm/cancel intents so Android never merges distinct notices. */
    fun noticeIntentUri(noticeId: String): Uri = "linkpoint://scheduled-group-notice/${Uri.encode(noticeId)}".toUri()

    /** Deterministic [PendingIntent] request code for a scheduled group notice ID. */
    fun alarmRequestCode(noticeId: String): Int = REQUEST_CODE_BASE + (noticeId.hashCode() and REQUEST_CODE_MASK)

    /** Builds the [PendingIntent] delivered to [ScheduledGroupNoticeReceiver] when a notice alarm fires. */
    fun buildAlarmPendingIntent(
        context: Context,
        noticeId: String,
    ): PendingIntent {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, ScheduledGroupNoticeReceiver::class.java).apply {
            action = ScheduledGroupNoticeReceiver.ACTION_FIRE_SCHEDULED_NOTICE
            data = noticeIntentUri(noticeId)
            putExtra(ScheduledGroupNoticeReceiver.EXTRA_NOTICE_ID, noticeId)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(noticeId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildCancelPendingIntent(
        context: Context,
        noticeId: String,
    ): PendingIntent? {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, ScheduledGroupNoticeReceiver::class.java).apply {
            action = ScheduledGroupNoticeReceiver.ACTION_FIRE_SCHEDULED_NOTICE
            data = noticeIntentUri(noticeId)
            putExtra(ScheduledGroupNoticeReceiver.EXTRA_NOTICE_ID, noticeId)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(noticeId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Schedules an allow-while-idle [AlarmManager] alarm for [noticeId] after [delayMs] and
     * synchronizes [app.linkpoint.viewer.notifications.EventReminderBootReceiver] state.
     */
    fun enqueue(
        context: Context,
        noticeId: String,
        delayMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ) {
        val _ = schedule(
            context = context,
            noticeId = noticeId,
            scheduledAtMs = nowMs + delayMs.coerceAtLeast(0L),
            nowMs = nowMs,
            sdkInt = sdkInt,
        )
    }

    /**
     * Schedules an allow-while-idle [AlarmManager] alarm for [noticeId] at [scheduledAtMs] and
     * synchronizes boot-receiver state.
     *
     * @return `true` if `setExactAndAllowWhileIdle` was used, `false` if inexact `setAndAllowWhileIdle` was used.
     */
    fun schedule(
        context: Context,
        noticeId: String,
        scheduledAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean {
        val exact = scheduleAlarmOnly(context, noticeId, scheduledAtMs, nowMs, sdkInt)
        val _ = EventReminderScheduler.syncBootReceiverState(context, nowMs = nowMs)
        return exact
    }

    /**
     * Schedules only the [AlarmManager] alarm for [noticeId] without touching the boot receiver.
     *
     * @return `true` if `setExactAndAllowWhileIdle` was used, `false` if inexact `setAndAllowWhileIdle` was used.
     */
    fun scheduleAlarmOnly(
        context: Context,
        noticeId: String,
        scheduledAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Boolean {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = scheduledAtMs.coerceAtLeast(nowMs + 1_000L)
        val pi = buildAlarmPendingIntent(appContext, noticeId)
        val useExact = EventReminderScheduler.canScheduleExactAlarms(appContext, sdkInt)
        if (useExact) {
            try {
                val setter = exactAlarmSetterForTest
                if (setter != null) {
                    setter(alarmManager, AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                }
                return true
            } catch (_: SecurityException) {
                // Fall back cleanly if exact alarm permission was revoked concurrently.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        return false
    }

    /**
     * Cancels both the [AlarmManager] [PendingIntent] and any legacy WorkManager unique work
     * for [noticeId], then synchronizes boot-receiver state.
     */
    fun cancel(
        context: Context,
        noticeId: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val override = cancelOverrideForTest
        if (override != null) {
            override(context, noticeId)
            return
        }
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java)
        val existingPi = buildCancelPendingIntent(appContext, noticeId)
        if (existingPi != null) {
            alarmManager?.cancel(existingPi)
            existingPi.cancel()
        }
        val _ = runCatching {
            WorkManager.getInstance(appContext).cancelUniqueWork(uniqueWorkName(noticeId))
        }
        val _ = EventReminderScheduler.syncBootReceiverState(appContext, nowMs = nowMs)
    }

    /**
     * Returns `true` if any persisted scheduled group notice is still [ScheduledNoticeStatus.PENDING]
     * with a future trigger time (`scheduledAtMs > nowMs`). Never forces `ViewerHost` initialization.
     */
    fun hasFuturePendingNotices(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val appContext = context.applicationContext ?: context
        val store = resolveStoreWithoutHostInit(appContext) ?: return false
        return store.loadAllScheduledNotices().any { notice ->
            notice.status == ScheduledNoticeStatus.PENDING && notice.scheduledAtMs > nowMs
        }
    }

    /**
     * Reschedules all persisted [ScheduledNoticeStatus.PENDING] future notices with [AlarmManager]
     * after device reboot, package replacement, or exact-alarm permission state changes, and
     * processes any overdue pending notices. Never forces `ViewerHost` initialization.
     *
     * @return number of future notices rescheduled with [AlarmManager].
     */
    fun rescheduleAllPendingNotices(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Int {
        val appContext = context.applicationContext ?: context
        val store = resolveStoreWithoutHostInit(appContext) ?: return 0
        val pending = store.loadAllScheduledNotices().filter { it.status == ScheduledNoticeStatus.PENDING }
        if (pending.isEmpty()) return 0
        var rescheduledCount = 0
        var hasOverdue = false
        for (notice in pending) {
            if (notice.scheduledAtMs > nowMs) {
                val _ = scheduleAlarmOnly(appContext, notice.id, notice.scheduledAtMs, nowMs, sdkInt)
                rescheduledCount++
            } else {
                hasOverdue = true
            }
        }
        if (hasOverdue) {
            ViewerHostBridge.processDueScheduledGroupNotices(appContext)
        }
        return rescheduledCount
    }

    private fun resolveStoreWithoutHostInit(appContext: Context): GroupNoticeComposerStore? {
        storeProviderForTest?.let { return it(appContext) }
        ViewerHostBridge.hostOrNull(appContext)?.groupNoticeComposerStore?.let { return it }
        val rootDir = File(appContext.filesDir, GroupNoticeComposerStore.DIRECTORY_NAME)
        if (!rootDir.isDirectory) return null
        return GroupNoticeComposerStore(rootDir = rootDir)
    }
}
