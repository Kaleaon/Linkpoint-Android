package app.linkpoint.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Parses Second Life / OpenSim `AvatarPropertiesReply.BornOn` strings into resident account age
 * in whole days.
 */
object RadarAvatarAgeParser {

    private val FORMATTERS: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("M/d/yyyy", Locale.ROOT),
        DateTimeFormatter.ISO_LOCAL_DATE,
    )

    /**
     * Parses [bornOn] (typically `MM/dd/yyyy`, or `M/d/yyyy` / `yyyy-MM-dd`) and returns the
     * non-negative resident account age in days relative to [nowMs] in UTC, or `null` if [bornOn]
     * is blank or unparseable.
     */
    fun parseAgeDays(bornOn: String?, nowMs: Long): Int? {
        val trimmed = bornOn?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val birthDate = parseBirthDate(trimmed) ?: return null
        val todayUtc = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate()
        val days = ChronoUnit.DAYS.between(birthDate, todayUtc)
        return days.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun parseBirthDate(value: String): LocalDate? {
        for (formatter in FORMATTERS) {
            try {
                return LocalDate.parse(value, formatter)
            } catch (_: DateTimeParseException) {
                // Try next supported simulator date format.
            }
        }
        return null
    }
}
