package app.linkpoint.viewer.notifications

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Reschedules persisted future event teleport reminders and prunes expired reminders
 * after device reboot (`BOOT_COMPLETED`), app package update (`MY_PACKAGE_REPLACED`),
 * or Android 12+ exact-alarm permission changes (`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`).
 *
 * Uses [goAsync] and a bounded [Dispatchers.IO] coroutine so reminder disk I/O,
 * [AlarmManager] IPCs, notification delivery, and [android.content.pm.PackageManager]
 * updates never block the Main thread.
 */
class EventReminderBootReceiver constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (EventReminderBootReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handleBootWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val shouldReschedule =
            action == Intent.ACTION_BOOT_COMPLETED ||
                action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
                    )
        if (!shouldReschedule) return

        val appContext = context.applicationContext ?: context
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        suspend fun handleBootWork(context: Context) {
            coroutineContext.ensureActive()
            val _ = EventReminderScheduler.rescheduleAllFutureReminders(context)
            coroutineContext.ensureActive()
            val _ = app.linkpoint.viewer.groups.ScheduledGroupNoticeWorkScheduler.rescheduleAllPendingNotices(context)
            coroutineContext.ensureActive()
            val _ = ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(context)
            coroutineContext.ensureActive()
            val _ = EventReminderScheduler.syncBootReceiverState(context)
            val appContext = context.applicationContext ?: context
            ViewerHostBridge.hostOrNull(appContext)?.syncBackgroundKeepalive()
        }
    }
}
