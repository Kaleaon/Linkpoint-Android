package app.linkpoint.viewer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Non-exported broadcast receiver that delivers due IM snooze follow-up notifications and wakes
 * the snoozed thread back into the active IM inbox.
 */
class ImSnoozeReminderReceiver constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (ImSnoozeReminderReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context, Intent) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handleSnoozeAlarmWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null || intent.action != ACTION_FIRE_IM_SNOOZE) return
        val appContext = context.applicationContext ?: context
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext, intent)
        }
    }

    companion object {
        const val ACTION_FIRE_IM_SNOOZE = "app.linkpoint.viewer.action.FIRE_IM_SNOOZE_REMINDER"
        const val EXTRA_ACCOUNT_SCOPE = "im_snooze_account_scope"
        const val EXTRA_PEER_ID = "im_snooze_peer_id"
        const val EXTRA_PEER_NAME = "im_snooze_peer_name"
        const val EXTRA_PREVIEW = "im_snooze_preview"
        const val EXTRA_SNOOZE_UNTIL_MS = "im_snooze_until_ms"

        const val DEFAULT_TIMEOUT_MS = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        suspend fun handleSnoozeAlarmWork(
            context: Context,
            intent: Intent,
        ) {
            val peerId = intent.getStringExtra(EXTRA_PEER_ID)?.trim()?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()
            } ?: return
            val accountScope = intent.getStringExtra(EXTRA_ACCOUNT_SCOPE)?.trim().orEmpty()
            val store = ImSnoozeReminderScheduler.defaultStore(context)
            coroutineContext.ensureActive()

            val persisted = if (accountScope.isNotEmpty()) {
                store.load(accountScope).snoozedThreads[peerId]
            } else {
                null
            }
            val nowMs = System.currentTimeMillis()
            val snooze = persisted ?: ImThreadSnooze(
                peerId = peerId,
                peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty(),
                preview = intent.getStringExtra(EXTRA_PREVIEW).orEmpty(),
                snoozeUntilMs = intent.getLongExtra(EXTRA_SNOOZE_UNTIL_MS, nowMs),
                snoozedAtMs = 0L,
                accountScope = accountScope,
            )

            // Skip delivery if the snooze was rescheduled further into the future or already woken/removed.
            if (persisted == null && accountScope.isNotEmpty()) {
                val _ = EventReminderScheduler.syncBootReceiverState(context, nowMs = nowMs)
                return
            }
            if (persisted != null && persisted.snoozeUntilMs > nowMs + 5_000L) {
                val _ = ImSnoozeReminderScheduler.schedule(context, persisted, nowMs = nowMs)
                return
            }

            val _ = ImSnoozeReminderScheduler.deliverSnoozeNotification(context, snooze)
            coroutineContext.ensureActive()

            if (accountScope.isNotEmpty()) {
                val _ = store.unsnoozeThread(accountScope, peerId)
            }
            ViewerHostBridge.hostOrNull(context)?.imInboxTriage?.onSnoozeExpiredExternally(
                accountScope = accountScope,
                peerId = peerId,
            )
            val _ = EventReminderScheduler.syncBootReceiverState(context, nowMs = nowMs)
        }
    }
}
