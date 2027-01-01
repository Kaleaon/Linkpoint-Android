package app.linkpoint.viewer

import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.RlvaImGate
import app.linkpoint.core.model.ConnectionState
import java.util.UUID

internal fun ViewerHost.canQueueOutboundChatImpl(): Boolean {
    val state = session.state.value
    if (state == ConnectionState.RECONNECTING || state == ConnectionState.CONNECTING) return true
    return state != ConnectionState.CONNECTED &&
        state != ConnectionState.LOGGING_OUT &&
        isAutoReconnectActive()
}

internal fun ViewerHost.activeChatSessionGridKeyImpl(): String? = OutboundChatQueue.normalizeGridKey(
    activeSessionGridKey.takeIf { it.isNotBlank() } ?: retainedGrid?.key ?: prefs.gridKey,
)

internal fun ViewerHost.activeChatSessionAccountIdImpl(): UUID? = session.selfId ?: session.retainedReconnectAgentId.takeIf { canQueueOutboundChat() }

internal fun ViewerHost.activeDirectReplySessionScopeImpl(): ChatSessionScope? {
    val state = session.state.value
    val sessionLiveOrReconnecting = state == ConnectionState.CONNECTED || canQueueOutboundChat()
    if (!sessionLiveOrReconnecting) return null
    return ChatSessionScope.ofOrNull(gridKey = activeChatSessionGridKey(), accountId = activeChatSessionAccountId())
}

internal fun ViewerHost.canSendImToImpl(
    targetId: UUID?,
    targetName: String? = null,
    isGroup: Boolean = false,
    groupName: String? = null,
): Boolean {
    if (!rlvaEnabled.value) return true
    val resolvedName = if (isGroup) {
        null
    } else {
        targetName?.takeIf { it.isNotBlank() }
            ?: targetId?.let { session.knownName(it) }
    }
    val resolvedGroupName = if (isGroup) {
        groupName?.takeIf { it.isNotBlank() }
            ?: targetName?.takeIf { it.isNotBlank() }
            ?: targetId?.let { id -> session.groups.value.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } }
    } else {
        null
    }
    return RlvaImGate.canSendIm(
        rlva = session.rlva,
        targetId = targetId,
        targetName = resolvedName,
        isGroup = isGroup,
        groupName = resolvedGroupName,
    )
}

internal fun ViewerHost.canStartImToImpl(
    targetId: UUID?,
    targetName: String? = null,
    isGroup: Boolean = false,
    groupName: String? = null,
): Boolean {
    if (!rlvaEnabled.value) return true
    val resolvedName = if (isGroup) {
        null
    } else {
        targetName?.takeIf { it.isNotBlank() }
            ?: targetId?.let { session.knownName(it) }
    }
    val resolvedGroupName = if (isGroup) {
        groupName?.takeIf { it.isNotBlank() }
            ?: targetName?.takeIf { it.isNotBlank() }
            ?: targetId?.let { id -> session.groups.value.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } }
    } else {
        null
    }
    return RlvaImGate.canStartIm(
        rlva = session.rlva,
        targetId = targetId,
        targetName = resolvedName,
        isGroup = isGroup,
        groupName = resolvedGroupName,
    )
}

internal fun ViewerHost.enqueuePrivateImImpl(
    peerId: UUID,
    text: String,
    peerName: String? = null,
    sessionId: UUID? = null,
): QueuedChatMessage? {
    if (!canSendImTo(peerId, peerName)) return null
    val gridKey = activeChatSessionGridKey() ?: return null
    val accountId = activeChatSessionAccountId() ?: return null
    return outboundChatQueue.enqueue(
        target = OutboundChatTarget.PrivateIm(
            peerId = peerId,
            peerName = peerName?.takeIf { it.isNotBlank() },
            sessionId = sessionId,
        ),
        text = text,
        gridKey = gridKey,
        accountId = accountId,
    )
}

internal fun ViewerHost.enqueueGroupChatImpl(
    groupId: UUID,
    text: String,
    groupName: String? = null,
): QueuedChatMessage? {
    if (!canSendImTo(groupId, isGroup = true, groupName = groupName)) return null
    val gridKey = activeChatSessionGridKey() ?: return null
    val accountId = activeChatSessionAccountId() ?: return null
    return outboundChatQueue.enqueue(
        target = OutboundChatTarget.GroupChat(
            groupId = groupId,
            groupName = groupName?.takeIf { it.isNotBlank() },
        ),
        text = text,
        gridKey = gridKey,
        accountId = accountId,
    )
}

