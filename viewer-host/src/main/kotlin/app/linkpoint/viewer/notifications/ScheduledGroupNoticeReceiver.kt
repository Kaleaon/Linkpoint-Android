package app.linkpoint.viewer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Non-exported broadcast receiver that delivers due scheduled group notice alarms.
 *
 * Uses [goAsync] and a bounded [Dispatchers.IO] coroutine so disk I/O, session dispatch,
 * notification delivery, and [android.content.pm.PackageManager] boot-receiver updates
 * never block the Main thread.
 */
class ScheduledGroupNoticeReceiver constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (ScheduledGroupNoticeReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context, String) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handleAlarmWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        if (intent.action != ACTION_FIRE_SCHEDULED_NOTICE) return
        val noticeId = intent.getStringExtra(EXTRA_NOTICE_ID)?.trim().orEmpty()
        if (noticeId.isEmpty()) return

        val appContext = context.applicationContext ?: context
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext, noticeId)
        }
    }

    companion object {
        const val ACTION_FIRE_SCHEDULED_NOTICE = "app.linkpoint.viewer.action.FIRE_SCHEDULED_GROUP_NOTICE"
        const val EXTRA_NOTICE_ID = "scheduled_notice_id"
        const val DEFAULT_TIMEOUT_MS = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        suspend fun handleAlarmWork(
            context: Context,
            noticeId: String,
        ) {
            if (noticeId.isBlank()) return
            coroutineContext.ensureActive()
            val liveHost = ViewerHostBridge.hostOrNull(context)
            if (liveHost != null) {
                ViewerHostBridge.registerScheduledGroupNoticeHost(liveHost)
            }
            ViewerHostBridge.processDueScheduledGroupNotices(context)
            coroutineContext.ensureActive()
            val _ = EventReminderScheduler.syncBootReceiverState(context)
        }
    }
}
