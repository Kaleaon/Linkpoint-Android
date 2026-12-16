package app.linkpoint.viewer.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.EventReminderReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Lead-time options offered when scheduling a local event teleport reminder. */
enum class ReminderLeadTime(val minutes: Int) {
    MINUTES_15(15),
    MINUTES_30(30),
    HOUR_1(60),
    ;

    companion object {
        fun fromMinutes(minutes: Int): ReminderLeadTime = entries.firstOrNull { it.minutes == minutes } ?: MINUTES_15
    }
}

/** Persisted local teleport reminder for a Second Life event. */
data class ScheduledEventReminder(
    val id: String,
    val title: String,
    val regionName: String,
    val localX: Int,
    val localY: Int,
    val localZ: Int,
    val slurl: String,
    val startTimeUtcMs: Long,
    val endTimeUtcMs: Long,
    val leadTimeMinutes: Int,
    val triggerAtUtcMs: Long,
    val description: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("regionName", regionName)
        put("localX", localX)
        put("localY", localY)
        put("localZ", localZ)
        put("slurl", slurl)
        put("startTimeUtcMs", startTimeUtcMs)
        put("endTimeUtcMs", endTimeUtcMs)
        put("leadTimeMinutes", leadTimeMinutes)
        put("triggerAtUtcMs", triggerAtUtcMs)
        put("description", description)
    }

    companion object {
        fun fromJson(obj: JSONObject): ScheduledEventReminder? {
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            val startTimeUtcMs = obj.optLong("startTimeUtcMs", 0L)
            if (id.isEmpty() || title.isEmpty() || startTimeUtcMs <= 0L) return null
            val endTimeUtcMs = obj.optLong("endTimeUtcMs", startTimeUtcMs + 60L * 60_000L)
                .coerceAtLeast(startTimeUtcMs + 15L * 60_000L)
            val leadMinutes = obj.optInt("leadTimeMinutes", ReminderLeadTime.MINUTES_15.minutes)
                .coerceAtLeast(1)
            val triggerAt = obj.optLong("triggerAtUtcMs", startTimeUtcMs - leadMinutes * 60_000L)
            return ScheduledEventReminder(
                id = id,
                title = title,
                regionName = obj.optString("regionName", ""),
                localX = obj.optInt("localX", 128),
                localY = obj.optInt("localY", 128),
                localZ = obj.optInt("localZ", 25),
                slurl = obj.optString("slurl", ""),
                startTimeUtcMs = startTimeUtcMs,
                endTimeUtcMs = endTimeUtcMs,
                leadTimeMinutes = leadMinutes,
                triggerAtUtcMs = triggerAt,
                description = obj.optString("description", ""),
            )
        }

        fun fromDraft(
            draft: CalendarEventDraft,
            leadTime: ReminderLeadTime,
            nowMs: Long = System.currentTimeMillis(),
        ): ScheduledEventReminder {
            val desiredTrigger = draft.startTimeUtcMs - leadTime.minutes * 60_000L
            val triggerAt = desiredTrigger.coerceAtLeast(nowMs + 5_000L)
            return ScheduledEventReminder(
                id = draft.id,
                title = draft.title,
                regionName = draft.regionName,
                localX = draft.localX,
                localY = draft.localY,
                localZ = draft.localZ,
                slurl = draft.slurl,
                startTimeUtcMs = draft.startTimeUtcMs,
                endTimeUtcMs = draft.endTimeUtcMs.coerceAtLeast(draft.startTimeUtcMs + 15L * 60_000L),
                leadTimeMinutes = leadTime.minutes,
                triggerAtUtcMs = triggerAt,
                description = draft.description,
            )
        }
    }
}

/**
 * App-private [SharedPreferences] store for [ScheduledEventReminder] records with a shared
 * process-wide [StateFlow] so Event Inspector, Group Notices, and CalendarScreen stay in sync.
 */
object EventReminderStore {
    internal const val PREFS_NAME = "linkpoint_event_reminders"
    internal const val KEY_REMINDERS_JSON = "scheduled_reminders_v1"

    private val lock = Any()
    private val bootReceiverReconciled = AtomicBoolean(false)
    private val _reminders = MutableStateFlow<List<ScheduledEventReminder>>(emptyList())

