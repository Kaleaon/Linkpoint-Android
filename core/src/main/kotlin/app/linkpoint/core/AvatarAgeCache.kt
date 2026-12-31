package app.linkpoint.core

import app.linkpoint.core.model.NearbyAvatar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/**
 * Bounded, session-scoped cache and throttled background fetcher for avatar account ages.
 *
 * Hydrates `bornOn` dates via rate-limited `AvatarPropertiesRequest` lookups, reuses any
 * `AvatarPropertiesReply` already received (such as from `ViewerSession.requestProfile`),
 * prioritizes chat-range avatars first, deduplicates in-flight and queued requests, and applies
 * a per-avatar negative-cache backoff on timeout or unparseable replies so crowded regions never
 * flood the UDP circuit.
 */
class AvatarAgeCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxConcurrentRequests: Int = DEFAULT_MAX_CONCURRENT_REQUESTS,
    private val requestSpacingMs: Long = DEFAULT_REQUEST_SPACING_MS,
    private val requestTimeoutMs: Long = DEFAULT_REQUEST_TIMEOUT_MS,
    private val negativeCacheBackoffMs: Long = DEFAULT_NEGATIVE_CACHE_BACKOFF_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val birthDates = object : LinkedHashMap<UUID, LocalDate>(maxEntries.coerceAtLeast(16), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, LocalDate>?): Boolean = size > maxEntries
    }
    private val negativeBackoffUntil = object : LinkedHashMap<UUID, Long>(maxEntries.coerceAtLeast(16), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, Long>?): Boolean = size > maxEntries
    }
    private val pendingPriority = LinkedHashMap<UUID, Double>()
    private val inFlight = HashSet<UUID>()
    private var generation: Long = 0L
    private var pumpJob: Job? = null
    private var activeJobs = HashSet<Job>()

    /**
     * Returns the cached account age in whole days for [avatarId], or `null` if unknown/pending.
     */
    fun getAgeDays(avatarId: UUID): Int? {
        val birthDate = synchronized(lock) { birthDates[avatarId] } ?: return null
        return computeAgeDays(birthDate, clock())
    }

    /**
     * Records a `bornOn` string received from `AvatarPropertiesReply` (either from background
     * radar hydration or an explicit `requestProfile` call).
     *
     * Returns the parsed account age in days, or `null` if [bornOn] could not be parsed.
     */
    fun recordBornOn(avatarId: UUID, bornOn: String?): Int? {
        val parsed = parseBornOnDate(bornOn) ?: return null
        val ageDays = computeAgeDays(parsed, clock()) ?: return null
        synchronized(lock) {
            birthDates[avatarId] = parsed
            val _ = negativeBackoffUntil.remove(avatarId)
            val _ = pendingPriority.remove(avatarId)
        }
        return ageDays
    }

    /**
     * Enqueues uncached nearby avatars for throttled background age lookup, prioritizing
     * chat-range avatars (`<= 20m`) and closer residents first.
     */
    fun enqueue(
        avatars: List<NearbyAvatar>,
        scope: CoroutineScope,
        fetchBornOn: suspend (UUID) -> String?,
        onResolved: (UUID, Int) -> Unit,
    ) {
        if (avatars.isEmpty()) return
        val nowMs = clock()
        var addedAny = false
        synchronized(lock) {
            for (avatar in avatars) {
                val id = avatar.id
                if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) continue
                if (birthDates.containsKey(id)) continue
                if (id in inFlight) continue
                val backoffUntil = negativeBackoffUntil[id]
                if (backoffUntil != null) {
                    if (nowMs < backoffUntil) continue
                    val _ = negativeBackoffUntil.remove(id)
                }
                val distance = avatar.distance?.takeIf { it.isFinite() && it >= 0.0 } ?: Double.MAX_VALUE
                // Chat-range avatars sort strictly ahead of farther avatars.
                val priority = if (distance <= RadarPresenceTracker.SAY_RANGE_METERS) {
                    distance
                } else {
                    CHAT_RANGE_PRIORITY_OFFSET + distance
                }
                val existing = pendingPriority[id]
                if (existing == null || priority < existing) {
                    pendingPriority[id] = priority
                    addedAny = true
                }
            }
            if (addedAny && (pumpJob == null || pumpJob?.isActive != true)) {
                val expectedGeneration = generation
                pumpJob = scope.launch {
                    runPump(
                        expectedGeneration = expectedGeneration,
                        scope = scope,
                        fetchBornOn = fetchBornOn,
                        onResolved = onResolved,
                    )
                }
            }
        }
    }

    /**
     * Cancels active lookups and clears all session-scoped cache and backoff state.
     * Call on disconnect, login, or session teardown.
     */
    fun clear() {
        val jobsToCancel: List<Job>
        synchronized(lock) {
            generation += 1L
            jobsToCancel = buildList {
                pumpJob?.let(::add)
                addAll(activeJobs)
            }
            pumpJob = null
            activeJobs.clear()
            birthDates.clear()
            negativeBackoffUntil.clear()
            pendingPriority.clear()
            inFlight.clear()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private suspend fun runPump(
        expectedGeneration: Long,
        scope: CoroutineScope,
        fetchBornOn: suspend (UUID) -> String?,
        onResolved: (UUID, Int) -> Unit,
    ) {
        val semaphore = Semaphore(maxConcurrentRequests.coerceAtLeast(1))
        var dispatchedCount = 0
        while (scope.isActive) {
            val nextId = pollNextPending(expectedGeneration) ?: break
            semaphore.acquire()
            if (dispatchedCount > 0 && requestSpacingMs > 0L) {
                delay(requestSpacingMs)
            }
            dispatchedCount += 1
            val stillCurrent = synchronized(lock) { generation == expectedGeneration }
            if (!stillCurrent) {
                semaphore.release()
                break
            }
            var launchedJob: Job? = null
            val job = scope.launch {
                try {
                    val bornOn = withTimeoutOrNull(requestTimeoutMs) {
                        fetchBornOn(nextId)
                    }
                    val parsed = parseBornOnDate(bornOn)
                    val resolvedAge = parsed?.let { computeAgeDays(it, clock()) }
                    var shouldNotify = false
                    synchronized(lock) {
                        val _ = inFlight.remove(nextId)
                        if (generation == expectedGeneration) {
                            if (parsed != null && resolvedAge != null) {
                                birthDates[nextId] = parsed
                                val _ = negativeBackoffUntil.remove(nextId)
                                shouldNotify = true
                            } else {
                                negativeBackoffUntil[nextId] = clock() + negativeCacheBackoffMs
                            }
                        }
                    }
                    if (shouldNotify && resolvedAge != null) {
                        onResolved(nextId, resolvedAge)
                    }
                } finally {
                    synchronized(lock) {
                        val _ = inFlight.remove(nextId)
                        launchedJob?.let { activeJobs.remove(it) }
                    }
                    semaphore.release()
                }
            }
            launchedJob = job
            synchronized(lock) {
                if (generation == expectedGeneration) {
                    val _ = activeJobs.add(job)
                } else {
                    job.cancel()
                }
            }
        }
        synchronized(lock) {
            if (generation == expectedGeneration && pendingPriority.isEmpty()) {
                pumpJob = null
            }
        }
    }

    private fun pollNextPending(expectedGeneration: Long): UUID? = synchronized(lock) {
        if (generation != expectedGeneration || pendingPriority.isEmpty()) return@synchronized null
        var bestId: UUID? = null
        var bestPriority = Double.POSITIVE_INFINITY
        for ((id, priority) in pendingPriority) {
            if (priority < bestPriority) {
                bestPriority = priority
                bestId = id
            }
        }
        val chosen = bestId ?: return@synchronized null
        val _ = pendingPriority.remove(chosen)
        val _ = inFlight.add(chosen)
        chosen
    }

    companion object {
        const val DEFAULT_AGE_ALERT_DAYS = 7
        const val DEFAULT_MAX_ENTRIES = 512
        const val DEFAULT_MAX_CONCURRENT_REQUESTS = 3
        const val DEFAULT_REQUEST_SPACING_MS = 250L
        const val DEFAULT_REQUEST_TIMEOUT_MS = 8_000L
        const val DEFAULT_NEGATIVE_CACHE_BACKOFF_MS = 120_000L
        private const val CHAT_RANGE_PRIORITY_OFFSET = 10_000.0

        private val FORMATTERS: List<DateTimeFormatter> = listOf(
            DateTimeFormatter.ofPattern("M/d/uuuu", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu-M-d", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu/M/d", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT),
        )

        /**
         * Parses common Second Life (`MM/DD/YYYY`, `M/D/YYYY`) and OpenSim (`YYYY-MM-DD`,
         * `YYYY/MM/DD`, or ISO-8601 timestamp prefixes) `bornOn` values into a [LocalDate].
         */
        fun parseBornOnDate(bornOn: String?): LocalDate? {
            val trimmed = bornOn?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val datePart = trimmed
                .substringBefore('T')
                .substringBefore(' ')
                .trim()
                .takeIf { it.isNotEmpty() }
                ?: return null
            for (formatter in FORMATTERS) {
                try {
                    return LocalDate.parse(datePart, formatter)
                } catch (_: DateTimeParseException) {
                    // Try next format.
                }
            }
            return null
        }

        /**
         * Computes non-negative whole days between [birthDate] and UTC date of [nowEpochMs].
         * Tolerates up to 1 day of client/server timezone skew (clamped to `0`); rejects dates
         * more than 1 day in the future as invalid (`null`).
         */
        fun computeAgeDays(birthDate: LocalDate, nowEpochMs: Long): Int? {
            val todayUtc = Instant.ofEpochMilli(nowEpochMs).atZone(ZoneOffset.UTC).toLocalDate()
            val days = ChronoUnit.DAYS.between(birthDate, todayUtc)
            return when {
                days < -1L -> null
                days < 0L -> 0
                days > Int.MAX_VALUE -> Int.MAX_VALUE
                else -> days.toInt()
            }
        }

        /** Convenience helper parsing [bornOn] and computing age in days relative to [nowEpochMs]. */
        fun parseBornOnToAgeDays(bornOn: String?, nowEpochMs: Long): Int? {
            val date = parseBornOnDate(bornOn) ?: return null
            return computeAgeDays(date, nowEpochMs)
        }
    }
}
