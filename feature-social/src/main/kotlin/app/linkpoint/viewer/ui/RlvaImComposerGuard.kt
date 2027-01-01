package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Reusable RLVa `@sendim` composer and Smart Reply guard helpers for `:app`.
 *
 * Checks [ViewerHost.canSendImTo] before enqueueing, sending, or clearing user drafts so
 * blocked sends surface an inline localized RLVa error and keep the draft intact.
 */
fun isRlvaImSendBlocked(
    host: ViewerHost,
    targetId: UUID?,
    targetName: String? = null,
    isGroup: Boolean = false,
    groupName: String? = null,
): Boolean = !host.canSendImTo(
    targetId = targetId,
    targetName = targetName,
    isGroup = isGroup,
    groupName = groupName,
)

fun dispatchPrivateImWithRlvaGuard(
    host: ViewerHost,
    peerId: UUID,
    peerName: String,
    outgoingText: String,
    payload: String,
    draftKey: ChatDraftKey?,
    disconnectedMsg: String,
    queueFullMsg: String,
    rlvaImRestrictedMsg: String,
    onError: (String?) -> Unit,
): Boolean {
    host.session.setImTyping(peerId, false)
    if (isRlvaImSendBlocked(host, peerId, peerName)) {
        onError(rlvaImRestrictedMsg)
        return false
    }
    if (host.canQueueOutboundChat()) {
        val enqueued = host.enqueuePrivateIm(peerId = peerId, text = payload, peerName = peerName)
        if (enqueued != null) {
            onError(null)
            if (draftKey != null) recordSentAndClearDraft(host, draftKey, outgoingText)
            return true
        }
        onError(if (isRlvaImSendBlocked(host, peerId, peerName)) rlvaImRestrictedMsg else queueFullMsg)
        return false
    }
    if (runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = { onError(it) },
        ) {
            host.session.sendInstantMessage(peerId, payload, peerName = peerName)
        }
    ) {
        onError(null)
        if (draftKey != null) recordSentAndClearDraft(host, draftKey, outgoingText)
        return true
    }
    return false
}

fun dispatchGroupChatWithRlvaGuard(
    host: ViewerHost,
    groupId: UUID,
    groupName: String,
    outgoingText: String,
    payload: String,
    draftKey: ChatDraftKey?,
    disconnectedMsg: String,
    queueFullMsg: String,
    rlvaImRestrictedMsg: String,
    onError: (String?) -> Unit,
): Boolean {
    if (isRlvaImSendBlocked(host, groupId, isGroup = true, groupName = groupName)) {
        onError(rlvaImRestrictedMsg)
        return false
    }
    if (host.canQueueOutboundChat()) {
        val enqueued = host.enqueueGroupChat(groupId = groupId, text = payload, groupName = groupName)
        if (enqueued != null) {
            onError(null)
            if (draftKey != null) recordSentAndClearDraft(host, draftKey, outgoingText)
            return true
        }
        onError(if (isRlvaImSendBlocked(host, groupId, isGroup = true, groupName = groupName)) rlvaImRestrictedMsg else queueFullMsg)
        return false
    }
    if (runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = { onError(it) },
        ) {
            host.session.sendGroupChat(groupId, payload)
        }
    ) {
        onError(null)
        if (draftKey != null) recordSentAndClearDraft(host, draftKey, outgoingText)
        return true
    }
    return false
}

fun dispatchConferenceChatWithRlvaGuard(
    host: ViewerHost,
    conferenceSessionId: UUID,
    outgoingText: String,
    draftKey: ChatDraftKey,
    rlvaImRestrictedMsg: String,
    onError: (String?) -> Unit,
): Boolean {
    if (isRlvaImSendBlocked(host, conferenceSessionId)) {
        onError(rlvaImRestrictedMsg)
        return false
    }
    host.session.sendConferenceChat(conferenceSessionId, outgoingText)
    recordSentAndClearDraft(host, draftKey, outgoingText)
    onError(null)
    return true
}
