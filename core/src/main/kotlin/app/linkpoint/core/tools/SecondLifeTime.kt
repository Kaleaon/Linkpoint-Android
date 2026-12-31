package app.linkpoint.core.tools

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * A parsed timezone-tagged time expression extracted from chat or group notice text,
 * together with its converted instant and local [ZonedDateTime].
 */
data class ExtractedSltTime(
    val matchedText: String,
    val sourceZoneToken: String,
    val sourceZoneId: ZoneId,
    val resolvedInstant: Instant,
    val localDateTime: ZonedDateTime,
    val dayOffsetFromReference: Long,
)

/**
 * Canonical Second Life Time (`America/Los_Angeles`) zone definition, deterministic clock
 * helpers, and timezone-tagged time expression parser shared across `:core`, HUD, chat,
 * group notices, and calendar export.
 */
object SecondLifeTime {
    /** Single canonical Second Life Time zone (`America/Los_Angeles`), tracking PST/PDT DST automatically. */
    val ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

    private val PST_OFFSET: ZoneId = ZoneOffset.ofHours(-8)
    private val PDT_OFFSET: ZoneId = ZoneOffset.ofHours(-7)

    /**
     * Matches explicit timezone-tagged 12-hour (`7pm SLT`, `7:30 PM PST`, `12:00am UTC`) and
     * 24-hour (`19:00 SLT`, `09:30 PST`, `23:45 GMT`) time expressions while ignoring bare
     * numbers or untagged clock strings.
     */
    private val TAGGED_TIME_REGEX = Regex(
        """\b(?:(1[0-2]|0?[1-9])(?::([0-5]\d))?\s*(am|pm)|([01]?\d|2[0-3]):([0-5]\d))\s+(SLT|PST|PDT|UTC|GMT)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Returns the current [ZonedDateTime] in Second Life Time using [clock]. */
    fun nowSlt(clock: Clock = Clock.system(ZONE)): ZonedDateTime = ZonedDateTime.now(clock.withZone(ZONE))

    /** Returns `true` when [instant] falls in Pacific Daylight Time (PDT) in [ZONE]. */
    fun isDaylightSavingTime(instant: Instant): Boolean = ZONE.rules.isDaylightSavings(instant)

    /**
     * Returns the milliseconds remaining until the next whole-minute boundary according to [clock],
     * always in `1L..60_000L` so live UI clocks can suspend cleanly without busy polling.
     */
    fun millisUntilNextMinute(clock: Clock = Clock.systemUTC()): Long {
        val elapsedInMinute = clock.millis().mod(60_000L)
        return (60_000L - elapsedInMinute).coerceIn(1L, 60_000L)
    }

    /** Resolves an explicit Second Life / UTC timezone token to its [ZoneId], or `null` if unsupported. */
    fun resolveZoneToken(token: String): ZoneId? = when (token.trim().uppercase()) {
        "SLT" -> ZONE
        "PST" -> PST_OFFSET
        "PDT" -> PDT_OFFSET
        "UTC", "GMT" -> ZoneOffset.UTC
        else -> null
    }

    /**
     * Extracts explicit timezone-tagged time expressions (`SLT`, `PST`, `PDT`, `UTC`, `GMT`)
     * from [text] in both 12-hour and 24-hour formats and converts each to [localZone] using
     * the date from [clock]. Duplicate resolved instants with the same source zone token are
     * deduplicated while preserving first-seen order.
     */
    fun extractTimeExpressions(
        text: String,
        clock: Clock = Clock.systemUTC(),
        localZone: ZoneId = ZoneId.systemDefault(),
    ): List<ExtractedSltTime> {
        if (text.isBlank()) return emptyList()
        val nowInstant = clock.instant()
        val referenceLocalDate = ZonedDateTime.ofInstant(nowInstant, localZone).toLocalDate()
        val seen = LinkedHashSet<Pair<Instant, String>>()
        val results = mutableListOf<ExtractedSltTime>()
        for (match in TAGGED_TIME_REGEX.findAll(text)) {
            val parsed = parseTaggedMatch(match, nowInstant) ?: continue
            val (sourceToken, sourceZone, instant) = parsed
            if (!seen.add(instant to sourceToken)) continue
            val localDateTime = ZonedDateTime.ofInstant(instant, localZone)
            val dayOffset = ChronoUnit.DAYS.between(referenceLocalDate, localDateTime.toLocalDate())
            results += ExtractedSltTime(
                matchedText = match.value.trim(),
                sourceZoneToken = sourceToken,
                sourceZoneId = sourceZone,
                resolvedInstant = instant,
                localDateTime = localDateTime,
                dayOffsetFromReference = dayOffset,
            )
        }
        return results
    }

    /**
     * Parses the first explicit timezone-tagged 12-hour or 24-hour time expression in [text]
     * into the next upcoming [Instant] after [now] (advancing by one day in the matched zone
     * when today's occurrence is at or before [now]).
     */
    fun parseNextTaggedTimeInstant(
        text: String,
        now: Instant,
    ): Instant? {
        val match = TAGGED_TIME_REGEX.find(text) ?: return null
        val (_, sourceZone, baseInstant) = parseTaggedMatch(match, now) ?: return null
        var candidate = ZonedDateTime.ofInstant(baseInstant, sourceZone)
        if (!candidate.toInstant().isAfter(now)) {
            candidate = candidate.plusDays(1)
        }
        return candidate.toInstant()
    }

    private fun parseTaggedMatch(
        match: MatchResult,
        referenceInstant: Instant,
    ): Triple<String, ZoneId, Instant>? {
        val sourceToken = match.groupValues[6].uppercase()
        val sourceZone = resolveZoneToken(sourceToken) ?: return null
        val ampmHourRaw = match.groupValues[1]
        val (hour24, minute) = if (ampmHourRaw.isNotEmpty()) {
            val h12 = ampmHourRaw.toIntOrNull() ?: return null
            val mm = match.groupValues[2].toIntOrNull() ?: 0
            val ampm = match.groupValues[3]
            if (h12 !in 1..12 || mm !in 0..59) return null
            to24Hour(h12, ampm) to mm
        } else {
            val h24 = match.groupValues[4].toIntOrNull() ?: return null
            val mm = match.groupValues[5].toIntOrNull() ?: return null
            if (h24 !in 0..23 || mm !in 0..59) return null
            h24 to mm
        }
        val sourceDate = LocalDate.from(ZonedDateTime.ofInstant(referenceInstant, sourceZone))
        val instant = ZonedDateTime.of(sourceDate, LocalTime.of(hour24, minute), sourceZone).toInstant()
        return Triple(sourceToken, sourceZone, instant)
    }

    internal fun to24Hour(hour: Int, ampm: String): Int {
        if (ampm.isEmpty()) return hour.coerceIn(0, 23)
        val h = hour % 12
        return if (ampm.equals("pm", ignoreCase = true)) h + 12 else h
    }
}
