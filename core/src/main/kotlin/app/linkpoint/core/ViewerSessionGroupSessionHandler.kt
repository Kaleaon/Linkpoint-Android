package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Lazily start a group chat session on demand (bounded by [MAX_ACTIVE_GROUP_SESSIONS]).
 * Uses the region's `ChatSessionRequest` capability when advertised, falling back to UDP
 * `IM_SESSION_GROUP_START` (`dialog = 15`).
 */
internal fun ViewerSession.startGroupSessionImpl(groupId: UUID) {
    requireConnected()
    if (groupId == UUID(0, 0)) return
    var evicted: UUID? = null
    synchronized(groupSessionOrder) {
        groupSessionOrder.remove(groupId)
        groupSessionOrder.add(groupId)
        if (groupSessionOrder.size > MAX_ACTIVE_GROUP_SESSIONS) {
            val oldest = groupSessionOrder.iterator().next()
            groupSessionOrder.remove(oldest)
            evicted = oldest
        }
        _activeGroupSessions.value = groupSessionOrder.toSet()
    }
    evicted?.let { oldId ->
        val _ = startedGroupSessions.remove(oldId)
        unmarkGroupSessionReady(oldId)
        _groupChat.update { cur -> if (oldId in cur) cur - oldId else cur }
        synchronized(groupSessionRosterLock) {
            if (groupSessionRostersBacking.remove(oldId) != null) {
                _groupSessionRosters.value = groupSessionRostersBacking.toMap()
            }
        }
        recomputeChatUnreadState()
        circuit?.takeIf { login != null }?.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login?.fullName.orEmpty(),
                toId = oldId,
                text = "",
                dialog = ImDialog.SESSION_LEAVE,
                sessionIdForIm = oldId,
            ),
        )
    }
    val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
    val myEpoch = groupSessionEpoch.get()
    var isUpgrade = false
    val shouldStart = if (capUrl != null) {
        val previous = startedGroupSessions.putIfAbsent(groupId, GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING)
        when (previous) {
            null -> true

            GroupSessionTransport.UDP_FALLBACK -> {
                val upgraded = startedGroupSessions.replace(
                    groupId,
                    GroupSessionTransport.UDP_FALLBACK,
                    GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                )
                if (upgraded) {
                    unmarkGroupSessionReady(groupId)
                }
                isUpgrade = upgraded
                upgraded
            }

            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
            GroupSessionTransport.CHAT_SESSION_REQUEST_READY,
            GroupSessionTransport.UDP_FALLBACK_AFTER_CAP_FAILURE,
            -> false
        }
    } else {
        startedGroupSessions.putIfAbsent(groupId, GroupSessionTransport.UDP_FALLBACK) == null
    }
    if (!shouldStart) return
    if (capUrl != null) {
        scope.launch {
            try {
                val ok = postChatSessionRequest(capUrl, "start session", groupId).ok
                if (groupSessionEpoch.get() != myEpoch || _state.value != ConnectionState.CONNECTED) {
                    return@launch
                }
                if (ok) {
                    if (
                        startedGroupSessions.replace(
                            groupId,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_READY,
                        )
                    ) {
                        markGroupSessionReady(groupId)
                    }
                } else {
                    if (
                        startedGroupSessions.replace(
                            groupId,
                            GroupSessionTransport.CHAT_SESSION_REQUEST_STARTING,
                            GroupSessionTransport.UDP_FALLBACK_AFTER_CAP_FAILURE,
                        )
                    ) {
                        if (!isUpgrade) {
                            val activeLogin = login
                            if (activeLogin != null) {
                                circuit?.send(
                                    Messages.instantMessage(
                                        agentId = agentId,
                                        sessionId = sessionId,
                                        fromName = activeLogin.fullName,
                                        toId = groupId,
                                        text = "",
                                        dialog = ImDialog.SESSION_GROUP_START,
                                        sessionIdForIm = groupId,
                                    ),
                                )
                            }
                        }
                        markGroupSessionReady(groupId)
                    }
                }
            } finally {
                _groupSessionStartSettledCount.update { it + 1L }
            }
        }
    } else {
        val activeLogin = login
        if (activeLogin != null) {
            circuit?.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = activeLogin.fullName,
                    toId = groupId,
                    text = "",
                    dialog = ImDialog.SESSION_GROUP_START,
                    sessionIdForIm = groupId,
                ),
            )
        }
        if (groupSessionEpoch.get() == myEpoch && _state.value == ConnectionState.CONNECTED) {
            markGroupSessionReady(groupId)
        }
        _groupSessionStartSettledCount.update { it + 1L }
    }
}
