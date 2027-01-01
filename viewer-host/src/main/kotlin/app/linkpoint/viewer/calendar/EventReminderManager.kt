package app.linkpoint.viewer.calendar

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.net.toUri
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.notifications.EventReminderBootReceiver
import app.linkpoint.viewer.notifications.EventReminderReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** Lead-time options offered when scheduling a local event or rent lease teleport reminder. */
enum class ReminderLeadTime(val minutes: Int) {
    MINUTES_15(15),
    MINUTES_30(30),
    HOUR_1(60),
    HOURS_2(120),
    HOURS_24(1_440),
    HOURS_48(2_880),
    ;

    companion object {
        /** Default multi-stage lead times (48h, 24h, 2h) for rent lease renewal reminders. */
        val RENT_DEFAULT_STAGES: List<ReminderLeadTime> = listOf(HOURS_48, HOURS_24, HOURS_2)

        fun fromMinutes(minutes: Int): ReminderLeadTime = entries.firstOrNull { it.minutes == minutes } ?: MINUTES_15
    }
}

/**
 * Optional inline preparation kit attached to a [ScheduledEventReminder]:
 * an outfit folder to equip, a saved Phototools look preset to apply, up to
 * [MAX_INVITE_FRIENDS] friend UUIDs to invite after arrival, and an opt-in
 * offline SLURL IM toggle.
 */
