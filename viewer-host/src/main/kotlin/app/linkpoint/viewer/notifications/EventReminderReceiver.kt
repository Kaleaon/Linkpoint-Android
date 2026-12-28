package app.linkpoint.viewer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.calendar.EventReminderDeliveryResult
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Non-exported broadcast receiver that delivers scheduled event teleport reminder alerts
 * and handles inline **Snooze 10 min** notification actions.
 *
 * Uses [goAsync] and a bounded [Dispatchers.IO] coroutine so reminder disk I/O, notification
 * channel creation, tone resolution, and [android.content.pm.PackageManager] updates never
 * block the Main thread.
 */
class EventReminderReceiver constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (EventReminderReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context, Intent, String, String) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handleReminderWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != ACTION_FIRE_REMINDER && action != ACTION_SNOOZE_REMINDER) return
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID)?.trim().orEmpty()
        if (reminderId.isEmpty()) return

        val appContext = context.applicationContext ?: context
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext, intent, action, reminderId)
        }
    }

    companion object {
        const val ACTION_FIRE_REMINDER = "app.linkpoint.viewer.action.FIRE_EVENT_REMINDER"
        const val ACTION_SNOOZE_REMINDER = "app.linkpoint.viewer.action.SNOOZE_EVENT_REMINDER"

        const val EXTRA_REMINDER_ID = "event_reminder_id"
        const val EXTRA_EVENT_TITLE = "event_reminder_title"
        const val EXTRA_REGION_NAME = "event_reminder_region"
        const val EXTRA_SLURL = "event_reminder_slurl"
        const val EXTRA_START_TIME_UTC_MS = "event_reminder_start_utc_ms"
        const val EXTRA_GRID_SCOPE = "event_reminder_grid_scope"

        const val DEFAULT_TIMEOUT_MS = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        suspend fun handleReminderWork(
            context: Context,
            intent: Intent,
            action: String,
            reminderId: String,
        ) {
            when (action) {
                ACTION_FIRE_REMINDER -> {
                    val all = EventReminderStore.loadAll(context)
                    coroutineContext.ensureActive()
                    val persisted = all.firstOrNull { it.id == reminderId }
                    val reminder = persisted ?: buildFallbackReminder(intent, reminderId)
                    if (reminder != null) {
                        val isEnabled = runCatching { Prefs(context).notifyEventReminders }.getOrDefault(true)
                        val appHost = ViewerHostBridge.hostOrNull(context)
                        val isBusy = appHost?.session?.doNotDisturb?.value == true
                        val isInForeground = appHost?.appInForeground?.value == true
                        val serviceRunning = ViewerService.isRunning
                        val result = EventReminderNotification.deliver(
                            context = context,
                            reminder = reminder,
                            isEnabled = isEnabled,
                            isBusy = isBusy,
                            isInForeground = isInForeground,
                            playForegroundChime = { appHost?.playEventReminderForegroundChime() },
                            allowLiveUpdatePromotion = !serviceRunning,
                        )
                        coroutineContext.ensureActive()
                        val delivered = result == EventReminderDeliveryResult.FOREGROUND_CHIME ||
                            result == EventReminderDeliveryResult.BACKGROUND_NOTIFICATION
                        if (delivered && serviceRunning && reminder.startTimeUtcMs > System.currentTimeMillis()) {
                            val _ = ViewerService.syncEventReminderCountdown(context, reminder)
                        }
                        if (delivered && persisted != null) {
                            val _ = EventReminderStore.markDelivered(context, reminderId)
                        }
                    }
                    coroutineContext.ensureActive()
                    val _ = EventReminderScheduler.syncBootReceiverState(context, reminders = all)
                }

                ACTION_SNOOZE_REMINDER -> {
                    if (ViewerService.isRunning &&
                        ViewerService.activeInstance?.lastEventCountdownState?.reminderId == reminderId
                    ) {
                        val _ = ViewerService.syncEventReminderCountdown(context, null)
                    }
                    val _ = EventReminderScheduler.snoozeReminder(
                        context = context,
                        reminderId = reminderId,
                        snoozeMinutes = EventReminderScheduler.SNOOZE_DURATION_MINUTES,
                    )
                }
            }
        }

        private fun buildFallbackReminder(intent: Intent, reminderId: String): ScheduledEventReminder? {
            val title = intent.getStringExtra(EXTRA_EVENT_TITLE)?.trim().orEmpty()
            val startMs = intent.getLongExtra(EXTRA_START_TIME_UTC_MS, 0L)
            if (title.isEmpty() || startMs <= 0L) return null
            return ScheduledEventReminder(
                id = reminderId,
                title = title,
                regionName = intent.getStringExtra(EXTRA_REGION_NAME).orEmpty(),
                localX = 128,
                localY = 128,
                localZ = 25,
                slurl = intent.getStringExtra(EXTRA_SLURL).orEmpty(),
                startTimeUtcMs = startMs,
                endTimeUtcMs = startMs + 60L * 60_000L,
                leadTimeMinutes = ReminderLeadTime.MINUTES_15.minutes,
                triggerAtUtcMs = System.currentTimeMillis(),
                gridScope = intent.getStringExtra(EXTRA_GRID_SCOPE)?.trim().orEmpty(),
            )
        }
    }
}
