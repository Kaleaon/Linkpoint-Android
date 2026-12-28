package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Clears unread count for Local Chat / Object IMs by advancing the local read cursor. */
internal fun ViewerSession.markLocalChatReadImpl() {
    synchronized(unreadCursorLock) {
        val latestLocalId = _chat.value
            .asSequence()
            .filter { it.kind != ChatKind.IM }
            .maxOfOrNull { it.id } ?: 0L
        if (latestLocalId > localChatReadCursorId) {
            localChatReadCursorId = latestLocalId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific 1-to-1 IM session by advancing its read cursor. */
internal fun ViewerSession.markImSessionReadImpl(sessionId: UUID) {
    synchronized(unreadCursorLock) {
        val latestImId = _chat.value
            .asSequence()
            .filter { it.kind == ChatKind.IM && it.sessionId == sessionId }
            .maxOfOrNull { it.id } ?: 0L
        val current = imReadCursorIds[sessionId] ?: 0L
        if (latestImId > current) {
            imReadCursorIds[sessionId] = latestImId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread counts for all 1-to-1 IM sessions by advancing all IM read cursors. */
internal fun ViewerSession.markAllImsReadImpl() {
    synchronized(unreadCursorLock) {
        for (entry in _chat.value) {
            val sid = entry.sessionId ?: continue
            if (entry.kind != ChatKind.IM) continue
            val current = imReadCursorIds[sid] ?: 0L
            if (entry.id > current) {
                imReadCursorIds[sid] = entry.id
            }
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific group chat session by advancing its read cursor. */
internal fun ViewerSession.markGroupChatReadImpl(groupId: UUID) {
    synchronized(unreadCursorLock) {
        val latestGroupId = _groupChat.value[groupId].orEmpty().maxOfOrNull { it.id } ?: 0L
        val current = groupChatReadCursorIds[groupId] ?: 0L
        if (latestGroupId > current) {
            groupChatReadCursorIds[groupId] = latestGroupId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread counts for all group chat sessions by advancing all group read cursors. */
internal fun ViewerSession.markAllGroupChatsReadImpl() {
    synchronized(unreadCursorLock) {
        for ((groupId, entries) in _groupChat.value) {
            val latest = entries.maxOfOrNull { it.id } ?: continue
            val current = groupChatReadCursorIds[groupId] ?: 0L
            if (latest > current) {
                groupChatReadCursorIds[groupId] = latest
            }
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread count for a specific ad-hoc conference session by advancing its read cursor. */
internal fun ViewerSession.markConferenceReadImpl(conferenceSessionId: UUID) {
    synchronized(unreadCursorLock) {
        val latestConfId = _conferenceChat.value[conferenceSessionId].orEmpty().maxOfOrNull { it.id } ?: 0L
        val current = conferenceReadCursorIds[conferenceSessionId] ?: 0L
        if (latestConfId > current) {
            conferenceReadCursorIds[conferenceSessionId] = latestConfId
        }
    }
    recomputeChatUnreadState()
}

/** Clears unread group notice counts globally (when [groupId] is null) or for one group. */
internal fun ViewerSession.markGroupNoticesReadImpl(groupId: UUID? = null) {
    if (groupId == null) {
        _unreadNoticeCount.value = 0
        _unreadGroupNoticeCounts.value = emptyMap()
        return
    }
    var removed = 0
    _unreadGroupNoticeCounts.update { cur ->
        removed = cur[groupId] ?: 0
        if (removed > 0) cur - groupId else cur
    }
    if (removed > 0) {
        _unreadNoticeCount.update { (it - removed).coerceAtLeast(0) }
    }
}

internal fun ViewerSession.incrementUnreadNotice(groupId: UUID) {
    _unreadNoticeCount.update { it + 1 }
    if (groupId != Messages.NULL_UUID) {
        _unreadGroupNoticeCounts.update { cur -> cur + (groupId to ((cur[groupId] ?: 0) + 1)) }
    }
}

internal fun ViewerSession.isChatEntryUnread(
    entry: ChatEntry,
    self: UUID?,
    muted: Set<UUID>,
): Boolean {
    if (entry.isHistorical) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    return if (entry.kind == ChatKind.IM) {
        val sid = entry.sessionId ?: return false
        entry.id > (imReadCursorIds[sid] ?: 0L)
    } else {
        entry.id !in nonUnreadLocalIds && entry.id > localChatReadCursorId
    }
}

internal fun ViewerSession.isGroupChatEntryUnread(
    groupId: UUID,
    entry: GroupChatEntry,
    self: UUID?,
    muted: Set<UUID>,
    checkGroupMuted: Boolean = true,
): Boolean {
    if (checkGroupMuted && isGroupMuted(groupId)) return false
    if (entry.isHistorical) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    val cursor = groupChatReadCursorIds[groupId] ?: 0L
    return entry.id > cursor
}

internal fun ViewerSession.isConferenceChatEntryUnread(
    confId: UUID,
    entry: ConferenceChatEntry,
    activeConferences: Set<UUID>,
    self: UUID?,
    muted: Set<UUID>,
    checkActive: Boolean = true,
): Boolean {
    if (checkActive && confId !in activeConferences) return false
    if (entry.outgoing) return false
    val senderId = entry.fromId
    if (self != null && senderId == self) return false
    if (senderId != null && senderId != Messages.NULL_UUID && senderId in muted) return false
    val cursor = conferenceReadCursorIds[confId] ?: 0L
    return entry.id > cursor
}

internal fun ViewerSession.decrementUnreadMapCounter(map: LinkedHashMap<UUID, Int>, key: UUID): Boolean {
    val current = map[key] ?: return false
    if (current <= 1) {
        val _ = map.remove(key)
    } else {
        map[key] = current - 1
    }
    return true
}

internal fun ViewerSession.publishChatUnreadChanges(
    localChanged: Boolean = false,
    imChanged: Boolean = false,
    groupChanged: Boolean = false,
    conferenceChanged: Boolean = false,
) {
    if (!localChanged && !imChanged && !groupChanged && !conferenceChanged) return
    val prev = _chatUnreadState.value
    val nextLocal = if (localChanged) unreadLocalCount else prev.localCount
    val nextIm = if (imChanged) {
        if (unreadImCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadImCountsBacking)
    } else {
        prev.imCounts
    }
    val nextGroup = if (groupChanged) {
        if (unreadGroupCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadGroupCountsBacking)
    } else {
        prev.groupCounts
    }
    val nextConference = if (conferenceChanged) {
        if (unreadConferenceCountsBacking.isEmpty()) emptyMap() else LinkedHashMap(unreadConferenceCountsBacking)
    } else {
        prev.conferenceCounts
    }
    _chatUnreadState.value = ChatUnreadState(
        localCount = nextLocal,
        imCounts = nextIm,
        groupCounts = nextGroup,
        conferenceCounts = nextConference,
    )
    if (localChanged) _unreadLocalChat.value = nextLocal
    if (imChanged) _unreadImCounts.value = nextIm
    if (groupChanged) _unreadGroupCounts.value = nextGroup
    if (conferenceChanged) _unreadConferenceCounts.value = nextConference
}

internal fun ViewerSession.applyBudgetEvictionLocked(
    eviction: BudgetEviction,
    self: UUID?,
    muted: Set<UUID>,
): Pair<Boolean, Boolean> {
    var groupChanged = false
    var conferenceChanged = false
    eviction.removedGroupSessions?.let { sessions ->
        for (gid in sessions) {
            if (unreadGroupCountsBacking.remove(gid) != null) {
                groupChanged = true
            }
        }
    }
    eviction.removedConferenceSessions?.let { sessions ->
        for (cid in sessions) {
            if (unreadConferenceCountsBacking.remove(cid) != null) {
                conferenceChanged = true
            }
        }
    }
    eviction.trimmedGroupEntries?.let { trimmed ->
        for ((gid, entries) in trimmed) {
            if (isGroupMuted(gid)) continue
            for (entry in entries) {
                if (isGroupChatEntryUnread(gid, entry, self, muted, checkGroupMuted = false)) {
                    if (decrementUnreadMapCounter(unreadGroupCountsBacking, gid)) {
                        groupChanged = true
                    }
                }
            }
        }
    }
    eviction.trimmedConferenceEntries?.let { trimmed ->
        val activeConferences = _conferenceSessions.value.keys
        for ((cid, entries) in trimmed) {
            if (cid !in activeConferences) continue
            for (entry in entries) {
                if (isConferenceChatEntryUnread(cid, entry, activeConferences, self, muted, checkActive = false)) {
                    if (decrementUnreadMapCounter(unreadConferenceCountsBacking, cid)) {
                        conferenceChanged = true
                    }
                }
            }
        }
    }
    return groupChanged to conferenceChanged
}

internal fun ViewerSession.recomputeChatUnreadState() {
    synchronized(chatBudgetLock) {
        synchronized(unreadCursorLock) {
            val chatSnapshot = _chat.value
            val groupSnapshot = _groupChat.value
            val conferenceSnapshot = _conferenceChat.value
            val activeConferences = _conferenceSessions.value.keys
            val muted = _mutedIds.value
            val self = agentIdBacking

            if (nonUnreadLocalIds.isNotEmpty()) {
                val activeIds = chatSnapshot.mapTo(HashSet(chatSnapshot.size)) { it.id }
                val _ = nonUnreadLocalIds.retainAll(activeIds)
            }

            var localCount = 0
            val imCounts = LinkedHashMap<UUID, Int>()

            for (entry in chatSnapshot) {
                if (!isChatEntryUnread(entry, self, muted)) continue
                if (entry.kind == ChatKind.IM) {
                    val sid = entry.sessionId ?: continue
                    imCounts[sid] = (imCounts[sid] ?: 0) + 1
                } else {
                    localCount++
                }
            }

            val groupCounts = LinkedHashMap<UUID, Int>()
            for ((groupId, entries) in groupSnapshot) {
                if (isGroupMuted(groupId)) continue
                var count = 0
                for (entry in entries) {
                    if (isGroupChatEntryUnread(groupId, entry, self, muted, checkGroupMuted = false)) {
                        count++
                    }
                }
                if (count > 0) {
                    groupCounts[groupId] = count
                }
            }

            val conferenceCounts = LinkedHashMap<UUID, Int>()
            for ((confId, entries) in conferenceSnapshot) {
                if (confId !in activeConferences) continue
                var count = 0
                for (entry in entries) {
                    if (isConferenceChatEntryUnread(confId, entry, activeConferences, self, muted, checkActive = false)) {
                        count++
                    }
                }
                if (count > 0) {
                    conferenceCounts[confId] = count
                }
            }

            unreadLocalCount = localCount
            unreadImCountsBacking.clear()
            unreadImCountsBacking.putAll(imCounts)
            unreadGroupCountsBacking.clear()
            unreadGroupCountsBacking.putAll(groupCounts)
            unreadConferenceCountsBacking.clear()
            unreadConferenceCountsBacking.putAll(conferenceCounts)

            val computed = ChatUnreadState(
                localCount = localCount,
                imCounts = imCounts,
                groupCounts = groupCounts,
                conferenceCounts = conferenceCounts,
            )

            _chatUnreadState.value = computed
            _unreadLocalChat.value = computed.localCount
            _unreadImCounts.value = computed.imCounts
            _unreadGroupCounts.value = computed.groupCounts
            _unreadConferenceCounts.value = computed.conferenceCounts
        }
    }
}

internal fun ViewerSession.resetUnreadCounts() {
    synchronized(unreadCursorLock) {
        localChatReadCursorId = 0L
        imReadCursorIds.clear()
        groupChatReadCursorIds.clear()
        conferenceReadCursorIds.clear()
        nonUnreadLocalIds.clear()
        unreadLocalCount = 0
        unreadImCountsBacking.clear()
        unreadGroupCountsBacking.clear()
        unreadConferenceCountsBacking.clear()
        _chatUnreadState.value = ChatUnreadState()
        _unreadLocalChat.value = 0
        _unreadImCounts.value = emptyMap()
        _unreadGroupCounts.value = emptyMap()
        _unreadConferenceCounts.value = emptyMap()
    }
    _unreadNoticeCount.value = 0
    _unreadGroupNoticeCounts.value = emptyMap()
}