data class EventReadyKit(
    val outfitFolderId: String? = null,
    val outfitLabel: String? = null,
    val lookPresetId: String? = null,
    val lookPresetName: String? = null,
    val inviteFriendIds: List<String> = emptyList(),
    val sendOfflineSlurl: Boolean = false,
) {
    val isEmpty: Boolean
        get() = outfitFolderId.isNullOrBlank() &&
            lookPresetId.isNullOrBlank() &&
            inviteFriendIds.isEmpty()

    /**
     * Returns a normalized copy enforcing trimmed fields, deduplicated friend UUIDs capped at
     * [MAX_INVITE_FRIENDS], and `null` when no kit actions are configured.
     */
    fun sanitized(): EventReadyKit? {
        val cleanOutfitId = outfitFolderId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanOutfitLabel = if (cleanOutfitId != null) {
            outfitLabel?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val cleanPresetId = lookPresetId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanPresetName = if (cleanPresetId != null) {
            lookPresetName?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val cleanFriends = inviteFriendIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_INVITE_FRIENDS)
            .toList()
        val cleanSendOffline = sendOfflineSlurl && cleanFriends.isNotEmpty()
        val normalized = EventReadyKit(
            outfitFolderId = cleanOutfitId,
            outfitLabel = cleanOutfitLabel,
            lookPresetId = cleanPresetId,
            lookPresetName = cleanPresetName,
            inviteFriendIds = cleanFriends,
            sendOfflineSlurl = cleanSendOffline,
        )
        return normalized.takeUnless { it.isEmpty }
    }

    companion object {
        const val MAX_INVITE_FRIENDS: Int = 20
    }
}

/** Sync status of a [ScheduledEventReminder] relative to the grid's `event_notifications` list. */
enum class EventReminderSyncState {
    LOCAL_ONLY,
    GRID_SYNCED,
    ;

    companion object {
        fun fromWire(raw: String?): EventReminderSyncState = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LOCAL_ONLY
    }
}

/** Result of reconciling login `event_notifications` into [EventReminderStore] for a single grid scope. */
data class GridEventReconciliationResult(
    val added: List<ScheduledEventReminder> = emptyList(),
    val updated: List<ScheduledEventReminder> = emptyList(),
    val removed: List<ScheduledEventReminder> = emptyList(),
    val activeForGrid: List<ScheduledEventReminder> = emptyList(),
)

/** Persisted local teleport reminder for a Second Life event or tracked rent lease. */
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
    val rawLocation: String = "",
    val numericId: Int = 0,
    val deliveredAtUtcMs: Long = 0L,
    val gridScope: String = "",
    val seriesId: String = "",
    val stageIndex: Int = 0,
    val recurrenceIntervalMs: Long = 0L,
    val readyKit: EventReadyKit? = null,
    val gridEventId: Long? = null,
    val syncState: EventReminderSyncState = EventReminderSyncState.LOCAL_ONLY,
) {
    /** True when this reminder carries at least one configured [EventReadyKit] action. */
    val hasReadyKit: Boolean
        get() = readyKit != null && !readyKit.isEmpty

    /** True when this reminder is synced with the grid's server-side event notification list. */
    val isGridSynced: Boolean
        get() = syncState == EventReminderSyncState.GRID_SYNCED && (gridEventId ?: 0L) > 0L

    /** Rolls a recurring reminder forward by whole multiples of [recurrenceIntervalMs] past [nowMs]. */
    fun rolledOverPast(nowMs: Long): ScheduledEventReminder = rolledOverPast(nowMs, ZoneId.systemDefault())

    /** Rolls a recurring reminder forward past [nowMs], preserving calendar anniversary dates for rez-day reminders. */
    fun rolledOverPast(nowMs: Long, zoneId: ZoneId): ScheduledEventReminder {
        if (recurrenceIntervalMs <= 0L || endTimeUtcMs > nowMs) return this
        if (RezDayReminderSupport.isRezDayReminder(this)) {
            return RezDayReminderSupport.rollOverRezDayReminder(this, nowMs = nowMs, zoneId = zoneId)
        }
        val durationMs = (endTimeUtcMs - startTimeUtcMs).coerceAtLeast(MIN_DURATION_MS)
        val elapsedMs = (nowMs - endTimeUtcMs).coerceAtLeast(0L)
        val cycles = (elapsedMs / recurrenceIntervalMs) + 1L
        val nextStart = startTimeUtcMs + cycles * recurrenceIntervalMs
        val nextEnd = nextStart + durationMs
        val nextTrigger = (nextStart - leadTimeMinutes.coerceAtLeast(1) * 60_000L)
            .coerceAtLeast(nowMs + 5_000L)
        return copy(
            startTimeUtcMs = nextStart,
            endTimeUtcMs = nextEnd,
            triggerAtUtcMs = nextTrigger,
            deliveredAtUtcMs = 0L,
        )
    }

    fun toJson(): JsonObject = buildJsonObject {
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
        put("rawLocation", rawLocation)
        put("numericId", numericId)
        put("deliveredAtUtcMs", deliveredAtUtcMs)
        gridScope.takeIf { it.isNotBlank() }?.let { put("gridScope", it) }
        seriesId.takeIf { it.isNotBlank() }?.let { put("seriesId", it) }
        put("stageIndex", stageIndex)
        put("recurrenceIntervalMs", recurrenceIntervalMs)
        readyKit?.sanitized()?.let { put("readyKit", encodeReadyKit(it)) }
        gridEventId?.takeIf { it > 0L }?.let { put("gridEventId", it) }
        if (syncState != EventReminderSyncState.LOCAL_ONLY) {
            put("syncState", syncState.name)
        }
    }

    companion object {
        private const val MIN_DURATION_MS = 60_000L

        val reminderJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        private fun encodeReadyKit(kit: EventReadyKit): JsonObject = buildJsonObject {
            kit.outfitFolderId?.let { put("outfitFolderId", it) }
            kit.outfitLabel?.let { put("outfitLabel", it) }
            kit.lookPresetId?.let { put("lookPresetId", it) }
            kit.lookPresetName?.let { put("lookPresetName", it) }
            put(
                "inviteFriendIds",
                buildJsonArray {
                    for (friendId in kit.inviteFriendIds) {
                        add(friendId)
                    }
                },
            )
            put("sendOfflineSlurl", kit.sendOfflineSlurl)
        }

        private fun decodeReadyKit(obj: JsonObject): EventReadyKit {
            val inviteFriends = obj["inviteFriendIds"]?.let { elem ->
                val arr = elem as? JsonArray ?: throw IllegalArgumentException("Expected inviteFriendIds array")
                ArrayList<String>(arr.size).apply {
                    for (item in arr) {
                        val prim = item as? JsonPrimitive ?: throw IllegalArgumentException("Expected friend id string")
                        if (!prim.isString) throw IllegalArgumentException("Expected friend id string")
                        val _ = add(prim.content)
                    }
                }
            } ?: emptyList()
            return EventReadyKit(
                outfitFolderId = obj.strictNullableString("outfitFolderId"),
                outfitLabel = obj.strictNullableString("outfitLabel"),
                lookPresetId = obj.strictNullableString("lookPresetId"),
                lookPresetName = obj.strictNullableString("lookPresetName"),
                inviteFriendIds = inviteFriends,
                sendOfflineSlurl = obj.strictBoolean("sendOfflineSlurl", false),
            )
        }

        fun fromJson(obj: JsonObject): ScheduledEventReminder? = runCatching {
            val id = obj.strictString("id", "").trim()
            val title = obj.strictString("title", "").trim()
            val startTimeUtcMs = obj.strictLong("startTimeUtcMs", 0L)
            if (id.isEmpty() || title.isEmpty() || startTimeUtcMs <= 0L) return null
            val rawEndTimeUtcMs = obj.strictNullableLong("endTimeUtcMs")
            val endTimeUtcMs = (rawEndTimeUtcMs ?: (startTimeUtcMs + 60L * 60_000L))
                .coerceAtLeast(startTimeUtcMs + MIN_DURATION_MS)
            val leadMinutes = obj.strictInt("leadTimeMinutes", ReminderLeadTime.MINUTES_15.minutes).coerceAtLeast(1)
            val rawTriggerAtUtcMs = obj.strictNullableLong("triggerAtUtcMs")
            val triggerAt = rawTriggerAtUtcMs ?: (startTimeUtcMs - leadMinutes * 60_000L)
            val readyKit = when (val rawKit = obj["readyKit"]) {
                null, is JsonNull -> null
                is JsonObject -> decodeReadyKit(rawKit)
                else -> throw IllegalArgumentException("Expected readyKit object")
            }
            ScheduledEventReminder(
                id = id,
                title = title,
                regionName = obj.strictString("regionName", ""),
                localX = obj.strictInt("localX", 128),
                localY = obj.strictInt("localY", 128),
                localZ = obj.strictInt("localZ", 25),
                slurl = obj.strictString("slurl", ""),
                startTimeUtcMs = startTimeUtcMs,
                endTimeUtcMs = endTimeUtcMs,
                leadTimeMinutes = leadMinutes,
                triggerAtUtcMs = triggerAt,
                description = obj.strictString("description", ""),
                rawLocation = obj.strictString("rawLocation", ""),
                numericId = obj.strictInt("numericId", 0).coerceAtLeast(0),
                deliveredAtUtcMs = obj.strictLong("deliveredAtUtcMs", 0L).coerceAtLeast(0L),
                gridScope = obj.strictNullableString("gridScope").orEmpty().trim(),
                seriesId = obj.strictNullableString("seriesId").orEmpty().trim(),
                stageIndex = obj.strictInt("stageIndex", 0).coerceAtLeast(0),
                recurrenceIntervalMs = obj.strictLong("recurrenceIntervalMs", 0L).coerceAtLeast(0L),
                readyKit = readyKit?.sanitized(),
                gridEventId = obj.strictNullableLong("gridEventId")?.takeIf { it > 0L },
                syncState = EventReminderSyncState.fromWire(obj.strictNullableString("syncState")),
            )
        }.getOrNull()

        private fun JsonObject.strictString(key: String, default: String): String {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected string for $key")
            if (!prim.isString) throw IllegalArgumentException("Expected string for $key")
            return prim.content
        }

        private fun JsonObject.strictNullableString(key: String): String? {
            val elem = this[key] ?: return null
            if (elem is JsonNull) return null
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable string for $key")
            if (!prim.isString) throw IllegalArgumentException("Expected nullable string for $key")
            return prim.content
        }

        private fun JsonObject.strictInt(key: String, default: Int): Int {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected int for $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected int for $key")
            return prim.intOrNull ?: throw IllegalArgumentException("Expected int for $key")
        }

        private fun JsonObject.strictLong(key: String, default: Long): Long {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected long for $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected long for $key")
            return prim.longOrNull ?: throw IllegalArgumentException("Expected long for $key")
        }

        private fun JsonObject.strictNullableLong(key: String): Long? {
            val elem = this[key] ?: return null
            if (elem is JsonNull) return null
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable long for $key")
            if (prim.isString) throw IllegalArgumentException("Expected nullable long for $key")
            return prim.longOrNull ?: throw IllegalArgumentException("Expected nullable long for $key")
        }

        private fun JsonObject.strictBoolean(key: String, default: Boolean): Boolean {
            val elem = this[key] ?: return default
            val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected boolean for $key")
            if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected boolean for $key")
            return prim.booleanOrNull ?: throw IllegalArgumentException("Expected boolean for $key")
        }

        fun fromDraft(
            draft: CalendarEventDraft,
            leadTime: ReminderLeadTime,
            nowMs: Long = System.currentTimeMillis(),
            readyKit: EventReadyKit? = null,
            syncState: EventReminderSyncState = draft.syncState,
        ): ScheduledEventReminder = fromDraftMinutes(
            draft = draft,
            leadTimeMinutes = leadTime.minutes,
            nowMs = nowMs,
            readyKit = readyKit,
            syncState = syncState,
        )

        fun fromDraftMinutes(
            draft: CalendarEventDraft,
            leadTimeMinutes: Int,
            nowMs: Long = System.currentTimeMillis(),
            idOverride: String = draft.id,
            seriesId: String = "",
            stageIndex: Int = 0,
            recurrenceIntervalMs: Long = 0L,
            readyKit: EventReadyKit? = null,
            gridEventId: Long? = draft.gridEventId?.takeIf { it > 0L },
            syncState: EventReminderSyncState = draft.syncState,
        ): ScheduledEventReminder {
            val safeLead = leadTimeMinutes.coerceAtLeast(1)
            val desiredTrigger = draft.startTimeUtcMs - safeLead * 60_000L
            val triggerAt = desiredTrigger.coerceAtLeast(nowMs + 5_000L)
            return ScheduledEventReminder(
                id = idOverride,
                title = draft.title,
                regionName = draft.regionName,
                localX = draft.localX,
                localY = draft.localY,
                localZ = draft.localZ,
                slurl = draft.slurl,
                startTimeUtcMs = draft.startTimeUtcMs,
                endTimeUtcMs = draft.endTimeUtcMs.coerceAtLeast(draft.startTimeUtcMs + MIN_DURATION_MS),
                leadTimeMinutes = safeLead,
                triggerAtUtcMs = triggerAt,
                description = draft.description,
                rawLocation = draft.rawLocation,
                gridScope = draft.gridScope,
                seriesId = seriesId.trim(),
                stageIndex = stageIndex.coerceAtLeast(0),
                recurrenceIntervalMs = recurrenceIntervalMs.coerceAtLeast(0L),
                readyKit = readyKit?.sanitized(),
                gridEventId = gridEventId?.takeIf { it > 0L },
                syncState = if ((gridEventId ?: 0L) > 0L) syncState else EventReminderSyncState.LOCAL_ONLY,
            )
        }
    }
}

