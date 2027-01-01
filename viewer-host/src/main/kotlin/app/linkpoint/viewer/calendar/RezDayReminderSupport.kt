package app.linkpoint.viewer.calendar

import app.linkpoint.core.cache.GridCacheKey
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/**
 * Parsed resident rez-day calendar date (`month` 1..12, `dayOfMonth` 1..31, optional `birthYear`).
 */
data class RezDayDate(
    val month: Int,
    val dayOfMonth: Int,
    val birthYear: Int? = null,
) {
    /**
     * Resolves this rez day within [year], mapping February 29 to February 28 on non-leap years
     * so annual rollover never skips a year.
     */
    fun dateInYear(year: Int): LocalDate {
        val resolvedDay = if (month == 2 && dayOfMonth == 29 && !Year.isLeap(year.toLong())) {
            28
        } else {
            dayOfMonth.coerceAtMost(YearMonth.of(year, month).lengthOfMonth())
        }
        return LocalDate.of(year, month, resolvedDay)
    }

    /** Returns the next anniversary date on or after [today]. */
    fun nextAnniversaryDate(today: LocalDate): LocalDate {
        val thisYear = dateInYear(today.year)
        return if (!thisYear.isBefore(today)) {
            thisYear
        } else {
            dateInYear(today.year + 1)
        }
    }

    /** Returns the number of calendar days (`0..366`) from [today] until the next rez day. */
    fun daysUntilNextRezDay(today: LocalDate): Int = ChronoUnit.DAYS.between(today, nextAnniversaryDate(today)).toInt().coerceAtLeast(0)
}

/**
 * Calendar account age broken into whole years, remaining months, and remaining days.
 */
data class AccountAge(
    val years: Int,
    val months: Int,
    val days: Int,
)

/**
 * Pure-Kotlin parsing, countdown, and annual [ScheduledEventReminder] adapter for resident rez days.
 */
object RezDayReminderSupport {
    const val REMINDER_ID_PREFIX = "rez_day_"
    const val SERIES_ID_PREFIX = "rez_day_"
    const val ANNUAL_RECURRENCE_INTERVAL_MS = 365L * 86_400_000L
    const val UPCOMING_BADGE_WINDOW_DAYS = 7
    internal const val DEFAULT_REMINDER_HOUR = 9

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 9999
    private const val MIN_DURATION_MS = 60_000L

