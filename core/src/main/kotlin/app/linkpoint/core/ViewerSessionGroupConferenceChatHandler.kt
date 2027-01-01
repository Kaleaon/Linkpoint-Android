package app.linkpoint.core

import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.replayPendingGroupSessions() {
    if (_state.value != ConnectionState.CONNECTED) return
    val groupIds = synchronized(reconnectSnapshotLock) {
        val pending = pendingGroupRejoinIds
        pendingGroupRejoinIds = emptyList()
        pending
    }
    val udpOnlyIds = if (!_capabilities.value["ChatSessionRequest"].isNullOrBlank()) {
        startedGroupSessions.entries
            .filter { it.value == GroupSessionTransport.UDP_FALLBACK }
            .map { it.key }
    } else {
        emptyList()
    }
    val toStart = LinkedHashSet<UUID>()
    toStart.addAll(groupIds.takeLast(MAX_ACTIVE_GROUP_SESSIONS))
    toStart.addAll(udpOnlyIds)
    for (groupId in toStart.toList().takeLast(MAX_ACTIVE_GROUP_SESSIONS)) {
        if (_state.value != ConnectionState.CONNECTED) return
        startGroupSession(groupId)
    }
}

/** Send a message to a group chat session (`IM_SESSION_SEND`, dialog = 17), starting the session lazily if needed. */
internal fun ViewerSession.sendGroupChatImpl(groupId: UUID, text: String) {
    val _ = sendGroupChatResultImpl(groupId, text)
}

internal fun ViewerSession.sendGroupChatResultImpl(groupId: UUID, text: String): SessionActionResult {
    requireConnected()
    if (groupId == UUID(0, 0)) return SessionActionResult.Skipped("Invalid group ID")
    val t = text.trim()
    if (t.isEmpty()) return SessionActionResult.Skipped("Message is empty")
    recordUserActivity()
    if (!RlvaImGate.checkSendImOrNotice(this, groupId, isGroup = true)) {
        return SessionActionResult.BlockedByRlva(
            reason = "Group chat is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaImRestricted,
        )
    }
    val needsUpgrade = startedGroupSessions[groupId] == GroupSessionTransport.UDP_FALLBACK &&
        !_capabilities.value["ChatSessionRequest"].isNullOrBlank()
    if (groupId !in _activeGroupSessions.value || !startedGroupSessions.containsKey(groupId) || needsUpgrade) {
        val startResult = startGroupSessionResultImpl(groupId)
        if (startResult !is SessionActionResult.Executed) return startResult
        if (groupId !in _activeGroupSessions.value) return SessionActionResult.Skipped("Group chat session is not active")
    }
    val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
    if (chunks.isEmpty()) return SessionActionResult.Skipped("Message is empty")
    val selfFullName = login!!.fullName
    for (chunk in chunks) {
        appendGroupChatEntry(groupId, agentId, selfFullName, chunk, outgoing = true, fromLocalSend = true)
        circuit!!.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = selfFullName,
                toId = groupId,
                text = chunk,
                dialog = ImDialog.SESSION_SEND,
                sessionIdForIm = groupId,
            ),
        )
    }
    return SessionActionResult.Executed
}

/** Explicitly leave an active group chat session (`IM_SESSION_LEAVE`, dialog = 18). */
internal fun ViewerSession.leaveGroupSessionImpl(groupId: UUID) {
    requireConnected()
    val wasActive = synchronized(groupSessionOrder) {
        val removed = groupSessionOrder.remove(groupId)
        _activeGroupSessions.value = groupSessionOrder.toSet()
        removed
    }
    val _ = startedGroupSessions.remove(groupId)
    unmarkGroupSessionReady(groupId)
    synchronized(groupSessionRosterLock) {
        if (groupSessionRostersBacking.remove(groupId) != null) {
            _groupSessionRosters.value = groupSessionRostersBacking.toMap()
        }
    }
    if (wasActive) {
        circuit!!.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login!!.fullName,
                toId = groupId,
                text = "",
                dialog = ImDialog.SESSION_LEAVE,
                sessionIdForIm = groupId,
            ),
        )
    }
}

