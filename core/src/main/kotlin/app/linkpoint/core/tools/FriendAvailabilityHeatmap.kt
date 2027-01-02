package app.linkpoint.core.tools

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import kotlin.math.pow
import kotlin.math.roundToInt

/** Day-of-week filter for the 24-hour availability overlap heatmap. */
enum class AvailabilityDayFilter {
    ALL_DAYS,
    WEEKDAYS,
    WEEKENDS,
}

/** Confidence level derived from observed friend presence sample counts. */
enum class AvailabilityConfidence {
    LOW,
    MEDIUM,
    HIGH,
}

/**
 * Per-friend rolling 7-day x 24-hour UTC presence profile stored strictly on-device.
 *
 * [utcBuckets] has length [FriendAvailabilityHeatmap.BUCKET_COUNT] (`168`), indexed by
 * `((dayOfWeek.value - 1) * 24) + utcHour` where Monday is `0` and Sunday is `6`.
 */
data class FriendPresenceProfile(
    val friendId: UUID,
    val utcBuckets: FloatArray,
    val lastSeenUtcMs: Long,
    val sessionCount: Int,
    val lastDecayUtcMs: Long,
) {
    init {
        require(utcBuckets.size == FriendAvailabilityHeatmap.BUCKET_COUNT) {
            "Expected ${FriendAvailabilityHeatmap.BUCKET_COUNT} UTC buckets, got ${utcBuckets.size}"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FriendPresenceProfile) return false
        return friendId == other.friendId &&
            utcBuckets.contentEquals(other.utcBuckets) &&
            lastSeenUtcMs == other.lastSeenUtcMs &&
            sessionCount == other.sessionCount &&
            lastDecayUtcMs == other.lastDecayUtcMs
    }

    override fun hashCode(): Int {
        var result = friendId.hashCode()
        result = 31 * result + utcBuckets.contentHashCode()
        result = 31 * result + lastSeenUtcMs.hashCode()
        result = 31 * result + sessionCount
        result = 31 * result + lastDecayUtcMs.hashCode()
        return result
    }
}

/** Aggregated availability for one local-time hour column (`0..23`) in the heatmap. */
data class AvailabilityHourSlot(
    val localHour: Int,
    val sltHour: Int,
    val expectedOnlineCount: Float,
    val roundedOnlineCount: Int,
    val totalFriends: Int,
    val intensity: Float,
    val sampleCount: Int,
)

/** A recommended 2-hour meetup window ranked by expected friend overlap. */
data class AvailabilityOverlapWindow(
    val dayOfWeek: DayOfWeek,
    val startUtcInstant: Instant,
    val endUtcInstant: Instant,
    val localStartHour: Int,
    val localEndHour: Int,
    val sltStartHour: Int,
    val sltEndHour: Int,
    val expectedOnlineCount: Int,
    val totalFriends: Int,
    val score: Float,
    val confidence: AvailabilityConfidence,
    val observedSamples: Int,
)

/** Complete overlap computation backing the Plan Meetup sheet. */
data class AvailabilityOverlapSummary(
    val hours: List<AvailabilityHourSlot>,
    val topWindows: List<AvailabilityOverlapWindow>,
    val peakOnlineCount: Int,
    val peakLocalHour: Int,
    val totalFriends: Int,
    val totalSamples: Int,
    val lowConfidenceFriendsCount: Int,
    val hasAnyHistory: Boolean,
)

/**
 * Pure-Kotlin rolling availability aggregation, DST-aware local/SLT mapping, and
 * SLT-tagged meetup invite formatter.
 */
object FriendAvailabilityHeatmap {
    const val DAYS_PER_WEEK: Int = 7
    const val HOURS_PER_DAY: Int = 24
    const val BUCKET_COUNT: Int = DAYS_PER_WEEK * HOURS_PER_DAY
    const val DEFAULT_WINDOW_HOURS: Int = 2
    const val MIN_CONFIDENT_SESSIONS: Int = 3
    const val HIGH_CONFIDENCE_SESSIONS: Int = 8
    const val DECAY_FACTOR_PER_WEEK: Float = 0.85f
    const val MIN_RECORD_INTERVAL_MS: Long = 15L * 60_000L

    private const val WEEK_MS: Double = 7.0 * 24.0 * 60.0 * 60.0 * 1000.0
    private const val MAX_BUCKET_WEIGHT: Float = 12f
    private const val EPSILON_WEIGHT: Float = 0.01f

