package app.linkpoint.viewer

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry

/**
 * Returns the latest live [ChatEntry.id] from the tail of [this] list in O(1) time, or `null` if
 * the list is empty or contains only historical entries.
 *
 * Relies on the `ViewerSession` ordering invariant: live entries are appended at the tail with
 * strictly increasing positive IDs, while hydrated historical entries (`isHistorical == true`)
 * have negative IDs and are prepended before any live entries.
 */
internal fun List<ChatEntry>.latestLiveChatId(): Long? {
    if (isEmpty()) return null
    val tail = this[lastIndex]
    return if (tail.isHistorical) null else tail.id
}

/**
 * Returns the latest live [GroupChatEntry.id] from the tail of [this] list in O(1) time, or `null`
 * if the list is empty or contains only historical entries.
 */
internal fun List<GroupChatEntry>.latestLiveGroupChatId(): Long? {
    if (isEmpty()) return null
    val tail = this[lastIndex]
    return if (tail.isHistorical) null else tail.id
}

/**
 * Returns the latest [ConferenceChatEntry.id] from the tail of [this] list in O(1) time, or `null`
 * if the list is empty.
 */
internal fun List<ConferenceChatEntry>.latestConferenceChatId(): Long? {
    if (isEmpty()) return null
    return this[lastIndex].id
}

/**
 * Scans backward from the tail of [this] list until it reaches an entry with `isHistorical == true`
 * or `id <= lastSeenId`, then invokes [onEntry] for each newly appended live entry in ascending
 * index order without allocating an intermediate list.
 *
 * Returns the updated watermark (`maxOf(lastSeenId, tail.id)` when new live entries are present,
 * or [lastSeenId] unchanged otherwise).
 */
internal inline fun List<ChatEntry>.forEachNewLiveChatEntry(
    lastSeenId: Long,
    onEntry: (ChatEntry) -> Unit,
): Long {
    if (isEmpty()) return lastSeenId
    val last = lastIndex
    val tail = this[last]
    if (tail.isHistorical || tail.id <= lastSeenId) return lastSeenId
    var firstNewIndex = last
    var i = last - 1
    while (i >= 0) {
        val candidate = this[i]
        if (candidate.isHistorical || candidate.id <= lastSeenId) break
        firstNewIndex = i
        i--
    }
    for (idx in firstNewIndex..last) {
        onEntry(this[idx])
    }
    return tail.id
}

/**
 * Scans backward from the tail of [this] group chat list until it reaches an entry with
 * `isHistorical == true` or `id <= lastSeenId`, then invokes [onEntry] for each newly appended
 * live entry in ascending index order without allocating an intermediate list.
 *
 * Returns the updated watermark.
 */
internal inline fun List<GroupChatEntry>.forEachNewLiveGroupChatEntry(
    lastSeenId: Long,
    onEntry: (GroupChatEntry) -> Unit,
): Long {
    if (isEmpty()) return lastSeenId
    val last = lastIndex
    val tail = this[last]
    if (tail.isHistorical || tail.id <= lastSeenId) return lastSeenId
    var firstNewIndex = last
    var i = last - 1
    while (i >= 0) {
        val candidate = this[i]
        if (candidate.isHistorical || candidate.id <= lastSeenId) break
        firstNewIndex = i
        i--
    }
    for (idx in firstNewIndex..last) {
        onEntry(this[idx])
    }
    return tail.id
}

/**
 * Scans backward from the tail of [this] conference chat list until it reaches an entry with
 * `id <= lastSeenId`, then invokes [onEntry] for each newly appended entry in ascending index
 * order without allocating an intermediate list.
 *
 * Returns the updated watermark.
 */
internal inline fun List<ConferenceChatEntry>.forEachNewConferenceChatEntry(
    lastSeenId: Long,
    onEntry: (ConferenceChatEntry) -> Unit,
): Long {
    if (isEmpty()) return lastSeenId
    val last = lastIndex
    val tail = this[last]
    if (tail.id <= lastSeenId) return lastSeenId
    var firstNewIndex = last
    var i = last - 1
    while (i >= 0) {
        if (this[i].id <= lastSeenId) break
        firstNewIndex = i
        i--
    }
    for (idx in firstNewIndex..last) {
        onEntry(this[idx])
    }
    return tail.id
}

/**
 * Companion inboxes deduplicate exact IDs rather than use a numeric watermark. IDs are allocated
 * before append, so concurrent producers can publish a larger ID ahead of an earlier one.
 * Find the previous visible live tail by identity instead; if it was evicted, replay retained live
 * candidates to the caller's bounded dedup set. Normal appends still visit only the new suffix.
 */
internal inline fun List<ChatEntry>.forEachLiveChatAfterTail(
    previousTailId: Long?,
    onEntry: (ChatEntry) -> Unit,
): Long? {
    if (isEmpty()) return null
    val tail = this[lastIndex]
    if (tail.isHistorical) return null
    val tailId = tail.id
    var firstNewIndex = size
    for (i in lastIndex downTo 0) {
        val entry = this[i]
        if (entry.isHistorical || entry.id == previousTailId) break
        firstNewIndex = i
    }
    for (i in firstNewIndex..lastIndex) {
        onEntry(this[i])
    }
    return tailId
}
