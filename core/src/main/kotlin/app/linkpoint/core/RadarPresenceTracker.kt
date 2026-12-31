package app.linkpoint.core

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.model.RadarYoungAvatarAlert
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Pure-Kotlin radar presence transition tracker.
 *
 * Diffs live `CoarseLocationUpdate` snapshots across three zones:
 * - [RadarPresenceZone.CHAT_RANGE]: 20m Say range with [CHAT_EXIT_HYSTERESIS_METERS] exit hysteresis.
 * - [RadarPresenceZone.DRAW_DISTANCE]: active draw distance with [DRAW_DISTANCE_EXIT_HYSTERESIS_METERS] exit hysteresis.
 * - [RadarPresenceZone.REGION]: region presence with [DEPARTURE_GRACE_PACKETS] consecutive missing-packet grace period.
 *
 * The first snapshot after construction or [reset] silently seeds the initial nearby set with zero
 * arrival events so login, reconnect, teleport, and region crossings never flood residents.
 */
class RadarPresenceTracker {

    private data class TrackedAvatar(
        var displayName: String?,
        var lastDistanceMeters: Double?,
        var inChatRange: Boolean,
        var inDrawDistance: Boolean,
        var firstSeenAtMs: Long,
        var isTyping: Boolean = false,
        var isSitting: Boolean = false,
        var ageAlertEmitted: Boolean = false,
        var missingPackets: Int = 0,
    )

    private val lock = Any()
    private val tracked = LinkedHashMap<UUID, TrackedAvatar>()
    private var seeded: Boolean = false

    /**
     * Clears all tracked presence state so the next [update] call silently re-seeds the nearby set.
     * Call on login, reconnect, disconnect, teleport, or region crossing.
     */
    fun reset() {
        synchronized(lock) {
            tracked.clear()
            seeded = false
        }
    }

    /**
     * Returns the timestamp (ms) when [avatarId] was first seen in the current region, or null if not tracked.
     */
    fun firstSeenAtMs(avatarId: UUID): Long? = synchronized(lock) {
        tracked[avatarId]?.firstSeenAtMs
    }

    /**
     * Evaluates a young-avatar age alert for [avatarId]. Emits at most once per tracked visit
     * while the avatar remains in the region; re-arms after departure or [reset].
     */
    fun evaluateYoungAvatarAlert(
        avatarId: UUID,
        displayName: String?,
        ageDays: Int?,
        thresholdDays: Int = DEFAULT_YOUNG_AVATAR_THRESHOLD_DAYS,
        timestampMs: Long,
    ): RadarYoungAvatarAlert? = synchronized(lock) {
        if (!isYoungAvatar(ageDays, thresholdDays)) return@synchronized null
        val state = tracked[avatarId] ?: return@synchronized null
        if (state.ageAlertEmitted) return@synchronized null
        state.ageAlertEmitted = true
        RadarYoungAvatarAlert(
            avatarId = avatarId,
            displayName = displayName?.takeIf { it.isNotBlank() } ?: state.displayName,
            ageDays = ageDays!!,
            thresholdDays = thresholdDays,
            timestampMs = timestampMs,
        )
    }

    /**
     * Returns true when at least one UUID in [ids] is currently tracked.
     */
    fun hasAnyTracked(ids: Set<UUID>): Boolean = synchronized(lock) {
        if (tracked.isEmpty() || ids.isEmpty()) return@synchronized false
        if (ids.size <= tracked.size) {
            for (id in ids) {
                if (id in tracked) return@synchronized true
            }
        } else {
            for (id in tracked.keys) {
                if (id in ids) return@synchronized true
            }
        }
        false
    }

    /**
     * Updates cached display names for currently tracked avatars without emitting transition events
     * or altering departure grace counters.
     */
    fun updateKnownNames(nameLookup: (UUID) -> String?) {
        synchronized(lock) {
            for ((id, state) in tracked) {
                val resolved = nameLookup(id)?.takeIf { it.isNotBlank() }
                if (resolved != null) {
                    state.displayName = resolved
                }
            }
        }
    }

