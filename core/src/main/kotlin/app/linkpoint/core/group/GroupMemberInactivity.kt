package app.linkpoint.core.group

import app.linkpoint.core.model.GroupMember
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/** Inactivity filter buckets for the Group Detail Members tab. */
enum class GroupMemberInactivityFilter {
    ALL,
    OVER_30_DAYS,
    OVER_90_DAYS,
    UNKNOWN,
}

/** Sort order for the Group Detail Members tab. */
enum class GroupMemberSortMode {
    DEFAULT,
    LAST_LOGIN_OLDEST,
    LAST_LOGIN_RECENT,
    NAME_ASC,
}

/** Parsed representation of [GroupMember.onlineStatus]. */
sealed interface GroupMemberOnlineStatus {
    data object Online : GroupMemberOnlineStatus

    data class LastOnline(
        val date: LocalDate,
        val daysInactive: Long,
    ) : GroupMemberOnlineStatus

    data object Unknown : GroupMemberOnlineStatus
}

/**
 * Pure-Kotlin parser and filter/sort helpers for Second Life / OpenSim [GroupMember.onlineStatus]
 * values (`"Online"`, `"MM/DD/YYYY"`, `"YYYY-MM-DD"`, `"unknown"`, or blank).
 */
object GroupMemberInactivity {
    private val slashDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d/yyyy", Locale.ROOT)
    private val isoDateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun parseOnlineStatus(
        rawStatus: String,
        today: LocalDate = LocalDate.now(),
    ): GroupMemberOnlineStatus {
        val trimmed = rawStatus.trim()
        if (trimmed.isEmpty()) return GroupMemberOnlineStatus.Unknown
        if (trimmed.equals("online", ignoreCase = true)) return GroupMemberOnlineStatus.Online
        if (trimmed.equals("unknown", ignoreCase = true) || trimmed == "—") {
            return GroupMemberOnlineStatus.Unknown
        }
        val normalized = trimmed
            .removePrefix("Last online ")
            .removePrefix("last online ")
            .trim()
        val parsedDate = parseDateOrNull(normalized) ?: return GroupMemberOnlineStatus.Unknown
        val days = ChronoUnit.DAYS.between(parsedDate, today).coerceAtLeast(0L)
        return GroupMemberOnlineStatus.LastOnline(date = parsedDate, daysInactive = days)
    }

    private fun parseDateOrNull(value: String): LocalDate? {
        if (value.isEmpty()) return null
        val slash = runCatching { LocalDate.parse(value, slashDateFormatter) }.getOrNull()
        if (slash != null) return slash
        val iso = runCatching { LocalDate.parse(value, isoDateFormatter) }.getOrNull()
        if (iso != null) return iso
        return null
    }

    fun matchesInactivityFilter(
        status: GroupMemberOnlineStatus,
        filter: GroupMemberInactivityFilter,
    ): Boolean = when (filter) {
        GroupMemberInactivityFilter.ALL -> true
        GroupMemberInactivityFilter.OVER_30_DAYS -> status is GroupMemberOnlineStatus.LastOnline && status.daysInactive > 30L
        GroupMemberInactivityFilter.OVER_90_DAYS -> status is GroupMemberOnlineStatus.LastOnline && status.daysInactive > 90L
        GroupMemberInactivityFilter.UNKNOWN -> status is GroupMemberOnlineStatus.Unknown
    }

    fun filterAndSort(
        members: List<GroupMember>,
        knownNames: Map<UUID, String>,
        query: String,
        selectedRoleFilter: String?,
        inactivityFilter: GroupMemberInactivityFilter = GroupMemberInactivityFilter.ALL,
        sortMode: GroupMemberSortMode = GroupMemberSortMode.DEFAULT,
        today: LocalDate = LocalDate.now(),
    ): List<GroupMember> {
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = members.mapNotNull { member ->
            val resolvedName = knownNames[member.agentId].orEmpty()
            val roleLabel = member.title.ifBlank {
                if (member.isOwner) "Owner" else ""
            }
            val matchesQuery = normalizedQuery.isEmpty() ||
                resolvedName.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                roleLabel.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                member.agentId.toString().lowercase(Locale.ROOT).contains(normalizedQuery)
            if (!matchesQuery) return@mapNotNull null

            val matchesRole = selectedRoleFilter == null ||
                roleLabel.equals(selectedRoleFilter, ignoreCase = true)
            if (!matchesRole) return@mapNotNull null

            val parsedStatus = parseOnlineStatus(member.onlineStatus, today)
            if (!matchesInactivityFilter(parsedStatus, inactivityFilter)) return@mapNotNull null

            Triple(member, resolvedName, parsedStatus)
        }

        val sorted = when (sortMode) {
            GroupMemberSortMode.DEFAULT -> filtered

            GroupMemberSortMode.NAME_ASC -> filtered.sortedWith(
                compareBy<Triple<GroupMember, String, GroupMemberOnlineStatus>>(
                    { it.second.ifBlank { it.first.agentId.toString() }.lowercase(Locale.ROOT) },
                    { it.first.agentId.toString() },
                ),
            )

            GroupMemberSortMode.LAST_LOGIN_OLDEST -> filtered.sortedWith(
                compareBy<Triple<GroupMember, String, GroupMemberOnlineStatus>>(
                    { statusOldestBucket(it.third) },
                    { statusOldestEpochDay(it.third) },
                    { it.second.lowercase(Locale.ROOT) },
                ),
            )

            GroupMemberSortMode.LAST_LOGIN_RECENT -> filtered.sortedWith(
                compareBy<Triple<GroupMember, String, GroupMemberOnlineStatus>>(
                    { statusRecentBucket(it.third) },
                    { statusRecentSortKey(it.third) },
                    { it.second.lowercase(Locale.ROOT) },
                ),
            )
        }

        return sorted.map { it.first }
    }

    private fun statusOldestBucket(status: GroupMemberOnlineStatus): Int = when (status) {
        is GroupMemberOnlineStatus.LastOnline -> 0
        GroupMemberOnlineStatus.Unknown -> 1
        GroupMemberOnlineStatus.Online -> 2
    }

    private fun statusOldestEpochDay(status: GroupMemberOnlineStatus): Long = when (status) {
        is GroupMemberOnlineStatus.LastOnline -> status.date.toEpochDay()
        GroupMemberOnlineStatus.Unknown -> Long.MAX_VALUE
        GroupMemberOnlineStatus.Online -> Long.MAX_VALUE
    }

    private fun statusRecentBucket(status: GroupMemberOnlineStatus): Int = when (status) {
        GroupMemberOnlineStatus.Online -> 0
        is GroupMemberOnlineStatus.LastOnline -> 1
        GroupMemberOnlineStatus.Unknown -> 2
    }

    private fun statusRecentSortKey(status: GroupMemberOnlineStatus): Long = when (status) {
        GroupMemberOnlineStatus.Online -> Long.MIN_VALUE
        is GroupMemberOnlineStatus.LastOnline -> -status.date.toEpochDay()
        GroupMemberOnlineStatus.Unknown -> Long.MAX_VALUE
    }
}
