package app.linkpoint.viewer.land

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * ISO-like `YYYY-MM-DD HH:MM` input formatting and parsing for rent lease expiry fields.
 *
 * Kept outside `viewer/ui` with [Locale.ROOT] so editable machine-parseable date-time inputs
 * stay stable across locales while user-facing display labels route through `LocaleFormatters`.
 */
internal object LandWatchdogTimeFormat {
    private val INPUT_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

    fun formatInput(
        epochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String = INPUT_FORMATTER.format(Instant.ofEpochMilli(epochMs).atZone(zoneId))

    fun parseInput(
        raw: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val clean = raw.trim().replace(' ', 'T')
        if (clean.isEmpty()) return null
        return try {
            LocalDateTime.parse(clean).atZone(zoneId).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