    /**
     * Processes a live coarse-location snapshot and returns any zone enter/leave transitions.
     *
     * Must ONLY be called for live `Incoming.CoarseLocations` packets — never for name-cache or
     * display-name-format replays.
     */
    fun update(
        nearby: List<NearbyAvatar>,
        drawDistanceMeters: Double,
        timestampMs: Long,
    ): List<RadarPresenceEvent> = synchronized(lock) {
        val effectiveDrawDistance = drawDistanceMeters.takeIf { it.isFinite() && it > 0.0 }
        if (!seeded) {
            for (av in nearby) {
                val dist = av.distance?.takeIf { it.isFinite() }
                tracked[av.id] = TrackedAvatar(
                    displayName = av.name?.takeIf { it.isNotBlank() },
                    lastDistanceMeters = dist,
                    inChatRange = dist != null && dist <= SAY_RANGE_METERS,
                    inDrawDistance = effectiveDrawDistance != null && dist != null && dist <= effectiveDrawDistance,
                    firstSeenAtMs = av.firstSeenAtMs ?: timestampMs,
                    isTyping = av.isTyping,
                    isSitting = av.isSitting,
                )
            }
            seeded = true
            return emptyList()
        }

        val events = ArrayList<RadarPresenceEvent>()
        val presentIds = HashSet<UUID>(nearby.size)

        for (av in nearby) {
            val _ = presentIds.add(av.id)
            val dist = av.distance?.takeIf { it.isFinite() }
            val resolvedName = av.name?.takeIf { it.isNotBlank() }
            val existing = tracked[av.id]
            if (existing == null) {
                val inChat = dist != null && dist <= SAY_RANGE_METERS
                val inDraw = effectiveDrawDistance != null && dist != null && dist <= effectiveDrawDistance
                tracked[av.id] = TrackedAvatar(
                    displayName = resolvedName,
                    lastDistanceMeters = dist,
                    inChatRange = inChat,
                    inDrawDistance = inDraw,
                    firstSeenAtMs = av.firstSeenAtMs ?: timestampMs,
                    isTyping = av.isTyping,
                    isSitting = av.isSitting,
                )
                events += RadarPresenceEvent(
                    avatarId = av.id,
                    displayName = resolvedName,
                    zone = RadarPresenceZone.REGION,
                    transition = RadarPresenceTransition.ENTER,
                    distanceMeters = dist,
                    timestampMs = timestampMs,
                )
                if (inDraw) {
                    events += RadarPresenceEvent(
                        avatarId = av.id,
                        displayName = resolvedName,
                        zone = RadarPresenceZone.DRAW_DISTANCE,
                        transition = RadarPresenceTransition.ENTER,
                        distanceMeters = dist,
                        timestampMs = timestampMs,
                    )
                }
                if (inChat) {
                    events += RadarPresenceEvent(
                        avatarId = av.id,
                        displayName = resolvedName,
                        zone = RadarPresenceZone.CHAT_RANGE,
                        transition = RadarPresenceTransition.ENTER,
                        distanceMeters = dist,
                        timestampMs = timestampMs,
                    )
                }
            } else {
                existing.missingPackets = 0
                existing.isTyping = av.isTyping
                existing.isSitting = av.isSitting
                if (resolvedName != null) {
                    existing.displayName = resolvedName
                }
                if (dist != null) {
                    existing.lastDistanceMeters = dist
                }

                if (effectiveDrawDistance != null && dist != null) {
                    if (!existing.inDrawDistance && dist <= effectiveDrawDistance) {
                        existing.inDrawDistance = true
                        events += RadarPresenceEvent(
                            avatarId = av.id,
                            displayName = existing.displayName,
                            zone = RadarPresenceZone.DRAW_DISTANCE,
                            transition = RadarPresenceTransition.ENTER,
                            distanceMeters = dist,
                            timestampMs = timestampMs,
                        )
                    } else if (existing.inDrawDistance && dist > effectiveDrawDistance + DRAW_DISTANCE_EXIT_HYSTERESIS_METERS) {
                        existing.inDrawDistance = false
                        events += RadarPresenceEvent(
                            avatarId = av.id,
                            displayName = existing.displayName,
                            zone = RadarPresenceZone.DRAW_DISTANCE,
                            transition = RadarPresenceTransition.LEAVE,
                            distanceMeters = dist,
                            timestampMs = timestampMs,
                        )
                    }
                }

                if (dist != null) {
                    if (!existing.inChatRange && dist <= SAY_RANGE_METERS) {
                        existing.inChatRange = true
                        events += RadarPresenceEvent(
                            avatarId = av.id,
                            displayName = existing.displayName,
                            zone = RadarPresenceZone.CHAT_RANGE,
                            transition = RadarPresenceTransition.ENTER,
                            distanceMeters = dist,
                            timestampMs = timestampMs,
                        )
                    } else if (existing.inChatRange && dist > SAY_RANGE_METERS + CHAT_EXIT_HYSTERESIS_METERS) {
                        existing.inChatRange = false
                        events += RadarPresenceEvent(
                            avatarId = av.id,
                            displayName = existing.displayName,
                            zone = RadarPresenceZone.CHAT_RANGE,
                            transition = RadarPresenceTransition.LEAVE,
                            distanceMeters = dist,
                            timestampMs = timestampMs,
                        )
                    }
                }
            }
        }

        val iterator = tracked.entries.iterator()
        while (iterator.hasNext()) {
            val (id, state) = iterator.next()
            if (id in presentIds) continue
            state.missingPackets += 1
            if (state.missingPackets >= DEPARTURE_GRACE_PACKETS) {
                if (state.inChatRange) {
                    events += RadarPresenceEvent(
                        avatarId = id,
                        displayName = state.displayName,
                        zone = RadarPresenceZone.CHAT_RANGE,
                        transition = RadarPresenceTransition.LEAVE,
                        distanceMeters = state.lastDistanceMeters,
                        timestampMs = timestampMs,
                    )
                }
                if (state.inDrawDistance) {
                    events += RadarPresenceEvent(
                        avatarId = id,
                        displayName = state.displayName,
                        zone = RadarPresenceZone.DRAW_DISTANCE,
                        transition = RadarPresenceTransition.LEAVE,
                        distanceMeters = state.lastDistanceMeters,
                        timestampMs = timestampMs,
                    )
                }
                events += RadarPresenceEvent(
                    avatarId = id,
                    displayName = state.displayName,
                    zone = RadarPresenceZone.REGION,
                    transition = RadarPresenceTransition.LEAVE,
                    distanceMeters = state.lastDistanceMeters,
                    timestampMs = timestampMs,
                )
                iterator.remove()
            }
        }

        events
    }

