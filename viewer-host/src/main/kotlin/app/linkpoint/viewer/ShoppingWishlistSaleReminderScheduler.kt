package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderSyncState
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.ShoppingWishlistItem

/** Outcome of attempting to schedule a local pre-expiry reminder for a wishlist sale item. */
enum class SaleReminderScheduleStatus {
    SCHEDULED_EXACT,
    SCHEDULED_INEXACT,
    PERMISSION_DENIED,
    INVALID_DEADLINE,
}

/**
 * Schedules and cancels local pre-expiry sale reminders for [ShoppingWishlistItem] entries by
 * reusing [EventReminderScheduler] and honoring Android 13+ notification permissions.
 */
object ShoppingWishlistSaleReminderScheduler {
    private const val REMINDER_ID_PREFIX = "wishlist_sale_"
    private const val MIN_FUTURE_TRIGGER_BUFFER_MS = 5_000L

    /** Deterministic local reminder ID for a wishlist item. */
    fun reminderIdForItem(itemId: String): String = "$REMINDER_ID_PREFIX${itemId.trim()}"

    /**
     * Builds a [ScheduledEventReminder] representing a pre-expiry alert for [item], or returns
     * `null` if [item.saleEndsAtMs] is missing or already expired relative to [nowMs].
     */
    fun buildReminder(
        item: ShoppingWishlistItem,
        nowMs: Long = System.currentTimeMillis(),
        leadTimeMinutes: Int = item.reminderLeadTimeMinutes ?: ShoppingWishlistItem.DEFAULT_REMINDER_LEAD_TIME_MINUTES,
    ): ScheduledEventReminder? {
        val endsAt = item.saleEndsAtMs ?: return null
        if (endsAt <= nowMs) return null
        val safeLead = leadTimeMinutes.coerceAtLeast(1)
        val rawTrigger = endsAt - safeLead * 60_000L
        val triggerAt = rawTrigger.coerceAtLeast(nowMs + MIN_FUTURE_TRIGGER_BUFFER_MS).coerceAtMost(endsAt)
        val slurl = item.resolvedSlurl()
        return ScheduledEventReminder(
            id = reminderIdForItem(item.id),
            title = item.title,
            regionName = item.regionName,
            localX = item.x,
            localY = item.y,
            localZ = item.z,
            slurl = slurl,
            startTimeUtcMs = endsAt,
            endTimeUtcMs = endsAt,
            leadTimeMinutes = safeLead,
            triggerAtUtcMs = triggerAt,
            description = item.creatorName,
            rawLocation = item.regionName,
            gridScope = item.gridScope,
            syncState = EventReminderSyncState.LOCAL_ONLY,
        )
    }

    /**
     * Schedules a local pre-expiry reminder for [item] when notifications are permitted.
     * Injectable lambdas support deterministic unit tests without Android AlarmManager mocks.
     */
    fun scheduleSaleReminder(
        context: Context,
        item: ShoppingWishlistItem,
        nowMs: Long = System.currentTimeMillis(),
        leadTimeMinutes: Int = item.reminderLeadTimeMinutes ?: ShoppingWishlistItem.DEFAULT_REMINDER_LEAD_TIME_MINUTES,
        hasPermission: (Context) -> Boolean = EventReminderScheduler::hasNotificationPermission,
        schedule: (Context, ScheduledEventReminder) -> Boolean = EventReminderScheduler::scheduleReminder,
    ): SaleReminderScheduleStatus {
        val reminder = buildReminder(
            item = item,
            nowMs = nowMs,
            leadTimeMinutes = leadTimeMinutes,
        ) ?: return SaleReminderScheduleStatus.INVALID_DEADLINE
        if (!hasPermission(context)) {
            return SaleReminderScheduleStatus.PERMISSION_DENIED
        }
        val usedExact = schedule(context, reminder)
        return if (usedExact) {
            SaleReminderScheduleStatus.SCHEDULED_EXACT
        } else {
            SaleReminderScheduleStatus.SCHEDULED_INEXACT
        }
    }

    /** Cancels any pending local sale reminder associated with [itemId]. */
    fun cancelSaleReminder(
        context: Context,
        itemId: String,
        cancel: (Context, String) -> Unit = EventReminderScheduler::cancelReminder,
    ) {
        val cleanId = itemId.trim()
        if (cleanId.isEmpty()) return
        cancel(context, reminderIdForItem(cleanId))
    }
}