    /** Returns the UTC bucket index (`0..167`) for [timestampMs]. */
    fun utcBucketIndex(timestampMs: Long): Int {
        val utc = Instant.ofEpochMilli(timestampMs).atZone(ZoneOffset.UTC)
        return utcBucketIndex(utc.dayOfWeek, utc.hour)
    }

    /** Returns the UTC bucket index (`0..167`) for [dayOfWeek] and [utcHour]. */
    fun utcBucketIndex(dayOfWeek: DayOfWeek, utcHour: Int): Int {
        val dayIndex = dayOfWeek.value - 1
        val normalizedHour = utcHour.mod(HOURS_PER_DAY)
        return dayIndex * HOURS_PER_DAY + normalizedHour
    }

    /** Applies rolling weekly exponential decay to [profile] up to [nowMs]. */
    fun applyRollingDecay(
        profile: FriendPresenceProfile,
        nowMs: Long,
    ): FriendPresenceProfile {
        if (nowMs <= profile.lastDecayUtcMs) return profile
        val elapsedWeeks = (nowMs - profile.lastDecayUtcMs).toDouble() / WEEK_MS
        if (elapsedWeeks <= 0.0) return profile
        val factor = DECAY_FACTOR_PER_WEEK.toDouble().pow(elapsedWeeks).toFloat()
        if (factor >= 0.9999f) return profile
        val decayed = FloatArray(BUCKET_COUNT) { idx ->
            val v = profile.utcBuckets[idx] * factor
            if (v < EPSILON_WEIGHT) 0f else v
        }
        return profile.copy(
            utcBuckets = decayed,
            lastDecayUtcMs = nowMs,
        )
    }

    /**
     * Records an online observation for [friendId] at [timestampMs], applying rolling weekly decay
     * and avoiding duplicate session inflation within [MIN_RECORD_INTERVAL_MS].
     */
    fun recordOnlineObservation(
        existing: FriendPresenceProfile?,
        friendId: UUID,
        timestampMs: Long,
    ): FriendPresenceProfile {
        val base = if (existing == null) {
            FriendPresenceProfile(
                friendId = friendId,
                utcBuckets = FloatArray(BUCKET_COUNT),
                lastSeenUtcMs = timestampMs,
                sessionCount = 0,
                lastDecayUtcMs = timestampMs,
            )
        } else {
            applyRollingDecay(existing, timestampMs)
        }
        val bucketIndex = utcBucketIndex(timestampMs)
        val updatedBuckets = base.utcBuckets.copyOf()
        val isDuplicateBurst = existing != null &&
            timestampMs >= existing.lastSeenUtcMs &&
            (timestampMs - existing.lastSeenUtcMs) < MIN_RECORD_INTERVAL_MS
        if (!isDuplicateBurst) {
            updatedBuckets[bucketIndex] = (updatedBuckets[bucketIndex] + 1f).coerceAtMost(MAX_BUCKET_WEIGHT)
        }
        return FriendPresenceProfile(
            friendId = friendId,
            utcBuckets = updatedBuckets,
            lastSeenUtcMs = maxOf(base.lastSeenUtcMs, timestampMs),
            sessionCount = if (isDuplicateBurst) base.sessionCount else base.sessionCount + 1,
            lastDecayUtcMs = maxOf(base.lastDecayUtcMs, timestampMs),
        )
    }

