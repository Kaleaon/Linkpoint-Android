package app.linkpoint.viewer.calendar

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.linkpoint.viewer.notifications.EventReminderReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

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
    private val _reminders = MutableStateFlow<List<ScheduledEventReminder>>(emptyList())

    /** Returns the live [StateFlow] of persisted upcoming reminders, refreshed from disk. */
    fun observe(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): StateFlow<List<ScheduledEventReminder>> {
        val _ = pruneExpired(context, nowMs)
        return _reminders.asStateFlow()
    }

    /** Loads all persisted reminders sorted by [ScheduledEventReminder.startTimeUtcMs]. */
    fun loadAll(context: Context): List<ScheduledEventReminder> = synchronized(lock) {
        val loaded = readFromPrefs(prefs(context))
        _reminders.value = loaded
        loaded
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
    ): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val current = readFromPrefs(sp)
        val active = current.filter { it.endTimeUtcMs > nowMs }
        if (active.size != current.size) {
            writeToPrefs(sp, active)
        }
        _reminders.value = active
        active
    }

    internal fun clearAllForTesting(context: Context) {
        synchronized(lock) {
            prefs(context).edit { clear() }
            _reminders.value = emptyList()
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
 * Uses [AlarmManager.setExactAndAllowWhileIdle] on Android 10–11 (API 29–30), where no special
 * permission is required, and on Android 12+ (API 31+) whenever [AlarmManager.canScheduleExactAlarms]
 * returns `true` (never requiring `USE_EXACT_ALARM`). Falls back to
 * [AlarmManager.setAndAllowWhileIdle] when exact alarms are unavailable or revoked concurrently.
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

    /**
     * Checks whether the app can schedule exact alarms across API 29–37.
     *
     * Always returns `true` below Android 12 (API 31), where exact alarms require no special
     * permission, and delegates to [AlarmManager.canScheduleExactAlarms] on API 31+.
     */
    fun canScheduleExactAlarms(context: Context): Boolean = canScheduleExactAlarms(context, Build.VERSION.SDK_INT)

    internal fun canScheduleExactAlarms(
        context: Context,
        sdkInt: Int,
    ): Boolean {
        if (sdkInt < Build.VERSION_CODES.S || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /**
     * Builds an [Intent] to open Android's Alarms & reminders settings scoped to this app's package
     * on API 31+, or [Settings.ACTION_APPLICATION_DETAILS_SETTINGS] on API < 31.
     */
    fun buildExactAlarmSettingsIntent(context: Context): Intent = buildExactAlarmSettingsIntent(context, Build.VERSION.SDK_INT)

    internal fun buildExactAlarmSettingsIntent(
        context: Context,
        sdkInt: Int,
    ): Intent {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        return if (sdkInt >= Build.VERSION_CODES.S && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
        }
    }

    /**
     * Opens Android's Alarms & reminders settings for this app, falling back safely to
     * [Settings.ACTION_APPLICATION_DETAILS_SETTINGS] or a no-op if the device OEM does not resolve
     * [Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM].
     *
     * @return `true` if a settings activity was launched, `false` if no settings screen could be opened.
     */
    fun openExactAlarmSettings(context: Context): Boolean = openExactAlarmSettings(context, Build.VERSION.SDK_INT)

    internal fun openExactAlarmSettings(
        context: Context,
        sdkInt: Int,
    ): Boolean {
        val primary = buildExactAlarmSettingsIntent(context, sdkInt).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartResolvedActivity(context, primary)) {
            return true
        }
        if (primary.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return tryStartResolvedActivity(context, fallback)
        }
        return false
    }

    private fun tryStartResolvedActivity(context: Context, intent: Intent): Boolean {
        if (intent.resolveActivity(context.packageManager) == null) {
            return false
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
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
     * Persists [reminder] and schedules its [AlarmManager] alert.
     *
     * @return `true` if exact alarm scheduling was used, `false` if inexact `setAndAllowWhileIdle` was used.
     */
    fun scheduleReminder(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = scheduleReminder(context, reminder, nowMs, Build.VERSION.SDK_INT)

    internal fun scheduleReminder(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long,
        sdkInt: Int,
    ): Boolean {
        val _ = EventReminderStore.upsert(context, reminder)
        return scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
    }

    /**
     * Cancels the pending [AlarmManager] alert, dismisses any active reminder notification,
     * and deletes the reminder from [EventReminderStore].
     */
    fun cancelReminder(context: Context, reminderId: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val existingPi = buildCancelPendingIntent(context, reminderId)
        if (existingPi != null) {
            alarmManager?.cancel(existingPi)
            existingPi.cancel()
        }
        EventReminderNotification.cancel(context, reminderId)
        val _ = EventReminderStore.remove(context, reminderId)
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
    ): Int = rescheduleAllFutureReminders(context, nowMs, Build.VERSION.SDK_INT)

    internal fun rescheduleAllFutureReminders(
        context: Context,
        nowMs: Long,
        sdkInt: Int,
    ): Int {
        val active = EventReminderStore.pruneExpired(context, nowMs)
        var scheduledCount = 0
        for (reminder in active) {
            if (reminder.triggerAtUtcMs > nowMs) {
                val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
                scheduledCount++
            }
        }
        return scheduledCount
    }

    private fun scheduleAlarmOnly(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long,
        sdkInt: Int,
    ): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = reminder.triggerAtUtcMs.coerceAtLeast(nowMs + 1_000L)
        val pi = buildAlarmPendingIntent(context, reminder)
        val useExact = canScheduleExactAlarms(context, sdkInt)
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