    /**
     * Reconciles [EventReminderBootReceiver] enabled state once per process so users upgrading
     * from an earlier version with persisted reminders retain boot rescheduling.
     */
    fun reconcileBootReceiverOnce(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!bootReceiverReconciled.compareAndSet(false, true)) return
        val loaded = synchronized(lock) {
            val current = readFromPrefs(prefs(context))
            _reminders.value = current
            current
        }
        val _ = EventReminderScheduler.syncBootReceiverState(context, reminders = loaded, nowMs = nowMs)
    }

    private fun reconcileBootReceiverOnceWithLoaded(
        context: Context,
        loaded: List<ScheduledEventReminder>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!bootReceiverReconciled.compareAndSet(false, true)) return
        val _ = EventReminderScheduler.syncBootReceiverState(context, reminders = loaded, nowMs = nowMs)
    }

    /** Returns the live [StateFlow] of persisted upcoming reminders, refreshed from disk. */
    fun observe(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): StateFlow<List<ScheduledEventReminder>> {
        val _ = pruneExpired(context, nowMs)
        return _reminders.asStateFlow()
    }

    /** Loads all persisted reminders sorted by [ScheduledEventReminder.startTimeUtcMs]. */
    fun loadAll(context: Context): List<ScheduledEventReminder> {
        val loaded = synchronized(lock) {
            val current = readFromPrefs(prefs(context))
            _reminders.value = current
            current
        }
        reconcileBootReceiverOnceWithLoaded(context, loaded)
        return loaded
    }

    fun findById(context: Context, reminderId: String): ScheduledEventReminder? = loadAll(context).firstOrNull { it.id == reminderId }

    fun upsert(context: Context, reminder: ScheduledEventReminder): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val current = readFromPrefs(sp).filterNot { it.id == reminder.id }
        val updated = (current + reminder).sortedBy { it.startTimeUtcMs }
        writeToPrefs(sp, updated)
        _reminders.value = updated
        updated
    }

    fun remove(context: Context, reminderId: String): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val updated = readFromPrefs(sp).filterNot { it.id == reminderId }
        writeToPrefs(sp, updated)
        _reminders.value = updated
        updated
    }

    /**
     * Removes reminders whose events have already ended (`endTimeUtcMs <= nowMs`).
     * Returns the remaining active reminders.
     */
    fun pruneExpired(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ScheduledEventReminder> {
        val active = synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            val remaining = current.filter { it.endTimeUtcMs > nowMs }
            if (remaining.size != current.size) {
                writeToPrefs(sp, remaining)
            }
            _reminders.value = remaining
            remaining
        }
        reconcileBootReceiverOnceWithLoaded(context, active, nowMs)
        return active
    }

    internal fun clearAllForTesting(context: Context) {
        synchronized(lock) {
            prefs(context).edit { clear() }
            _reminders.value = emptyList()
            bootReceiverReconciled.set(false)
        }
    }

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readFromPrefs(sp: SharedPreferences): List<ScheduledEventReminder> {
        val raw = sp.getString(KEY_REMINDERS_JSON, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    ScheduledEventReminder.fromJson(obj)?.let { add(it) }
                }
            }.sortedBy { it.startTimeUtcMs }
        }.getOrDefault(emptyList())
    }

    private fun writeToPrefs(sp: SharedPreferences, reminders: List<ScheduledEventReminder>) {
        val arr = JSONArray()
        for (item in reminders) {
            val _ = arr.put(item.toJson())
        }
        sp.edit { putString(KEY_REMINDERS_JSON, arr.toString()) }
    }
}

/**
 * Schedules, snoozes, cancels, and boot-reschedules local event reminders via [AlarmManager].
 *
 * Uses [AlarmManager.setAndAllowWhileIdle] by default and upgrades to
 * [AlarmManager.setExactAndAllowWhileIdle] only when [AlarmManager.canScheduleExactAlarms]
 * returns `true` (never requiring `USE_EXACT_ALARM`).
 */
object EventReminderScheduler {
    const val SNOOZE_DURATION_MINUTES = 10
    private const val REQUEST_CODE_BASE = 600_000
    private const val REQUEST_CODE_MASK = 0x7FFF

    /** Checks whether Android 13+ `POST_NOTIFICATIONS` permission is granted (always true on API < 33). */
    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Deterministic request code for a given reminder ID so alarms can be updated or canceled reliably. */
    fun alarmRequestCode(reminderId: String): Int = REQUEST_CODE_BASE + (reminderId.hashCode() and REQUEST_CODE_MASK)