internal fun ViewerHost.enqueueConferenceChatImpl(
    sessionId: UUID,
    text: String,
    conferenceTitle: String? = null,
): QueuedChatMessage? {
    if (!canSendImTo(sessionId)) return null
    val gridKey = activeChatSessionGridKey() ?: return null
    val accountId = activeChatSessionAccountId() ?: return null
    return outboundChatQueue.enqueue(
        target = OutboundChatTarget.ConferenceChat(
            sessionId = sessionId,
            conferenceTitle = conferenceTitle?.takeIf { it.isNotBlank() },
        ),
        text = text,
        gridKey = gridKey,
        accountId = accountId,
    )
}

internal fun ViewerHost.enqueueLocalChatImpl(
    text: String,
    chatType: Int = 1,
    channel: Int = 0,
): QueuedChatMessage? {
    val gridKey = activeChatSessionGridKey() ?: return null
    val accountId = activeChatSessionAccountId() ?: return null
    return outboundChatQueue.enqueue(
        target = OutboundChatTarget.LocalChat(
            chatType = chatType,
            channel = channel,
            regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
        ),
        text = text,
        gridKey = gridKey,
        accountId = accountId,
    )
}

internal fun ViewerHost.cancelQueuedChatMessageImpl(clientId: String): Boolean {
    val removed = outboundChatQueue.cancel(clientId)
    if (removed) {
        backgroundNotifications.onQueuedDirectReplyCancelled(clientId)
    }
    return removed
}

internal fun ViewerHost.pruneExpiredOutboundChatImpl(): List<QueuedChatMessage> {
    val expired = outboundChatQueue.pruneExpired()
    if (expired.isNotEmpty()) {
        backgroundNotifications.onQueuedDirectRepliesExpired(expired.map { it.clientId })
    }
    return expired
}

internal fun ViewerHost.flushOutboundChatQueueOnConnectImpl(): OutboundChatFlushReport {
    // Callers trigger from flow collectors, whose emissions can be stale by
    // the time they run (a disconnect/reconnect raced ahead of them). A
    // flush that is no longer on a connected session must defer, never
    // discard: teardown has already cleared the session identity the
    // queue scope check needs, and the next CONNECTED flush re-triggers.
    if (session.state.value != ConnectionState.CONNECTED) {
        return OutboundChatFlushReport(
            deferredCount = outboundChatQueue.pendingMessages.value.count {
                it.status == QueuedChatStatus.PENDING
            },
        )
    }
    val currentRegionName = session.region.value?.name?.takeIf { it.isNotBlank() }
    val currentGridKey = activeChatSessionGridKey()
    val currentAccountId = session.selfId
    val report = outboundChatQueue.flush(
        currentRegionName = currentRegionName,
        currentGridKey = currentGridKey,
        currentAccountId = currentAccountId,
        isStillConnected = { session.state.value == ConnectionState.CONNECTED },
        isItemReady = { queued ->
            when (val target = queued.target) {
                is OutboundChatTarget.GroupChat -> {
                    if (!session.capabilitiesSettled.value) {
                        false
                    } else if (session.isGroupSessionReady(target.groupId)) {
                        true
                    } else {
                        try {
                            session.startGroupSession(target.groupId)
                            session.isGroupSessionReady(target.groupId)
                        } catch (_: IllegalStateException) {
                            false
                        }
                    }
                }

                is OutboundChatTarget.LocalChat -> target.regionName.isNullOrBlank() || currentRegionName != null

                is OutboundChatTarget.PrivateIm,
                is OutboundChatTarget.ConferenceChat,
                -> true
            }
        },
    ) { queued ->
        when (val target = queued.target) {
            is OutboundChatTarget.PrivateIm -> {
                if (!canSendImTo(target.peerId, target.peerName)) {
                    throw UnsupportedOperationException("Instant messages are restricted by RLVa")
                }
                session.sendInstantMessage(
                    toId = target.peerId,
                    text = queued.text,
                    peerName = target.peerName,
                )
            }

            is OutboundChatTarget.GroupChat -> {
                if (!canSendImTo(target.groupId, isGroup = true, groupName = target.groupName)) {
                    throw UnsupportedOperationException("Instant messages are restricted by RLVa")
                }
                session.sendGroupChat(
                    groupId = target.groupId,
                    text = queued.text,
                )
            }

            is OutboundChatTarget.ConferenceChat -> {
                if (!canSendImTo(target.sessionId)) {
                    throw UnsupportedOperationException("Instant messages are restricted by RLVa")
                }
                if (target.sessionId !in session.conferenceSessions.value) {
                    throw NoSuchElementException("Conference session ${target.sessionId} is no longer active")
                }
                session.sendConferenceChat(
                    conferenceSessionId = target.sessionId,
                    text = queued.text,
                )
            }

            is OutboundChatTarget.LocalChat -> {
                session.sendChat(
                    text = queued.text,
                    chatType = target.chatType,
                    channel = target.channel,
                )
            }
        }
    }
    backgroundNotifications.onOutboundChatFlushed(report)
    return report
}