/**
 * App-private [SharedPreferences] store for [ScheduledEventReminder] records with a shared
 * process-wide [StateFlow] so Event Inspector, Group Notices, and CalendarScreen stay in sync.
 */
object EventReminderStore {
    const val PREFS_NAME = "linkpoint_event_reminders"
    const val KEY_REMINDERS_JSON = "scheduled_reminders_v1"
    const val KEY_NEXT_NUMERIC_ID = "next_numeric_id_v1"

    private val lock = Any()
    private val bootReceiverReconciled = AtomicBoolean(false)
    private val bootReconcileScope = CoroutineScope(SupervisorJob())
    private val activeBootReconcileJobs = CopyOnWriteArrayList<Job>()

    @Volatile
    var bootReconcileDispatcher: CoroutineDispatcher = Dispatchers.IO

    var bootReceiverReconcileDispatcher: CoroutineDispatcher
        get() = bootReconcileDispatcher
        set(value) {
            bootReconcileDispatcher = value
        }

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
     * Dispatches [reconcileBootReceiverOnce] onto [dispatcher] (default [bootReconcileDispatcher],
     * which defaults to [Dispatchers.IO]) using [Context.getApplicationContext] so
     * [app.linkpoint.viewer.MainActivity.onCreate] never performs reminder [SharedPreferences] or
     * [PackageManager] IPCs on the Main thread.
     */
    fun reconcileBootReceiverOnceAsync(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        dispatcher: CoroutineDispatcher = bootReconcileDispatcher,
    ): Job? {
        if (bootReceiverReconciled.get()) return null
        val appContext = context.applicationContext ?: context
        val job = bootReconcileScope.launch(dispatcher, CoroutineStart.LAZY) {
            try {
                reconcileBootReceiverOnce(appContext, nowMs = nowMs)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            }
        }
        val _ = activeBootReconcileJobs.add(job)
        val _ = job.invokeOnCompletion {
            val _ = activeBootReconcileJobs.remove(job)
        }
        val _ = job.start()
        return job
    }

    suspend fun awaitPendingBootReconcileForTesting() {
        while (true) {
            val snapshot = buildList { for (job in activeBootReconcileJobs) add(job) }
            if (snapshot.isEmpty()) return
            for (job in snapshot) {
                job.join()
            }
        }
    }

