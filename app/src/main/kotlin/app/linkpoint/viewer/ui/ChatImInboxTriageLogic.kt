package app.linkpoint.viewer.ui

import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.ImInboxTriageSnapshot
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.data.ImThreadSnooze
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID

internal data class ImInboxPartitionedThreads(
    val pinnedThreads: List<ImThreadSummary>,
    val recentThreads: List<ImThreadSummary>,
) {
    val isEmpty: Boolean
        get() = pinnedThreads.isEmpty() && recentThreads.isEmpty()
}

/**
 * Merges live [ImThreadSummary] entries with synthetic summaries for actively snoozed peers that
 * have no currently loaded in-memory messages (for example right after an app restart).
 */
internal fun mergeThreadsWithActiveSnoozes(
    threads: List<ImThreadSummary>,
    activeSnoozes: Map<UUID, ImThreadSnooze>,
    residentFallback: String,
): List<ImThreadSummary> {
    if (activeSnoozes.isEmpty()) return threads
    val existingIds = threads.mapTo(HashSet(threads.size)) { it.peerId }
    val extras = activeSnoozes.values
        .filter { it.peerId !in existingIds }
        .map { snooze ->
            ImThreadSummary(
                peerId = snooze.peerId,
                peerName = snooze.peerName.ifBlank { residentFallback },
                preview = snooze.preview,
                lastTimestampMs = snooze.snoozedAtMs,
            )
        }
    return if (extras.isEmpty()) threads else threads + extras
}

/**
 * Filters and partitions 1:1 IM threads according to the selected [ImInboxFilter] and [ImInboxTriageSnapshot].
 *
 * - [ImInboxFilter.ALL]: hides actively snoozed threads and splits remaining threads into pinned vs recent.
 * - [ImInboxFilter.UNREAD]: hides actively snoozed threads, keeps unread threads, and splits pinned vs recent.
 * - [ImInboxFilter.PINNED]: keeps all pinned threads (including snoozed ones so they remain discoverable).
 * - [ImInboxFilter.SNOOZED]: keeps all actively snoozed threads sorted by soonest reminder deadline.
 * - [ImInboxFilter.SAVED]: returns empty thread lists because the Saved filter displays message bookmarks.
 */
internal fun partitionImInboxThreads(
    threads: List<ImThreadSummary>,
    triage: ImInboxTriageSnapshot,
    selectedFilter: ImInboxFilter,
    unreadByPeerId: Map<UUID, Int>,
    nowMs: Long,
): ImInboxPartitionedThreads {
    val activeSnoozes = triage.activeSnoozes(nowMs)
    return when (selectedFilter) {
        ImInboxFilter.ALL -> {
            val active = threads.filter { it.peerId !in activeSnoozes }
            val (pinned, recent) = active.partition { it.peerId in triage.pinnedThreads }
            ImInboxPartitionedThreads(pinnedThreads = pinned, recentThreads = recent)
        }

        ImInboxFilter.UNREAD -> {
            val activeUnread = threads.filter { thread ->
                thread.peerId !in activeSnoozes && (unreadByPeerId[thread.peerId] ?: 0) > 0
            }
            val (pinned, recent) = activeUnread.partition { it.peerId in triage.pinnedThreads }
            ImInboxPartitionedThreads(pinnedThreads = pinned, recentThreads = recent)
        }

        ImInboxFilter.PINNED -> {
            val pinned = threads.filter { it.peerId in triage.pinnedThreads }
            ImInboxPartitionedThreads(pinnedThreads = pinned, recentThreads = emptyList())
        }

        ImInboxFilter.SNOOZED -> {
            val snoozed = threads
                .filter { it.peerId in activeSnoozes }
                .sortedBy { activeSnoozes[it.peerId]?.snoozeUntilMs ?: Long.MAX_VALUE }
            ImInboxPartitionedThreads(pinnedThreads = emptyList(), recentThreads = snoozed)
        }

        ImInboxFilter.SAVED -> ImInboxPartitionedThreads(
            pinnedThreads = emptyList(),
            recentThreads = emptyList(),
        )
    }
}

/**
 * Filters and sorts saved IM message bookmarks (newest saved first), respecting RLVA/Privacy Shield
 * name redaction so hidden names are not matched by search queries.
 */
internal fun filterImBookmarks(
    bookmarks: List<ImMessageBookmark>,
    query: String,
    hideNames: Boolean,
    canShowName: (UUID?) -> Boolean,
): List<ImMessageBookmark> {
    val sorted = bookmarks.sortedByDescending { it.savedAtMs }
    val needle = query.trim()
    if (needle.isEmpty()) return sorted
    return sorted.filter { bookmark ->
        val showSender = !hideNames || canShowName(bookmark.senderId)
        val showPeer = !hideNames || canShowName(bookmark.peerId)
        bookmark.bodyText.contains(needle, ignoreCase = true) ||
            (bookmark.slurl?.contains(needle, ignoreCase = true) == true) ||
            (showSender && bookmark.senderName.contains(needle, ignoreCase = true)) ||
            (showPeer && bookmark.peerName.contains(needle, ignoreCase = true))
    }
}

/**
 * Formats a concise snooze wake-up time for inline inbox badges (e.g. "6:00 PM" or "Jan 15, 9:00 AM").
 */
internal fun formatSnoozeBadgeTime(
    snoozeUntilMs: Long,
    nowMs: Long,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    locale: Locale = Locale.getDefault(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val effectiveZone = if (clockDisplayMode == ClockDisplayMode.SLT) SecondLifeTime.ZONE else zoneId
    val nowDate = Instant.ofEpochMilli(nowMs).atZone(effectiveZone).toLocalDate()
    val targetZdt = Instant.ofEpochMilli(snoozeUntilMs).atZone(effectiveZone)
    val timeText = formatChatTimestamp(
        timestampMs = snoozeUntilMs,
        showTimestamps = true,
        showSeconds = false,
        zoneId = zoneId,
        locale = locale,
        clockDisplayMode = clockDisplayMode,
    ) ?: DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(targetZdt)
    return if (targetZdt.toLocalDate() == nowDate) {
        timeText
    } else {
        val dateText = DateTimeFormatter.ofPattern("MMM d", locale).format(targetZdt)
        "$dateText, $timeText"
    }
}
