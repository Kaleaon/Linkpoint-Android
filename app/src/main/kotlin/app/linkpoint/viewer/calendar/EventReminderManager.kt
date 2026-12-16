package app.linkpoint.viewer.calendar

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.linkpoint.core.cache.GridCacheKey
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
    val gridScope: String = "",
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
        if (gridScope.isNotBlank()) {
            put("gridScope", gridScope)
        }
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
                gridScope = obj.optString("gridScope", "").trim(),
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
                gridScope = draft.gridScope,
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
    private val scopedFlows = HashMap<String, MutableStateFlow<List<ScheduledEventReminder>>>()

    private fun normalizeScope(gridScope: String): String = gridScope.trim().takeIf { it.isNotEmpty() }?.let(GridCacheKey::sanitize) ?: GridCacheKey.DEFAULT

    private fun syncFlowsLocked(all: List<ScheduledEventReminder>) {
        _reminders.value = all
        for ((scope, flow) in scopedFlows) {
            flow.value = all.filter { it.gridScope == scope }
        }
    }

    /**
     * Returns the live [StateFlow] of persisted upcoming reminders, refreshed from disk.
     * When [gridScope] is provided, migrates any legacy unscoped v1 reminders to [gridScope] on
     * first read and returns a flow filtered exclusively to that grid scope.
     */
    fun observe(
        context: Context,
        gridScope: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): StateFlow<List<ScheduledEventReminder>> {
        if (gridScope == null) {
            val _ = pruneExpired(context, nowMs)
            return _reminders.asStateFlow()
        }
        val scope = normalizeScope(gridScope)
        return synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            var migrated = false
            val normalized = current.map { item ->
                if (item.gridScope.isBlank()) {
                    migrated = true
                    item.copy(gridScope = scope)
                } else {
                    item
                }
            }
            val active = normalized.filter { it.endTimeUtcMs > nowMs }
            if (migrated || active.size != current.size) {
                writeToPrefs(sp, active)
            }
            val flow = scopedFlows.getOrPut(scope) {
                MutableStateFlow(active.filter { it.gridScope == scope })
            }
            syncFlowsLocked(active)
            flow.asStateFlow()
        }
    }

    /** Loads all persisted reminders across all grids sorted by [ScheduledEventReminder.startTimeUtcMs]. */
    fun loadAll(context: Context): List<ScheduledEventReminder> = synchronized(lock) {
        val loaded = readFromPrefs(prefs(context))
        syncFlowsLocked(loaded)
        loaded
    }

    /**
     * Loads persisted reminders for [gridScope], migrating any legacy unscoped v1 reminders to
     * [gridScope] on first read.
     */
    fun loadForGrid(context: Context, gridScope: String): List<ScheduledEventReminder> {
        val scope = normalizeScope(gridScope)
        return synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            var migrated = false
            val normalized = current.map { item ->
                if (item.gridScope.isBlank()) {
                    migrated = true
                    item.copy(gridScope = scope)
                } else {
                    item
                }
            }
            if (migrated) {
                writeToPrefs(sp, normalized)
            }
            syncFlowsLocked(normalized)
            normalized.filter { it.gridScope == scope }
        }
    }

    fun findById(context: Context, reminderId: String): ScheduledEventReminder? = loadAll(context).firstOrNull { it.id == reminderId }

    fun upsert(context: Context, reminder: ScheduledEventReminder): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val normalizedReminder = if (reminder.gridScope.isNotBlank()) {
            reminder.copy(gridScope = normalizeScope(reminder.gridScope))
        } else {
            reminder
        }
        val current = readFromPrefs(sp).filterNot { it.id == normalizedReminder.id }
        val updated = (current + normalizedReminder).sortedBy { it.startTimeUtcMs }
        writeToPrefs(sp, updated)
        syncFlowsLocked(updated)
        updated
    }

    fun remove(context: Context, reminderId: String): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val updated = readFromPrefs(sp).filterNot { it.id == reminderId }
        writeToPrefs(sp, updated)
        syncFlowsLocked(updated)
        updated
    }

    /**
     * Removes all reminders belonging to any scope in [gridScopes] and returns the removed entries
     * so callers can cancel their [AlarmManager] intents and active notifications.
     */
    fun removeForGrid(
        context: Context,
        gridScopes: Set<String>,
    ): List<ScheduledEventReminder> = synchronized(lock) {
        val targets = gridScopes.mapNotNull { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null else normalizeScope(trimmed)
        }.toSet()
        if (targets.isEmpty()) return emptyList()
        val sp = prefs(context)
        val current = readFromPrefs(sp)
        val (removed, remaining) = current.partition { item ->
            item.gridScope.isNotBlank() && normalizeScope(item.gridScope) in targets
        }
        if (removed.isNotEmpty()) {
            writeToPrefs(sp, remaining)
            syncFlowsLocked(remaining)
        }
        removed
    }

    /**
     * Removes reminders whose events have already ended (`endTimeUtcMs <= nowMs`).
     * Returns the remaining active reminders across all grids.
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
        syncFlowsLocked(active)
        active
    }

    internal fun clearAllForTesting(context: Context) {
        synchronized(lock) {
            prefs(context).edit { clear() }
            syncFlowsLocked(emptyList())
            scopedFlows.clear()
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
            if (reminder.gridScope.isNotBlank()) {
                putExtra(EventReminderReceiver.EXTRA_GRID_SCOPE, reminder.gridScope)
            }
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
    ): Boolean {
        val _ = EventReminderStore.upsert(context, reminder)
        return scheduleAlarmOnly(context, reminder, nowMs)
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
     * Cancels all pending [AlarmManager] alerts, dismisses active notifications, and removes
     * all persisted reminders belonging to [gridScope] (or any alias in [additionalScopes]).
     * Returns the number of reminders canceled.
     */
    fun cancelRemindersForGrid(
        context: Context,
        gridScope: String,
        additionalScopes: Set<String> = emptySet(),
    ): Int {
        val targets = buildSet {
            val primary = gridScope.trim()
            if (primary.isNotEmpty()) {
                add(primary)
                add(GridCacheKey.sanitize(primary))
            }
            for (extra in additionalScopes) {
                val trimmed = extra.trim()
                if (trimmed.isNotEmpty()) {
                    add(trimmed)
                    add(GridCacheKey.sanitize(trimmed))
                }
            }
        }
        if (targets.isEmpty()) return 0
        val removed = EventReminderStore.removeForGrid(context, targets)
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        for (reminder in removed) {
            val existingPi = buildCancelPendingIntent(context, reminder.id)
            if (existingPi != null) {
                alarmManager?.cancel(existingPi)
                existingPi.cancel()
            }
            EventReminderNotification.cancel(context, reminder.id)
        }
        return removed.size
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