    /** Builds the [PendingIntent] delivered to [EventReminderReceiver] when an event alarm fires. */
    fun buildAlarmPendingIntent(
        context: Context,
        reminder: ScheduledEventReminder,
    ): PendingIntent {
        val intent = Intent(context, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            putExtra(EventReminderReceiver.EXTRA_REMINDER_ID, reminder.id)
            putExtra(EventReminderReceiver.EXTRA_EVENT_TITLE, reminder.title)
            putExtra(EventReminderReceiver.EXTRA_REGION_NAME, reminder.regionName)
            putExtra(EventReminderReceiver.EXTRA_SLURL, reminder.slurl)
            putExtra(EventReminderReceiver.EXTRA_START_TIME_UTC_MS, reminder.startTimeUtcMs)
        }
        return PendingIntent.getBroadcast(
            context,
            alarmRequestCode(reminder.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildCancelPendingIntent(
        context: Context,
        reminderId: String,
    ): PendingIntent? {
        val intent = Intent(context, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            putExtra(EventReminderReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            alarmRequestCode(reminderId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Synchronizes [EventReminderBootReceiver]'s enabled component state based on whether any
     * persisted reminder still has a future trigger time (`triggerAtUtcMs > nowMs`).
     *
     * Passes [PackageManager.DONT_KILL_APP] so toggling the receiver never terminates an active
     * viewer process.
     *
     * @return `true` if the boot receiver should be enabled, `false` if disabled.
     */
    fun syncBootReceiverState(
        context: Context,
        reminders: List<ScheduledEventReminder> = EventReminderStore.loadAll(context),
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val hasFutureReminder = reminders.any { it.triggerAtUtcMs > nowMs }
        val appContext = context.applicationContext ?: context
        val pm = appContext.packageManager ?: return hasFutureReminder
        val component = ComponentName(appContext, EventReminderBootReceiver::class.java)
        val desiredState = if (hasFutureReminder) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val _ = runCatching {
            if (pm.getComponentEnabledSetting(component) != desiredState) {
                pm.setComponentEnabledSetting(component, desiredState, PackageManager.DONT_KILL_APP)
            }
        }
        return hasFutureReminder
    }

    /**
     * Persists [reminder] and schedules its [AlarmManager] alert.
     *
     * @return `true` if exact alarm scheduling was used, `false` if inexact `setAndAllowWhileIdle` was used.
     */
    fun scheduleReminder(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val updated = EventReminderStore.upsert(context, reminder)
        val _ = syncBootReceiverState(context, reminders = updated, nowMs = nowMs)
        return scheduleAlarmOnly(context, reminder, nowMs)
    }

    /**
     * Cancels the pending [AlarmManager] alert, dismisses any active reminder notification,
     * and deletes the reminder from [EventReminderStore].
     */
    fun cancelReminder(
        context: Context,
        reminderId: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val existingPi = buildCancelPendingIntent(context, reminderId)
        if (existingPi != null) {
            alarmManager?.cancel(existingPi)
            existingPi.cancel()
        }
        EventReminderNotification.cancel(context, reminderId)
        val remaining = EventReminderStore.remove(context, reminderId)
        val _ = syncBootReceiverState(context, reminders = remaining, nowMs = nowMs)
    }

    /**
     * Snoozes a reminder by [snoozeMinutes] (default 10 minutes), rescheduling its alarm and
     * dismissing the current notification.
     */
    fun snoozeReminder(
        context: Context,
        reminderId: String,
        snoozeMinutes: Int = SNOOZE_DURATION_MINUTES,
        nowMs: Long = System.currentTimeMillis(),
    ): ScheduledEventReminder? {
        val existing = EventReminderStore.findById(context, reminderId) ?: return null
        val snoozedTriggerMs = nowMs + snoozeMinutes.coerceAtLeast(1) * 60_000L
        val updated = existing.copy(triggerAtUtcMs = snoozedTriggerMs)
        EventReminderNotification.cancel(context, reminderId)
        val _ = scheduleReminder(context, updated, nowMs)
        return updated
    }

    /**
     * Prunes expired reminders and reschedules all persisted future reminders after device boot
     * or app update. Returns the number of alarms rescheduled.
     */
    fun rescheduleAllFutureReminders(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val active = EventReminderStore.pruneExpired(context, nowMs)
        var scheduledCount = 0
        for (reminder in active) {
            if (reminder.triggerAtUtcMs > nowMs) {
                val _ = scheduleAlarmOnly(context, reminder, nowMs)
                scheduledCount++
            }
        }
        val _ = syncBootReceiverState(context, reminders = active, nowMs = nowMs)
        return scheduledCount
    }

    private fun scheduleAlarmOnly(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long,
    ): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = reminder.triggerAtUtcMs.coerceAtLeast(nowMs + 1_000L)
        val pi = buildAlarmPendingIntent(context, reminder)
        val useExact = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
        if (useExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                return true
            } catch (_: SecurityException) {
                // Fall back cleanly if exact alarm permission was revoked concurrently.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        return false
    }
}