    private val isoDateRegex = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")
    private val usDateRegex = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""")
    private val seriesRegex = Regex(
        """^rez_day_([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})_(\d{2})_(\d{2})$""",
    )
    private val trailingUuidRegex = Regex(
        """_([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$""",
    )

    /**
     * Parses common Second Life and OpenSim `bornOn` formats (`MM/dd/yyyy`, `M/d/yyyy`,
     * `yyyy-MM-dd`, with optional trailing time component). Returns `null` when blank or invalid.
     */
    fun parseBornOn(raw: String?): RezDayDate? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val dateToken = trimmed
            .substringBefore(' ')
            .substringBefore('T')
            .trim()
        if (dateToken.isEmpty()) return null

        isoDateRegex.matchEntire(dateToken)?.let { match ->
            val year = match.groupValues[1].toIntOrNull() ?: return null
            val month = match.groupValues[2].toIntOrNull() ?: return null
            val day = match.groupValues[3].toIntOrNull() ?: return null
            return validatedRezDay(year = year, month = month, day = day)
        }

        usDateRegex.matchEntire(dateToken)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return null
            val day = match.groupValues[2].toIntOrNull() ?: return null
            val year = match.groupValues[3].toIntOrNull() ?: return null
            return validatedRezDay(year = year, month = month, day = day)
        }

        return null
    }

    private fun validatedRezDay(year: Int, month: Int, day: Int): RezDayDate? {
        if (year !in MIN_YEAR..MAX_YEAR || month !in 1..12) return null
        val maxDay = YearMonth.of(year, month).lengthOfMonth()
        if (day !in 1..maxDay) return null
        return RezDayDate(month = month, dayOfMonth = day, birthYear = year)
    }

    /**
     * Computes calendar account age from a raw `bornOn` string relative to [today].
     * Returns `null` when [bornOn] is blank, unparseable, missing a birth year, or in the future.
     */
    fun computeAccountAge(
        bornOn: String?,
        today: LocalDate = LocalDate.now(),
    ): AccountAge? {
        val parsed = parseBornOn(bornOn) ?: return null
        val birthYear = parsed.birthYear ?: return null
        val birthDate = parsed.dateInYear(birthYear)
        if (birthDate.isAfter(today)) return null
        val period = Period.between(birthDate, today)
        return AccountAge(
            years = period.years.coerceAtLeast(0),
            months = period.months.coerceAtLeast(0),
            days = period.days.coerceAtLeast(0),
        )
    }

    /**
     * Formats an [AccountAge] as years and months (when `years > 0` and `months > 0`),
     * years only, months only, or days only. Label providers allow localized `<plurals>` injection.
     */
    fun formatAccountAge(
        age: AccountAge,
        yearsLabel: (Int) -> String = { if (it == 1) "1 year" else "$it years" },
        monthsLabel: (Int) -> String = { if (it == 1) "1 month" else "$it months" },
        daysLabel: (Int) -> String = { if (it == 1) "1 day" else "$it days" },
        joiner: String = ", ",
    ): String = when {
        age.years > 0 && age.months > 0 -> "${yearsLabel(age.years)}$joiner${monthsLabel(age.months)}"
        age.years > 0 -> yearsLabel(age.years)
        age.months > 0 -> monthsLabel(age.months)
        else -> daysLabel(age.days)
    }

    fun normalizeGridScope(gridScope: String): String = gridScope.trim().takeIf { it.isNotEmpty() }?.let(GridCacheKey::sanitize) ?: GridCacheKey.DEFAULT

    fun reminderId(residentId: UUID, gridScope: String): String = "${REMINDER_ID_PREFIX}${normalizeGridScope(gridScope)}_$residentId"

    fun seriesId(residentId: UUID, rezDay: RezDayDate): String = "${SERIES_ID_PREFIX}${residentId}_%02d_%02d".format(Locale.ROOT, rezDay.month, rezDay.dayOfMonth)

    fun isRezDayReminder(reminder: ScheduledEventReminder): Boolean = reminder.id.startsWith(REMINDER_ID_PREFIX) || reminder.seriesId.startsWith(SERIES_ID_PREFIX)

    fun extractResidentId(reminder: ScheduledEventReminder): UUID? {
        seriesRegex.matchEntire(reminder.seriesId)?.let { match ->
            return runCatching { UUID.fromString(match.groupValues[1]) }.getOrNull()
        }
        if (reminder.id.startsWith(REMINDER_ID_PREFIX)) {
            trailingUuidRegex.find(reminder.id)?.let { match ->
                return runCatching { UUID.fromString(match.groupValues[1]) }.getOrNull()
            }
        }
        return null
    }

    fun extractRezDayDate(reminder: ScheduledEventReminder): RezDayDate? {
        val match = seriesRegex.matchEntire(reminder.seriesId) ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val leapMaxDay = YearMonth.of(2024, month).lengthOfMonth()
        if (day !in 1..leapMaxDay) return null
        return RezDayDate(month = month, dayOfMonth = day)
    }

    /**
     * Builds a grid-scoped annual recurring [ScheduledEventReminder] for a resident's rez day
     * with a `secondlife:///app/agent/<uuid>/im` quick-IM action URI.
     */
    fun buildRezDayReminder(
        residentId: UUID,
        rezDay: RezDayDate,
        gridScope: String,
        title: String,
        description: String = "",
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ScheduledEventReminder {
        val normalizedScope = normalizeGridScope(gridScope)
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val targetDate = rezDay.nextAnniversaryDate(today)
        val morningStartMs = targetDate.atTime(DEFAULT_REMINDER_HOUR, 0).atZone(zoneId).toInstant().toEpochMilli()
        val endOfDayMs = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1_000L
        val startMs = if (targetDate == today && morningStartMs <= nowMs) {
            (nowMs + 60_000L).coerceAtMost((endOfDayMs - MIN_DURATION_MS).coerceAtLeast(nowMs + 5_000L))
        } else {
            morningStartMs
        }
        val leadMinutes = ReminderLeadTime.MINUTES_15.minutes
        val triggerMs = (startMs - leadMinutes * 60_000L).coerceAtLeast(nowMs + 5_000L)
        return ScheduledEventReminder(
            id = reminderId(residentId, normalizedScope),
            title = title,
            regionName = "",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife:///app/agent/$residentId/im",
            startTimeUtcMs = startMs,
            endTimeUtcMs = maxOf(endOfDayMs, startMs + MIN_DURATION_MS),
            leadTimeMinutes = leadMinutes,
            triggerAtUtcMs = triggerMs,
            description = description,
            gridScope = normalizedScope,
            seriesId = seriesId(residentId, rezDay),
            recurrenceIntervalMs = ANNUAL_RECURRENCE_INTERVAL_MS,
        )
    }

    /**
     * Rolls an expired annual rez-day reminder forward to its next calendar anniversary after
     * [nowMs], mapping February 29 to February 28 on non-leap years and back to February 29 on
     * leap years.
     */
    fun rollOverRezDayReminder(
        reminder: ScheduledEventReminder,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ScheduledEventReminder {
        if (reminder.endTimeUtcMs > nowMs) return reminder
        val rezDay = extractRezDayDate(reminder) ?: run {
            val date = Instant.ofEpochMilli(reminder.startTimeUtcMs).atZone(zoneId).toLocalDate()
            RezDayDate(month = date.monthValue, dayOfMonth = date.dayOfMonth)
        }
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        var targetDate = rezDay.nextAnniversaryDate(today)
        var endOfDayMs = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1_000L
        if (endOfDayMs <= nowMs) {
            targetDate = rezDay.dateInYear(targetDate.year + 1)
            endOfDayMs = targetDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1_000L
        }
        val nextStartMs = targetDate.atTime(DEFAULT_REMINDER_HOUR, 0).atZone(zoneId).toInstant().toEpochMilli()
        val nextTriggerMs = (nextStartMs - reminder.leadTimeMinutes.coerceAtLeast(1) * 60_000L)
            .coerceAtLeast(nowMs + 5_000L)
        return reminder.copy(
            startTimeUtcMs = nextStartMs,
            endTimeUtcMs = maxOf(endOfDayMs, nextStartMs + MIN_DURATION_MS),
            triggerAtUtcMs = nextTriggerMs,
            deliveredAtUtcMs = 0L,
        )
    }

    /**
     * Maps resident UUIDs to days until their scheduled rez day when within `0..maxDaysAhead`.
     * Operates strictly on locally stored reminders with zero grid traffic.
     */
    fun upcomingRezDayDaysByResidentId(
        reminders: List<ScheduledEventReminder>,
        nowMs: Long = System.currentTimeMillis(),
        maxDaysAhead: Int = UPCOMING_BADGE_WINDOW_DAYS,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Map<UUID, Int> {
        if (reminders.isEmpty() || maxDaysAhead < 0) return emptyMap()
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val result = LinkedHashMap<UUID, Int>()
        for (reminder in reminders) {
            if (!isRezDayReminder(reminder)) continue
            val residentId = extractResidentId(reminder) ?: continue
            val days = extractRezDayDate(reminder)?.daysUntilNextRezDay(today)
                ?: ChronoUnit.DAYS.between(
                    today,
                    Instant.ofEpochMilli(reminder.startTimeUtcMs).atZone(zoneId).toLocalDate(),
                ).toInt()
            if (days in 0..maxDaysAhead) {
                val existing = result[residentId]
                if (existing == null || days < existing) {
                    result[residentId] = days
                }
            }
        }
        return result
    }
}