/**
 * Start an ad-hoc multi-resident conference chat session (`IM_SESSION_CONFERENCE_START`, dialog = 14)
 * with two or more invitees packed into the binary bucket. Returns the new conference session UUID,
 * or `null` if fewer than 2 valid invitees were supplied.
 */
internal fun ViewerSession.startConferenceSessionImpl(
    participantIds: Collection<UUID>,
    title: String? = null,
    initialMessage: String = "",
): UUID? {
    requireConnected()
    val invitees = LinkedHashSet<UUID>()
    for (id in participantIds) {
        if (id != Messages.NULL_UUID && id != agentId) invitees.add(id)
    }
    if (invitees.size < 2) return null
    if (!RlvaImGate.checkStartConferenceOrNotice(this, invitees)) return null
    val confSessionId = UUID.randomUUID()
    val selfFullName = login!!.fullName
    val participantNames = LinkedHashMap<UUID, String>(invitees.size + 1)
    participantNames[agentId] = selfFullName
    for (id in invitees) {
        participantNames[id] = resolveConferenceParticipantName(id)
    }
    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: run {
        val previewNames = invitees.mapNotNull { id ->
            participantNames[id]?.takeIf { it != "—" }
        }.take(3)
        if (previewNames.isNotEmpty()) {
            val suffix = if (invitees.size > previewNames.size) " +${invitees.size - previewNames.size}" else ""
            "Conference: ${previewNames.joinToString(", ")}$suffix"
        } else {
            "Conference (${invitees.size + 1})"
        }
    }
    val allParticipants = buildSet {
        add(agentId)
        addAll(invitees)
    }
    _conferenceSessions.update { cur ->
        cur + (
            confSessionId to ConferenceSession(
                sessionId = confSessionId,
                title = cleanTitle,
                participantIds = allParticipants,
                participantNames = participantNames,
                startedAtMs = clock(),
                hostInitiated = true,
            )
            )
    }
    val trimmedInitial = initialMessage.trim()
    circuit!!.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = selfFullName,
            toId = invitees.first(),
            text = trimmedInitial,
            dialog = ImDialog.SESSION_CONFERENCE_START,
            sessionIdForIm = confSessionId,
            binaryBucket = Messages.conferenceBucket(invitees),
        ),
    )
    if (trimmedInitial.isNotEmpty()) {
        appendConferenceChatEntry(
            confSessionId = confSessionId,
            fromId = agentId,
            fromName = selfFullName,
            text = trimmedInitial,
            outgoing = true,
            fromLocalSend = true,
        )
    }
    return confSessionId
}

/** Send a message to an active ad-hoc conference session (`IM_SESSION_SEND`, dialog = 17). */
internal fun ViewerSession.sendConferenceChatImpl(conferenceSessionId: UUID, text: String) {
    requireConnected()
    if (conferenceSessionId == Messages.NULL_UUID) return
    val t = text.trim()
    if (t.isEmpty()) return
    if (conferenceSessionId !in _conferenceSessions.value) return
    recordUserActivity()
    if (!RlvaImGate.checkSendImOrNotice(this, conferenceSessionId)) return
    val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
    if (chunks.isEmpty()) return
    val selfFullName = login!!.fullName
    for (chunk in chunks) {
        appendConferenceChatEntry(
            confSessionId = conferenceSessionId,
            fromId = agentId,
            fromName = selfFullName,
            text = chunk,
            outgoing = true,
            fromLocalSend = true,
        )
        circuit!!.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = selfFullName,
                toId = conferenceSessionId,
                text = chunk,
                dialog = ImDialog.SESSION_SEND,
                sessionIdForIm = conferenceSessionId,
            ),
        )
    }
}

/**
 * Accept an incoming [PendingOffer.ConferenceInvitation], registering the conference session
 * and posting `ChatSessionRequest` with method `"accept invitation"` when advertised.
 */
internal fun ViewerSession.acceptConferenceInvitationImpl(invitation: PendingOffer.ConferenceInvitation) {
    val _ = acceptConferenceInvitationResultImpl(invitation)
}