    /**
     * Computes a 24-hour local-time availability heatmap and ranked 2-hour overlap windows
     * for [friendIds], excluding [mutedIds], mapped accurately into [localZone] and
     * [SecondLifeTime.ZONE] (with DST handling at [nowInstant]).
     */
    fun computeOverlap(
        friendIds: Collection<UUID>,
        profilesByFriendId: Map<UUID, FriendPresenceProfile>,
        mutedIds: Set<UUID> = emptySet(),
        dayFilter: AvailabilityDayFilter = AvailabilityDayFilter.ALL_DAYS,
        nowInstant: Instant = Instant.now(),
        localZone: ZoneId = ZoneId.systemDefault(),
        topWindowLimit: Int = 3,
    ): AvailabilityOverlapSummary {
        val eligibleIds = friendIds
            .asSequence()
            .filter { it !in mutedIds }
            .distinct()
            .toList()
        val totalFriends = eligibleIds.size
        val nowMs = nowInstant.toEpochMilli()
        val activeProfiles = eligibleIds.mapNotNull { id ->
            profilesByFriendId[id]?.let { applyRollingDecay(it, nowMs) }
        }
        val totalSamples = activeProfiles.sumOf { it.sessionCount }
        val lowConfidenceFriendsCount = eligibleIds.count { id ->
            (profilesByFriendId[id]?.sessionCount ?: 0) < MIN_CONFIDENT_SESSIONS
        }
        val hasAnyHistory = activeProfiles.any { profile ->
            profile.sessionCount > 0 && profile.utcBuckets.any { it > 0f }
        }

        val allowedDays = daysForFilter(dayFilter)
        val referenceLocalDate = ZonedDateTime.ofInstant(nowInstant, localZone).toLocalDate()
        val nextDateByDay = allowedDays.associateWith { day ->
            nextDateForDayOfWeek(referenceLocalDate, day)
        }

        // Compute per-(day, localHour) expected online friend count by summing per-friend
        // normalized probability for that exact DST-aware UTC bucket.
        val expectedByDayHour = HashMap<Pair<DayOfWeek, Int>, Float>(allowedDays.size * HOURS_PER_DAY)
        val samplesByHour = IntArray(HOURS_PER_DAY)
        val maxWeightByFriend = activeProfiles.associate { profile ->
            val maxW = (profile.utcBuckets.maxOrNull() ?: 0f).coerceAtLeast(1f)
            profile.friendId to maxW
        }

        for (day in allowedDays) {
            val localDate = nextDateByDay.getValue(day)
            for (localHour in 0 until HOURS_PER_DAY) {
                val localZdt = ZonedDateTime.of(localDate, LocalTime.of(localHour, 0), localZone)
                val utcZdt = localZdt.withZoneSameInstant(ZoneOffset.UTC)
                val bucketIdx = utcBucketIndex(utcZdt.dayOfWeek, utcZdt.hour)
                var expected = 0f
                for (profile in activeProfiles) {
                    val weight = profile.utcBuckets[bucketIdx]
                    if (weight > 0f) {
                        val friendMax = maxWeightByFriend[profile.friendId] ?: 1f
                        expected += (weight / friendMax).coerceIn(0f, 1f)
                        samplesByHour[localHour] += 1
                    }
                }
                expectedByDayHour[day to localHour] = expected
            }
        }

        // Build 24 hourly slots averaged/peaked across allowed days (use max across allowed days
        // so weekend/weekday peak clarity matches what the user schedules).
        val sltReferenceDate = nextDateByDay.getValue(allowedDays.first())
        val rawHourlyExpected = FloatArray(HOURS_PER_DAY) { localHour ->
            if (allowedDays.isEmpty()) {
                0f
            } else {
                allowedDays.maxOf { day -> expectedByDayHour[day to localHour] ?: 0f }
            }
        }
        val maxHourlyExpected = rawHourlyExpected.maxOrNull()?.coerceAtLeast(0f) ?: 0f

        val hourSlots = (0 until HOURS_PER_DAY).map { localHour ->
            val expected = rawHourlyExpected[localHour]
            val localZdt = ZonedDateTime.of(sltReferenceDate, LocalTime.of(localHour, 0), localZone)
            val sltZdt = localZdt.withZoneSameInstant(SecondLifeTime.ZONE)
            val intensity = when {
                maxHourlyExpected <= 0f -> 0f
                totalFriends > 0 -> (expected / totalFriends.toFloat()).coerceIn(0f, 1f)
                else -> (expected / maxHourlyExpected).coerceIn(0f, 1f)
            }
            AvailabilityHourSlot(
                localHour = localHour,
                sltHour = sltZdt.hour,
                expectedOnlineCount = expected,
                roundedOnlineCount = expected.roundToInt().coerceIn(0, totalFriends),
                totalFriends = totalFriends,
                intensity = intensity,
                sampleCount = samplesByHour[localHour],
            )
        }

        val confidence = resolveConfidence(
            totalFriends = totalFriends,
            totalSamples = totalSamples,
            lowConfidenceFriendsCount = lowConfidenceFriendsCount,
        )

        val candidateWindows = ArrayList<AvailabilityOverlapWindow>()
        if (hasAnyHistory && totalFriends > 0) {
            for (day in allowedDays) {
                val localDate = nextDateByDay.getValue(day)
                for (startHour in 0 until HOURS_PER_DAY) {
                    val endHour = (startHour + DEFAULT_WINDOW_HOURS) % HOURS_PER_DAY
                    val secondDay = if (startHour + DEFAULT_WINDOW_HOURS >= HOURS_PER_DAY) day.plus(1) else day
                    val scoreH1 = expectedByDayHour[day to startHour] ?: 0f
                    val scoreH2 = expectedByDayHour[secondDay to ((startHour + 1) % HOURS_PER_DAY)]
                        ?: expectedByDayHour[day to ((startHour + 1) % HOURS_PER_DAY)]
                        ?: 0f
                    val avgExpected = (scoreH1 + scoreH2) / 2f
                    if (avgExpected <= 0f) continue
                    val startZdt = ZonedDateTime.of(localDate, LocalTime.of(startHour, 0), localZone)
                    val endZdt = startZdt.plusHours(DEFAULT_WINDOW_HOURS.toLong())
                    val sltStart = startZdt.withZoneSameInstant(SecondLifeTime.ZONE)
                    val sltEnd = endZdt.withZoneSameInstant(SecondLifeTime.ZONE)
                    candidateWindows += AvailabilityOverlapWindow(
                        dayOfWeek = day,
                        startUtcInstant = startZdt.toInstant(),
                        endUtcInstant = endZdt.toInstant(),
                        localStartHour = startHour,
                        localEndHour = endHour,
                        sltStartHour = sltStart.hour,
                        sltEndHour = sltEnd.hour,
                        expectedOnlineCount = avgExpected.roundToInt().coerceIn(1, totalFriends),
                        totalFriends = totalFriends,
                        score = avgExpected,
                        confidence = confidence,
                        observedSamples = totalSamples,
                    )
                }
            }
        }

        // Select top non-overlapping windows (preferring distinct days or non-adjacent hours).
        val sortedCandidates = candidateWindows.sortedWith(
            compareByDescending<AvailabilityOverlapWindow> { it.score }
                .thenBy { it.startUtcInstant },
        )
        val topWindows = ArrayList<AvailabilityOverlapWindow>(topWindowLimit)
        for (candidate in sortedCandidates) {
            if (topWindows.size >= topWindowLimit) break
            val overlapsExisting = topWindows.any { existing ->
                existing.dayOfWeek == candidate.dayOfWeek &&
                    kotlin.math.abs(existing.localStartHour - candidate.localStartHour) < DEFAULT_WINDOW_HOURS
            }
            if (!overlapsExisting) {
                topWindows += candidate
            }
        }

        val peakSlot = hourSlots.maxByOrNull { it.expectedOnlineCount }
        return AvailabilityOverlapSummary(
            hours = hourSlots,
            topWindows = topWindows,
            peakOnlineCount = peakSlot?.roundedOnlineCount ?: 0,
            peakLocalHour = peakSlot?.localHour ?: 20,
            totalFriends = totalFriends,
            totalSamples = totalSamples,
            lowConfidenceFriendsCount = lowConfidenceFriendsCount,
            hasAnyHistory = hasAnyHistory,
        )
    }