    suspend fun awaitPendingBootReceiverReconcileForTesting() {
        awaitPendingBootReconcileForTesting()
    }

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
            syncFlowsLocked(current)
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
        val (active, flow) = synchronized(lock) {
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
            var rolledOver = false
            val remaining = buildList(normalized.size) {
                for (item in normalized) {
                    if (item.endTimeUtcMs > nowMs) {
                        add(item)
                    } else if (item.recurrenceIntervalMs > 0L) {
                        add(item.rolledOverPast(nowMs))
                        rolledOver = true
                    }
                }
            }.sortedBy { it.startTimeUtcMs }
            if (migrated || rolledOver || remaining.size != current.size) {
                writeToPrefs(sp, remaining)
            }
            val scopedFlow = scopedFlows.getOrPut(scope) {
                MutableStateFlow(remaining.filter { it.gridScope == scope })
            }
            syncFlowsLocked(remaining)
            remaining to scopedFlow.asStateFlow()
        }
        reconcileBootReceiverOnceWithLoaded(context, active, nowMs)
        return flow
    }

    /** Loads all persisted reminders across all grids sorted by [ScheduledEventReminder.startTimeUtcMs]. */
    fun loadAll(context: Context): List<ScheduledEventReminder> {
        val loaded = synchronized(lock) {
            val current = readFromPrefs(prefs(context))
            syncFlowsLocked(current)
            current
        }
        reconcileBootReceiverOnceWithLoaded(context, loaded)
        return loaded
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
        upsertInternal(prefs(context), reminder).first
    }

    fun upsertAndReturn(context: Context, reminder: ScheduledEventReminder): ScheduledEventReminder = synchronized(lock) {
        upsertInternal(prefs(context), reminder).second
    }

    fun upsertWithResult(
        context: Context,
        reminder: ScheduledEventReminder,
    ): Pair<List<ScheduledEventReminder>, ScheduledEventReminder> = synchronized(lock) {
        upsertInternal(prefs(context), reminder)
    }

    fun markDelivered(
        context: Context,
        reminderId: String,
        deliveredAtUtcMs: Long = System.currentTimeMillis(),
    ): ScheduledEventReminder? = synchronized(lock) {
        val sp = prefs(context)
        val current = readFromPrefs(sp)
        val target = current.firstOrNull { it.id == reminderId } ?: return@synchronized null
        val updatedItem = target.copy(deliveredAtUtcMs = deliveredAtUtcMs.coerceAtLeast(1L))
        val updatedList = current.map { if (it.id == reminderId) updatedItem else it }
        writeToPrefs(sp, updatedList)
        syncFlowsLocked(updatedList)
        updatedItem
    }

    fun remove(context: Context, reminderId: String): List<ScheduledEventReminder> = synchronized(lock) {
        val sp = prefs(context)
        val updated = readFromPrefs(sp).filterNot { it.id == reminderId }
        writeToPrefs(sp, updated)
        syncFlowsLocked(updated)
        updated
    }

    /**
     * Removes all reminders sharing [seriesId] (for example, all multi-stage alarms belonging to
     * a rent lease) and returns the removed entries so callers can cancel their alarms.
     */
    fun removeBySeries(
        context: Context,
        seriesId: String,
    ): List<ScheduledEventReminder> {
        val target = seriesId.trim()
        if (target.isEmpty()) return emptyList()
        return synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            val (removed, remaining) = current.partition { it.seriesId == target }
            if (removed.isNotEmpty()) {
                writeToPrefs(sp, remaining)
                syncFlowsLocked(remaining)
            }
            removed
        }
    }

    /**
     * Updates localized display fields (`title`, `description`, `rawLocation`) in place for all
     * persisted reminders belonging to [seriesId], preserving schedules, rollover timestamps,
     * snoozed trigger times, delivery markers, numeric IDs, and remaining stages.
     *
     * Returns the updated reminders belonging to [seriesId] (or an empty list if none exist).
     */
    fun updateSeriesText(
        context: Context,
        seriesId: String,
        title: String,
        description: String,
        rawLocation: String,
    ): List<ScheduledEventReminder> {
        val target = seriesId.trim()
        if (target.isEmpty()) return emptyList()
        return synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            val updatedSeries = ArrayList<ScheduledEventReminder>()
            var changed = false
            val next = current.map { item ->
                if (item.seriesId == target) {
                    val updatedItem = item.copy(
                        title = title.ifBlank { item.title },
                        description = description,
                        rawLocation = rawLocation,
                    )
                    if (updatedItem != item) {
                        changed = true
                    }
                    val _ = updatedSeries.add(updatedItem)
                    updatedItem
                } else {
                    item
                }
            }
            if (changed) {
                writeToPrefs(sp, next)
                syncFlowsLocked(next)
            }
            updatedSeries
        }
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
     * Removes one-shot reminders whose events have already ended (`endTimeUtcMs <= nowMs`), while
     * rolling recurring reminders (`recurrenceIntervalMs > 0L`) forward into their next cycle.
     * Returns the remaining active reminders across all grids.
     */
    fun pruneExpired(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ScheduledEventReminder> {
        val active = synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            var changed = false
            val remaining = buildList(current.size) {
                for (item in current) {
                    if (item.endTimeUtcMs > nowMs) {
                        add(item)
                    } else if (item.recurrenceIntervalMs > 0L) {
                        add(item.rolledOverPast(nowMs))
                        changed = true
                    } else {
                        changed = true
                    }
                }
            }.sortedBy { it.startTimeUtcMs }
            if (changed) {
                writeToPrefs(sp, remaining)
            }
            syncFlowsLocked(remaining)
            remaining
        }
        reconcileBootReceiverOnceWithLoaded(context, active, nowMs)
        return active
    }

    /**
     * Reconciles server-side login `event_notifications` into the persisted reminder store for
     * [gridScope].
     *
     * - When [remoteSupported] is `false` (for example on OpenSim grids that omit
     *   `event_notifications` at login), this is a no-op so local Android reminders stay intact.
     * - Scopes all additions, updates, and removals strictly to [gridScope].
     * - Preserves all `LOCAL_ONLY` custom events, group notices, rent leases, and Ready Kits.
     * - Preserves custom local lead times and Ready Kits on existing directory reminders that match
     *   an incoming remote event ID.
     * - Removes previously `GRID_SYNCED` reminders for [gridScope] whose `gridEventId` is no longer
     *   present in [notifications].
     */
    fun reconcileGridEventNotifications(
        context: Context,
        gridScope: String,
        notifications: List<LoginEventNotification>,
        remoteSupported: Boolean = true,
        defaultLeadTimeMinutes: Int = ReminderLeadTime.MINUTES_15.minutes,
        nowMs: Long = System.currentTimeMillis(),
    ): GridEventReconciliationResult {
        val scope = normalizeScope(gridScope)
        if (!remoteSupported) {
            return GridEventReconciliationResult(
                activeForGrid = loadForGrid(context, scope),
            )
        }
        val safeDefaultLead = defaultLeadTimeMinutes.coerceAtLeast(1)
        val defaultDurationMs = 60L * 60_000L
        val validRemotes = buildList {
            val seen = HashSet<Long>()
            for (n in notifications) {
                if (n.eventId <= 0L || n.eventDateUtc <= 0L) continue
                if (!seen.add(n.eventId)) continue
                val startMs = n.eventDateUtc * 1_000L
                val endMs = startMs + defaultDurationMs
                if (endMs <= nowMs) continue
                add(n)
            }
        }
        val remoteById = validRemotes.associateBy { it.eventId }

        return synchronized(lock) {
            val sp = prefs(context)
            val current = readFromPrefs(sp)
            var changed = false
            val normalized = current.map { item ->
                if (item.gridScope.isBlank()) {
                    changed = true
                    item.copy(gridScope = scope)
                } else {
                    item
                }
            }
            val (inScope, otherScopes) = normalized.partition { normalizeScope(it.gridScope) == scope }

            val maxExistingId = normalized.maxOfOrNull { it.numericId } ?: 0
            var nextId = maxOf(sp.getInt(KEY_NEXT_NUMERIC_ID, 1), maxExistingId + 1, 1)

            val matchedRemoteIds = HashSet<Long>()
            val added = ArrayList<ScheduledEventReminder>()
            val updated = ArrayList<ScheduledEventReminder>()
            val removed = ArrayList<ScheduledEventReminder>()
            val nextInScope = ArrayList<ScheduledEventReminder>(inScope.size + validRemotes.size)

            for (item in inScope) {
                val effectiveEventId = item.gridEventId?.takeIf { it > 0L }
                    ?: parseDirectoryEventIdFromReminderId(item.id, scope)
                val remote = effectiveEventId?.let { remoteById[it] }
                when {
                    remote != null -> {
                        val _ = matchedRemoteIds.add(remote.eventId)
                        val remoteStartMs = remote.eventDateUtc * 1_000L
                        val preservedDurationMs = (item.endTimeUtcMs - item.startTimeUtcMs).coerceAtLeast(60_000L)
                        val nextStartMs = remoteStartMs
                        val nextEndMs = if (remoteStartMs != item.startTimeUtcMs) {
                            nextStartMs + preservedDurationMs
                        } else {
                            item.endTimeUtcMs.coerceAtLeast(nextStartMs + 60_000L)
                        }
                        val nextTriggerMs = if (remoteStartMs != item.startTimeUtcMs) {
                            (nextStartMs - item.leadTimeMinutes.coerceAtLeast(1) * 60_000L)
                                .coerceAtLeast(nowMs + 5_000L)
                        } else {
                            item.triggerAtUtcMs
                        }
                        val merged = item.copy(
                            title = remote.eventName.trim().ifBlank { item.title },
                            startTimeUtcMs = nextStartMs,
                            endTimeUtcMs = nextEndMs,
                            triggerAtUtcMs = nextTriggerMs,
                            deliveredAtUtcMs = if (remoteStartMs != item.startTimeUtcMs) 0L else item.deliveredAtUtcMs,
                            gridScope = scope,
                            gridEventId = remote.eventId,
                            syncState = EventReminderSyncState.GRID_SYNCED,
                        )
                        val _ = nextInScope.add(merged)
                        if (merged != item) {
                            changed = true
                            val _ = updated.add(merged)
                        }
                    }

                    item.isGridSynced -> {
                        changed = true
                        val _ = removed.add(item)
                    }

                    else -> {
                        val _ = nextInScope.add(item)
                    }
                }
            }

            for (remote in validRemotes) {
                if (remote.eventId in matchedRemoteIds) continue
                val startMs = remote.eventDateUtc * 1_000L
                val endMs = startMs + defaultDurationMs
                val triggerMs = (startMs - safeDefaultLead * 60_000L).coerceAtLeast(nowMs + 5_000L)
                val allocatedNumericId = nextId++
                val created = ScheduledEventReminder(
                    id = EventCalendarIntents.eventDirectoryReminderId(remote.eventId, scope),
                    title = remote.eventName.trim().ifBlank { "Event #${remote.eventId}" },
                    regionName = "",
                    localX = 128,
                    localY = 128,
                    localZ = 25,
                    slurl = "",
                    startTimeUtcMs = startMs,
                    endTimeUtcMs = endMs,
                    leadTimeMinutes = safeDefaultLead,
                    triggerAtUtcMs = triggerMs,
                    numericId = allocatedNumericId,
                    gridScope = scope,
                    gridEventId = remote.eventId,
                    syncState = EventReminderSyncState.GRID_SYNCED,
                )
                changed = true
                val _ = nextInScope.add(created)
                val _ = added.add(created)
            }

            val finalAll = (otherScopes + nextInScope).sortedBy { it.startTimeUtcMs }
            if (changed) {
                writeToPrefs(sp, finalAll, nextNumericId = nextId)
            }
            syncFlowsLocked(finalAll)
            GridEventReconciliationResult(
                added = added,
                updated = updated,
                removed = removed,
                activeForGrid = nextInScope.sortedBy { it.startTimeUtcMs },
            )
        }
    }

    private fun parseDirectoryEventIdFromReminderId(reminderId: String, scope: String): Long? {
        val scopedPrefix = "event_${scope}_"
        if (reminderId.startsWith(scopedPrefix)) {
            return reminderId.removePrefix(scopedPrefix).toLongOrNull()?.takeIf { it > 0L }
        }
        if (reminderId.startsWith("event_")) {
            return reminderId.removePrefix("event_").toLongOrNull()?.takeIf { it > 0L }
        }
        return null
    }

    fun clearAllForTesting(context: Context) {
        synchronized(lock) {
            prefs(context).edit { clear() }
            syncFlowsLocked(emptyList())
            scopedFlows.clear()
            bootReceiverReconciled.set(false)
        }
    }

    private fun upsertInternal(
        sp: SharedPreferences,
        reminder: ScheduledEventReminder,
    ): Pair<List<ScheduledEventReminder>, ScheduledEventReminder> {
        val current = readFromPrefs(sp)
        val existing = current.firstOrNull { it.id == reminder.id }
        val maxExistingId = current.maxOfOrNull { it.numericId } ?: 0
        var nextId = maxOf(sp.getInt(KEY_NEXT_NUMERIC_ID, 1), maxExistingId + 1, 1)
        val assignedNumericId = when {
            reminder.numericId > 0 -> {
                if (reminder.numericId >= nextId) {
                    nextId = reminder.numericId + 1
                }
                reminder.numericId
            }

            existing != null && existing.numericId > 0 -> existing.numericId

            else -> {
                val allocated = nextId
                nextId = allocated + 1
                allocated
            }
        }
        val normalizedReminder = if (reminder.gridScope.isNotBlank()) {
            reminder.copy(gridScope = normalizeScope(reminder.gridScope))
        } else {
            reminder
        }
        val persisted = normalizedReminder.copy(numericId = assignedNumericId)
        val updated = (current.filterNot { it.id == normalizedReminder.id } + persisted).sortedBy { it.startTimeUtcMs }
        writeToPrefs(sp, updated, nextNumericId = nextId)
        syncFlowsLocked(updated)
        return updated to persisted
    }

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readFromPrefs(sp: SharedPreferences): List<ScheduledEventReminder> {
        val raw = sp.getString(KEY_REMINDERS_JSON, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        val parsed = runCatching {
            val arr = ScheduledEventReminder.reminderJson.parseToJsonElement(raw) as? JsonArray
                ?: return emptyList()
            buildList(arr.size) {
                for (elem in arr) {
                    val obj = elem as? JsonObject ?: continue
                    ScheduledEventReminder.fromJson(obj)?.let { add(it) }
                }
            }.sortedBy { it.startTimeUtcMs }
        }.getOrDefault(emptyList())
        if (parsed.isEmpty()) return emptyList()

        // Backward-compatible migration: assign unique monotonic numericIds to legacy records
        // lacking a persisted numericId (or if any legacy records share a numericId).
        val maxExistingId = parsed.maxOfOrNull { it.numericId } ?: 0
        var nextId = maxOf(sp.getInt(KEY_NEXT_NUMERIC_ID, 1), maxExistingId + 1, 1)
        val seenNumericIds = HashSet<Int>(parsed.size)
        var migrated = false
        val normalized = parsed.map { item ->
            if (item.numericId > 0 && seenNumericIds.add(item.numericId)) {
                item
            } else {
                val allocated = nextId++
                val _ = seenNumericIds.add(allocated)
                migrated = true
                item.copy(numericId = allocated)
            }
        }
        if (migrated) {
            writeToPrefs(sp, normalized, nextNumericId = nextId)
        }
        return normalized
    }

    private fun writeToPrefs(
        sp: SharedPreferences,
        reminders: List<ScheduledEventReminder>,
        nextNumericId: Int? = null,
    ) {
        val arr = JsonArray(reminders.map { it.toJson() })
        sp.edit {
            putString(KEY_REMINDERS_JSON, ScheduledEventReminder.reminderJson.encodeToString(JsonArray.serializer(), arr))
            if (nextNumericId != null) {
                putInt(KEY_NEXT_NUMERIC_ID, nextNumericId)
            }
        }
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

    /** Unique data URI for reminder alarm/cancel/action intents so Android never merges distinct reminders. */
    fun reminderIntentUri(reminderId: String): Uri = "linkpoint://event-reminder/${Uri.encode(reminderId)}".toUri()

    /** Checks whether Android 13+ `POST_NOTIFICATIONS` permission is granted (always true on API < 33). */
    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(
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

    fun canScheduleExactAlarms(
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

    fun buildExactAlarmSettingsIntent(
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

    fun openExactAlarmSettings(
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

    /** Deterministic request code for a reminder, preferring its persisted monotonic [ScheduledEventReminder.numericId]. */
    fun alarmRequestCode(reminder: ScheduledEventReminder): Int = alarmRequestCode(reminder.id, reminder.numericId)

    /** Deterministic request code for a given reminder ID and optional persisted [numericId]. */
    fun alarmRequestCode(reminderId: String, numericId: Int = 0): Int = if (numericId > 0) {
        REQUEST_CODE_BASE + numericId
    } else {
        REQUEST_CODE_BASE + (reminderId.hashCode() and REQUEST_CODE_MASK)
    }

    /** Builds the [PendingIntent] delivered to [EventReminderReceiver] when an event alarm fires. */
    fun buildAlarmPendingIntent(
        context: Context,
        reminder: ScheduledEventReminder,
    ): PendingIntent {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            data = reminderIntentUri(reminder.id)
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
            appContext,
            alarmRequestCode(reminder),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildCancelPendingIntent(
        context: Context,
        reminderId: String,
        numericId: Int,
    ): PendingIntent? {
        val appContext = context.applicationContext ?: context
        val intent = Intent(appContext, EventReminderReceiver::class.java).apply {
            action = EventReminderReceiver.ACTION_FIRE_REMINDER
            data = reminderIntentUri(reminderId)
            putExtra(EventReminderReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            appContext,
            alarmRequestCode(reminderId, numericId),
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
        val appContext = context.applicationContext ?: context
        val hasFutureReminder = reminders.any { it.triggerAtUtcMs > nowMs }
        val hasFutureScheduledNotice = app.linkpoint.viewer.groups.ScheduledGroupNoticeWorkScheduler
            .hasFuturePendingNotices(appContext, nowMs)
        val hasFutureImSnooze = app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
            .hasFutureSnoozes(appContext, nowMs)
        val shouldEnable = hasFutureReminder || hasFutureScheduledNotice || hasFutureImSnooze
        val pm = appContext.packageManager ?: return shouldEnable
        val component = ComponentName(appContext, EventReminderBootReceiver::class.java)
        val desiredState = if (shouldEnable) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val _ = runCatching {
            if (pm.getComponentEnabledSetting(component) != desiredState) {
                pm.setComponentEnabledSetting(component, desiredState, PackageManager.DONT_KILL_APP)
            }
        }
        return shouldEnable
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

    fun scheduleReminder(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long,
        sdkInt: Int,
    ): Boolean {
        val (updated, persisted) = EventReminderStore.upsertWithResult(context, reminder)
        val _ = syncBootReceiverState(context, reminders = updated, nowMs = nowMs)
        return scheduleAlarmOnly(context, persisted, nowMs, sdkInt)
    }

    /**
     * Replaces any existing reminders in [seriesId] and schedules one alarm per lead time in
     * [leadTimesMinutes] (e.g., 48h, 24h, 2h before rent expiry).
     *
     * Past lead stages are skipped when a later stage is still in the future; if all stages are
     * already in the past while `draft.startTimeUtcMs > nowMs`, the closest stage is scheduled as
     * an immediate catch-up alert.
     */
    fun scheduleMultiStageReminders(
        context: Context,
        draft: CalendarEventDraft,
        leadTimesMinutes: List<Int>,
        seriesId: String,
        recurrenceIntervalMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ScheduledEventReminder> = scheduleMultiStageReminders(
        context = context,
        draft = draft,
        leadTimesMinutes = leadTimesMinutes,
        seriesId = seriesId,
        recurrenceIntervalMs = recurrenceIntervalMs,
        nowMs = nowMs,
        sdkInt = Build.VERSION.SDK_INT,
    )

    fun scheduleMultiStageReminders(
        context: Context,
        draft: CalendarEventDraft,
        leadTimesMinutes: List<Int>,
        seriesId: String,
        recurrenceIntervalMs: Long,
        nowMs: Long,
        sdkInt: Int,
    ): List<ScheduledEventReminder> {
        val cleanSeries = seriesId.trim().ifEmpty { draft.id }
        val _ = cancelReminderSeries(context, cleanSeries, nowMs)
        val sortedLeads = leadTimesMinutes
            .map { it.coerceAtLeast(1) }
            .distinct()
            .sortedDescending()
            .ifEmpty { ReminderLeadTime.RENT_DEFAULT_STAGES.map { it.minutes } }

        val futureStages = sortedLeads.filter { leadMin ->
            draft.startTimeUtcMs - leadMin * 60_000L > nowMs
        }
        val stagesToSchedule = when {
            futureStages.isNotEmpty() -> futureStages
            draft.startTimeUtcMs > nowMs -> listOf(sortedLeads.last())
            else -> emptyList()
        }

        val scheduled = ArrayList<ScheduledEventReminder>(stagesToSchedule.size)
        for ((index, leadMin) in stagesToSchedule.withIndex()) {
            val stageId = "${cleanSeries}_lead_$leadMin"
            val reminder = ScheduledEventReminder.fromDraftMinutes(
                draft = draft,
                leadTimeMinutes = leadMin,
                nowMs = nowMs,
                idOverride = stageId,
                seriesId = cleanSeries,
                stageIndex = index,
                recurrenceIntervalMs = recurrenceIntervalMs,
            )
            val _ = scheduleReminder(context, reminder, nowMs, sdkInt)
            val persisted = EventReminderStore.findById(context, stageId) ?: reminder
            val _ = scheduled.add(persisted)
        }
        return scheduled
    }

    /**
     * Updates localized display text (`title`, `description`, `rawLocation`) in place for all
     * existing persisted reminders in [seriesId] without canceling or rebuilding stages, preserving
     * rolled-over schedules, snoozed trigger times, delivery state, and canceled stages.
     *
     * Re-registers the [AlarmManager] [PendingIntent] for each updated reminder whose
     * `triggerAtUtcMs > nowMs` so embedded intent extras (such as `EXTRA_EVENT_TITLE`) reflect the
     * new locale.
     */
    fun updateReminderSeriesLocale(
        context: Context,
        seriesId: String,
        draft: CalendarEventDraft,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ScheduledEventReminder> = updateReminderSeriesLocale(
        context = context,
        seriesId = seriesId,
        draft = draft,
        nowMs = nowMs,
        sdkInt = Build.VERSION.SDK_INT,
    )

    internal fun updateReminderSeriesLocale(
        context: Context,
        seriesId: String,
        draft: CalendarEventDraft,
        nowMs: Long,
        sdkInt: Int,
    ): List<ScheduledEventReminder> {
        val cleanSeries = seriesId.trim().ifEmpty { draft.id }
        val updated = EventReminderStore.updateSeriesText(
            context = context,
            seriesId = cleanSeries,
            title = draft.title,
            description = draft.description,
            rawLocation = draft.rawLocation,
        )
        for (reminder in updated) {
            if (reminder.triggerAtUtcMs > nowMs) {
                val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
            }
        }
        return updated
    }

    /**
     * Cancels all pending [AlarmManager] alerts, active notifications, and persisted reminders
     * belonging to [seriesId]. Returns the number of reminders canceled.
     */
    fun cancelReminderSeries(
        context: Context,
        seriesId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val removed = EventReminderStore.removeBySeries(context, seriesId)
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        for (reminder in removed) {
            val existingPi = buildCancelPendingIntent(context, reminder.id, reminder.numericId)
            if (existingPi != null) {
                alarmManager?.cancel(existingPi)
                existingPi.cancel()
            }
            EventReminderNotification.cancel(context, reminder.id, reminder.numericId)
        }
        if (removed.isNotEmpty()) {
            val _ = syncBootReceiverState(context, nowMs = nowMs)
        }
        return removed.size
    }

    /**
     * Reconciles server-side login `event_notifications` into [EventReminderStore], cancels
     * alarms for remotely removed events, and schedules Android alarms for newly added or updated
     * synced events.
     */
    fun reconcileGridEventNotifications(
        context: Context,
        gridScope: String,
        notifications: List<LoginEventNotification>,
        remoteSupported: Boolean = true,
        defaultLeadTimeMinutes: Int = ReminderLeadTime.MINUTES_15.minutes,
        nowMs: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): GridEventReconciliationResult {
        val result = EventReminderStore.reconcileGridEventNotifications(
            context = context,
            gridScope = gridScope,
            notifications = notifications,
            remoteSupported = remoteSupported,
            defaultLeadTimeMinutes = defaultLeadTimeMinutes,
            nowMs = nowMs,
        )
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        for (removed in result.removed) {
            val existingPi = buildCancelPendingIntent(context, removed.id, removed.numericId)
            if (existingPi != null) {
                alarmManager?.cancel(existingPi)
                existingPi.cancel()
            }
            EventReminderNotification.cancel(context, removed.id, removed.numericId)
        }
        for (reminder in result.added) {
            if (reminder.triggerAtUtcMs > nowMs) {
                val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
            }
        }
        for (reminder in result.updated) {
            if (reminder.triggerAtUtcMs > nowMs) {
                val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
            }
        }
        if (result.added.isNotEmpty() || result.updated.isNotEmpty() || result.removed.isNotEmpty()) {
            val _ = syncBootReceiverState(context, nowMs = nowMs)
        }
        return result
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
        val existing = EventReminderStore.findById(context, reminderId)
        val numericId = existing?.numericId ?: 0
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val existingPi = buildCancelPendingIntent(context, reminderId, numericId)
        if (existingPi != null) {
            alarmManager?.cancel(existingPi)
            existingPi.cancel()
        }
        EventReminderNotification.cancel(context, reminderId, numericId)
        val remaining = EventReminderStore.remove(context, reminderId)
        val _ = syncBootReceiverState(context, reminders = remaining, nowMs = nowMs)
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
        nowMs: Long = System.currentTimeMillis(),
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
            val existingPi = buildCancelPendingIntent(context, reminder.id, reminder.numericId)
            if (existingPi != null) {
                alarmManager?.cancel(existingPi)
                existingPi.cancel()
            }
            EventReminderNotification.cancel(context, reminder.id, reminder.numericId)
        }
        if (removed.isNotEmpty()) {
            val _ = syncBootReceiverState(context, nowMs = nowMs)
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
        val updated = existing.copy(
            triggerAtUtcMs = snoozedTriggerMs,
            deliveredAtUtcMs = 0L,
        )
        EventReminderNotification.cancel(context, reminderId, existing.numericId)
        val _ = scheduleReminder(context, updated, nowMs)
        return updated
    }

    /**
     * Prunes expired reminders and reschedules all persisted future reminders after device boot
     * or app update. Overdue reminders whose events have not started yet (`triggerAtUtcMs <= nowMs`
     * and `startTimeUtcMs > nowMs`) are delivered immediately via [EventReminderNotification.deliver]
     * (honoring `Prefs.notifyEventReminders`, Do Not Disturb, foreground status, and duplicate
     * delivery guards via [ScheduledEventReminder.deliveredAtUtcMs]), falling back to an immediate
     * catch-up alarm when notification permission is denied.
     *
     * Returns the number of alarms rescheduled or overdue reminders delivered.
     */
    fun rescheduleAllFutureReminders(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Int = rescheduleAllFutureReminders(context, nowMs, Build.VERSION.SDK_INT)

    fun rescheduleAllFutureReminders(
        context: Context,
        nowMs: Long,
        sdkInt: Int,
    ): Int {
        val active = EventReminderStore.pruneExpired(context, nowMs)
        var handledCount = 0
        for (reminder in active) {
            when {
                reminder.triggerAtUtcMs > nowMs -> {
                    val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
                    handledCount++
                }

                reminder.startTimeUtcMs > nowMs -> {
                    val alreadyDelivered = reminder.deliveredAtUtcMs > 0L &&
                        reminder.deliveredAtUtcMs >= reminder.triggerAtUtcMs
                    if (!alreadyDelivered) {
                        val isEnabled = runCatching { Prefs(context).notifyEventReminders }.getOrDefault(true)
                        val appHost = ViewerHostBridge.hostOrNull(context)
                        val isBusy = appHost?.session?.doNotDisturb?.value == true
                        val isInForeground = appHost?.appInForeground?.value == true
                        val result = EventReminderNotification.deliver(
                            context = context,
                            reminder = reminder,
                            isEnabled = isEnabled,
                            isBusy = isBusy,
                            isInForeground = isInForeground,
                            playForegroundChime = { appHost?.playEventReminderForegroundChime() },
                        )
                        when (result) {
                            EventReminderDeliveryResult.FOREGROUND_CHIME,
                            EventReminderDeliveryResult.BACKGROUND_NOTIFICATION,
                            -> {
                                val _ = EventReminderStore.markDelivered(context, reminder.id, nowMs)
                                handledCount++
                            }

                            EventReminderDeliveryResult.PERMISSION_DENIED -> {
                                val _ = scheduleAlarmOnly(context, reminder, nowMs, sdkInt)
                                handledCount++
                            }

                            EventReminderDeliveryResult.SUPPRESSED_DISABLED,
                            EventReminderDeliveryResult.SUPPRESSED_BUSY,
                            -> {
                                // Suppressed by user preference or Do Not Disturb: skip posting and catch-up alarm.
                            }
                        }
                    }
                }
            }
        }
        val _ = syncBootReceiverState(context, reminders = active, nowMs = nowMs)
        return handledCount
    }

    private fun scheduleAlarmOnly(
        context: Context,
        reminder: ScheduledEventReminder,
        nowMs: Long,
        sdkInt: Int,
    ): Boolean {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return false
        val triggerAtMs = reminder.triggerAtUtcMs.coerceAtLeast(nowMs + 1_000L)
        val pi = buildAlarmPendingIntent(appContext, reminder)
        val useExact = canScheduleExactAlarms(appContext, sdkInt)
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