internal fun ViewerSession.acceptConferenceInvitationResultImpl(invitation: PendingOffer.ConferenceInvitation): SessionActionResult {
    requireConnected()
    val confId = invitation.sessionId
    if (confId == Messages.NULL_UUID) return SessionActionResult.Skipped("Invalid conference session ID")
    if (!RlvaImGate.checkAcceptConferenceInvitationOrNotice(this, invitation)) {
        return SessionActionResult.BlockedByRlva(
            reason = "Conference invitations are restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaImRestricted,
        )
    }
    val selfFullName = login!!.fullName
    val participantIds = buildSet {
        add(agentId)
        invitation.fromId?.takeIf { it != Messages.NULL_UUID }?.let { add(it) }
        invitation.initialParticipants.filter { it != Messages.NULL_UUID }.forEach { add(it) }
    }
    val participantNames = LinkedHashMap<UUID, String>(participantIds.size)
    participantNames[agentId] = selfFullName
    for (pid in participantIds) {
        if (pid == agentId) continue
        participantNames[pid] = if (pid == invitation.fromId && invitation.fromName.isNotBlank() && invitation.fromName != "—") {
            invitation.fromName
        } else {
            resolveConferenceParticipantName(pid)
        }
    }
    _conferenceSessions.update { cur ->
        if (cur.containsKey(confId)) {
            cur
        } else {
            cur + (
                confId to ConferenceSession(
                    sessionId = confId,
                    title = invitation.sessionName.ifBlank { "${invitation.fromName.ifBlank { "Resident" }}'s Conference" },
                    participantIds = participantIds,
                    participantNames = participantNames,
                    startedAtMs = clock(),
                    hostInitiated = false,
                )
                )
        }
    }
    if (invitation.text.isNotBlank() && _conferenceChat.value[confId].isNullOrEmpty()) {
        appendConferenceChatEntry(
            confSessionId = confId,
            fromId = invitation.fromId,
            fromName = invitation.fromName.ifBlank { "—" },
            text = invitation.text,
            outgoing = false,
        )
        markConferenceRead(confId)
    }
    _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
        scope.launch { postChatSessionRequest(capUrl, "accept invitation", confId) }
    }
    _offers.update { list -> list.filterNot { it.id == invitation.id } }
    resolveNotificationsByReference(
        referenceId = invitation.id.toString(),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Joined",
        resolutionReason = NotificationResolutionReason.Joined,
    )
    return SessionActionResult.Executed
}

/** Decline an incoming [PendingOffer.ConferenceInvitation] without joining the session. */
internal fun ViewerSession.declineConferenceInvitationImpl(invitation: PendingOffer.ConferenceInvitation) {
    requireConnected()
    val confId = invitation.sessionId
    val capUrl = _capabilities.value["ChatSessionRequest"]
    if (capUrl != null) {
        scope.launch { postChatSessionRequest(capUrl, "decline invitation", confId) }
    } else if (confId != Messages.NULL_UUID) {
        circuit?.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login!!.fullName,
                toId = confId,
                text = "",
                dialog = ImDialog.SESSION_LEAVE,
                sessionIdForIm = confId,
            ),
        )
    }
    _offers.update { list -> list.filterNot { it.id == invitation.id } }
    resolveNotificationsByReference(
        referenceId = invitation.id.toString(),
        status = NotificationStatus.DISMISSED,
        resolutionSummary = "Declined",
        resolutionReason = NotificationResolutionReason.Declined,
    )
}

/** Explicitly leave an active ad-hoc conference session (`IM_SESSION_LEAVE`, dialog = 18). */
internal fun ViewerSession.leaveConferenceSessionImpl(conferenceSessionId: UUID) {
    requireConnected()
    val wasActive = _conferenceSessions.value.containsKey(conferenceSessionId)
    _conferenceSessions.update { it - conferenceSessionId }
    _conferenceChat.update { it - conferenceSessionId }
    synchronized(unreadCursorLock) { conferenceReadCursorIds.remove(conferenceSessionId) }
    recomputeChatUnreadState()
    if (wasActive) {
        circuit!!.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login!!.fullName,
                toId = conferenceSessionId,
                text = "",
                dialog = ImDialog.SESSION_LEAVE,
                sessionIdForIm = conferenceSessionId,
            ),
        )
    }
}