    /**
     * Builds a manual 2-hour [AvailabilityOverlapWindow] starting at [localStartHour] for the
     * next matching day under [dayFilter] so users can always schedule even with sparse/no history.
     */
    fun buildWindowForLocalHour(
        localStartHour: Int,
        dayFilter: AvailabilityDayFilter,
        summary: AvailabilityOverlapSummary,
        nowInstant: Instant = Instant.now(),
        localZone: ZoneId = ZoneId.systemDefault(),
    ): AvailabilityOverlapWindow {
        val normalizedHour = localStartHour.mod(HOURS_PER_DAY)
        val allowedDays = daysForFilter(dayFilter)
        val referenceLocalDate = ZonedDateTime.ofInstant(nowInstant, localZone).toLocalDate()
        val chosenDay = allowedDays.first()
        var chosenDate = nextDateForDayOfWeek(referenceLocalDate, chosenDay)
        var startZdt = ZonedDateTime.of(chosenDate, LocalTime.of(normalizedHour, 0), localZone)
        if (!startZdt.toInstant().isAfter(nowInstant)) {
            chosenDate = chosenDate.plusWeeks(1)
            startZdt = ZonedDateTime.of(chosenDate, LocalTime.of(normalizedHour, 0), localZone)
        }
        val endZdt = startZdt.plusHours(DEFAULT_WINDOW_HOURS.toLong())
        val sltStart = startZdt.withZoneSameInstant(SecondLifeTime.ZONE)
        val sltEnd = endZdt.withZoneSameInstant(SecondLifeTime.ZONE)
        val slot = summary.hours.getOrNull(normalizedHour)
        return AvailabilityOverlapWindow(
            dayOfWeek = startZdt.dayOfWeek,
            startUtcInstant = startZdt.toInstant(),
            endUtcInstant = endZdt.toInstant(),
            localStartHour = normalizedHour,
            localEndHour = endZdt.hour,
            sltStartHour = sltStart.hour,
            sltEndHour = sltEnd.hour,
            expectedOnlineCount = slot?.roundedOnlineCount ?: 0,
            totalFriends = summary.totalFriends,
            score = slot?.expectedOnlineCount ?: 0f,
            confidence = resolveConfidence(
                totalFriends = summary.totalFriends,
                totalSamples = summary.totalSamples,
                lowConfidenceFriendsCount = summary.lowConfidenceFriendsCount,
            ),
            observedSamples = summary.totalSamples,
        )
    }