    companion object {
        const val SAY_RANGE_METERS = 20.0
        const val CHAT_EXIT_HYSTERESIS_METERS = 3.0
        const val DRAW_DISTANCE_EXIT_HYSTERESIS_METERS = 4.0
        const val DEPARTURE_GRACE_PACKETS = 2
        const val DEFAULT_YOUNG_AVATAR_THRESHOLD_DAYS = 30
        private const val MILLIS_PER_DAY = 86_400_000L

        /**
         * Parses a Second Life profile `bornOn` string (`YYYY-MM-DD`, ISO-8601 prefix, or `MM/DD/YYYY`)
         * into whole days of account age at [nowMs], or null when missing/unparseable.
         */
        fun parseBornOnAgeDays(rawBornOn: String?, nowMs: Long): Int? {
            val trimmed = rawBornOn?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val token = trimmed.substringBefore('T').substringBefore(' ').trim()
            val date = parseLocalDate(token) ?: return null
            val bornEpochMs = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val deltaMs = nowMs - bornEpochMs
            if (deltaMs <= 0L) return 0
            return (deltaMs / MILLIS_PER_DAY).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        /** True when [ageDays] is known, non-negative, and strictly below [thresholdDays] (with positive threshold). */
        fun isYoungAvatar(
            ageDays: Int?,
            thresholdDays: Int = DEFAULT_YOUNG_AVATAR_THRESHOLD_DAYS,
        ): Boolean = thresholdDays > 0 && ageDays != null && ageDays in 0 until thresholdDays

        /** Formats elapsed time since [firstSeenAtMs] as compact `45s`, `3m`, or `1h 20m`, or null when unknown. */
        fun formatSeenDuration(firstSeenAtMs: Long?, nowMs: Long): String? {
            if (firstSeenAtMs == null) return null
            val totalSeconds = ((nowMs - firstSeenAtMs) / 1_000L).coerceAtLeast(0L)
            if (totalSeconds < 60L) return "${totalSeconds}s"
            val totalMinutes = totalSeconds / 60L
            if (totalMinutes < 60L) return "${totalMinutes}m"
            val hours = totalMinutes / 60L
            val remainingMinutes = totalMinutes % 60L
            return if (remainingMinutes == 0L) "${hours}h" else "${hours}h ${remainingMinutes}m"
        }

        private fun parseLocalDate(token: String): LocalDate? {
            val dashParts = token.split('-')
            if (dashParts.size == 3 && dashParts[0].length == 4) {
                val y = dashParts[0].toIntOrNull() ?: return null
                val m = dashParts[1].toIntOrNull() ?: return null
                val d = dashParts[2].toIntOrNull() ?: return null
                return runCatching { LocalDate.of(y, m, d) }.getOrNull()
            }
            val slashParts = token.split('/')
            if (slashParts.size == 3) {
                if (slashParts[0].length == 4) {
                    val y = slashParts[0].toIntOrNull() ?: return null
                    val m = slashParts[1].toIntOrNull() ?: return null
                    val d = slashParts[2].toIntOrNull() ?: return null
                    return runCatching { LocalDate.of(y, m, d) }.getOrNull()
                }
                if (slashParts[2].length == 4) {
                    val m = slashParts[0].toIntOrNull() ?: return null
                    val d = slashParts[1].toIntOrNull() ?: return null
                    val y = slashParts[2].toIntOrNull() ?: return null
                    return runCatching { LocalDate.of(y, m, d) }.getOrNull()
                }
            }
            return null
        }
    }
}