/**
 * Invite additional residents into an active ad-hoc conference session by posting
 * `ChatSessionRequest` with `method = "invite"`, `session-id = conferenceSessionId`, and
 * `params = filteredIds`. Newly accepted participants are merged into [conferenceSessions]
 * via incoming `ChatterBoxSessionAgentListUpdates`.
 */
internal suspend fun ViewerSession.inviteToConferenceSessionImpl(
    conferenceSessionId: UUID,
    participantIds: Collection<UUID>,
): ChatSessionRequestResult {
    if (_state.value != ConnectionState.CONNECTED) {
        return ChatSessionRequestResult(
            ok = false,
            errorDetail = "Not connected",
        )
    }
    if (conferenceSessionId == Messages.NULL_UUID) {
        return ChatSessionRequestResult(
            ok = false,
            errorDetail = "Invalid conference session",
        )
    }
    val conference = _conferenceSessions.value[conferenceSessionId]
        ?: return ChatSessionRequestResult(
            ok = false,
            errorDetail = "Conference session is no longer active",
        )
    val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
        ?: return ChatSessionRequestResult(
            ok = false,
            errorDetail = "ChatSessionRequest capability unavailable",
        )
    val filteredIds = LinkedHashSet<UUID>(participantIds.size)
    for (id in participantIds) {
        if (id != Messages.NULL_UUID && id != agentId && id !in conference.participantIds) {
            val _ = filteredIds.add(id)
        }
    }
    if (filteredIds.isEmpty()) {
        return ChatSessionRequestResult(
            ok = false,
            errorDetail = "No eligible participants to invite",
        )
    }
    if (!RlvaImGate.checkStartConferenceOrNotice(this, filteredIds)) {
        return ChatSessionRequestResult(
            ok = false,
            errorDetail = "Instant messages are restricted by RLVa",
        )
    }
    return postChatSessionRequest(
        capUrl = capUrl,
        method = "invite",
        groupSessionId = conferenceSessionId,
        params = filteredIds.toList(),
    )
}

/** Accept the inventory attachment on a received [GroupNotice] (`IM_GROUP_NOTICE_INVENTORY_ACCEPTED`, dialog = 33). */
internal fun ViewerSession.acceptGroupNoticeAttachmentImpl(notice: GroupNotice) {
    requireConnected()
    if (!notice.hasAttachment || notice.attachmentState != NoticeAttachmentState.AVAILABLE) return
    val targetFolder = defaultFolderForAssetType(notice.attachmentAssetType ?: -1)
    sendAcceptAndAwaitInventoryDelivery(targetFolders = listOf(targetFolder)) {
        circuit!!.send(
            Messages.instantMessage(
                agentId = agentId,
                sessionId = sessionId,
                fromName = login!!.fullName,
                toId = notice.groupId,
                text = "",
                dialog = ImDialog.GROUP_NOTICE_INVENTORY_ACCEPTED,
                sessionIdForIm = notice.id,
                binaryBucket = Messages.uuidBytes(targetFolder),
            ),
        )
    }
    _groupNotices.update { list ->
        list.map { if (it.id == notice.id) it.copy(attachmentState = NoticeAttachmentState.ACCEPTED) else it }
    }
    resolveNotificationsByReference(
        referenceId = notice.id.toString(),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Saved to Inventory",
        resolutionReason = NotificationResolutionReason.SavedToInventory,
    )
}

/** Decline the inventory attachment on a received [GroupNotice] (`IM_GROUP_NOTICE_INVENTORY_DECLINED`, dialog = 34). */
internal fun ViewerSession.declineGroupNoticeAttachmentImpl(notice: GroupNotice) {
    requireConnected()
    if (!notice.hasAttachment || notice.attachmentState != NoticeAttachmentState.AVAILABLE) return
    circuit!!.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = login!!.fullName,
            toId = notice.groupId,
            text = "",
            dialog = ImDialog.GROUP_NOTICE_INVENTORY_DECLINED,
            sessionIdForIm = notice.id,
        ),
    )
    _groupNotices.update { list ->
        list.map { if (it.id == notice.id) it.copy(attachmentState = NoticeAttachmentState.DECLINED) else it }
    }
    resolveNotificationsByReference(
        referenceId = notice.id.toString(),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Declined",
        resolutionReason = NotificationResolutionReason.Declined,
    )
}