    /**
     * Formats an IM meetup invite containing an explicit SLT timestamp (`h:mm a SLT`) guaranteed
     * to be parsed into local-time conversion chips by [SecondLifeTime.extractTimeExpressions].
     */
    fun formatMeetupInviteMessage(
        title: String,
        startInstant: Instant,
        endInstant: Instant,
        venueLabel: String = "",
        slurl: String = "",
    ): String {
        val sltStart = ZonedDateTime.ofInstant(startInstant, SecondLifeTime.ZONE)
        val sltEnd = ZonedDateTime.ofInstant(endInstant, SecondLifeTime.ZONE)
        val dayShort = sltStart.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        val startSltStr = "${sltStart.format(timeFormatter)} SLT"
        val endSltStr = "${sltEnd.format(timeFormatter)} SLT"
        val cleanTitle = title.trim().ifEmpty { "Meetup" }
        val cleanVenue = venueLabel.trim()
        val cleanSlurl = slurl.trim()
        return buildString {
            append(cleanTitle)
            append(": ")
            append(dayShort)
            append(" ")
            append(startSltStr)
            append(" - ")
            append(endSltStr)
            if (cleanVenue.isNotEmpty()) {
                append(" at ")
                append(cleanVenue)
            }
            if (cleanSlurl.isNotEmpty()) {
                append(" ")
                append(cleanSlurl)
            }
        }
    }

    /** Formats a single hour (`0..23`) in short 12-hour format (e.g. `8 PM`). */
    fun formatShortHour(hour24: Int, locale: Locale = Locale.US): String {
        val localTime = LocalTime.of(hour24.mod(HOURS_PER_DAY), 0)
        return localTime.format(DateTimeFormatter.ofPattern("h a", locale))
    }

    /** Formats an instant as `h:mm a` in [zoneId]. */
    fun formatClockTime(instant: Instant, zoneId: ZoneId, locale: Locale = Locale.getDefault()): String = ZonedDateTime.ofInstant(instant, zoneId).format(DateTimeFormatter.ofPattern("h:mm a", locale))

    private fun daysForFilter(filter: AvailabilityDayFilter): List<DayOfWeek> = when (filter) {
        AvailabilityDayFilter.ALL_DAYS -> DayOfWeek.entries

        AvailabilityDayFilter.WEEKDAYS -> listOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY,
        )

        AvailabilityDayFilter.WEEKENDS -> listOf(
            DayOfWeek.SATURDAY,
            DayOfWeek.SUNDAY,
        )
    }

    private fun nextDateForDayOfWeek(referenceDate: LocalDate, targetDay: DayOfWeek): LocalDate = referenceDate.with(TemporalAdjusters.nextOrSame(targetDay))

    private fun resolveConfidence(
        totalFriends: Int,
        totalSamples: Int,
        lowConfidenceFriendsCount: Int,
    ): AvailabilityConfidence {
        if (totalFriends <= 0 || totalSamples == 0) return AvailabilityConfidence.LOW
        if (lowConfidenceFriendsCount > 0) return AvailabilityConfidence.LOW
        val avgSamples = totalSamples.toFloat() / totalFriends.toFloat()
        return when {
            avgSamples >= HIGH_CONFIDENCE_SESSIONS -> AvailabilityConfidence.HIGH
            avgSamples >= MIN_CONFIDENT_SESSIONS -> AvailabilityConfidence.MEDIUM
            else -> AvailabilityConfidence.LOW
        }
    }
}
