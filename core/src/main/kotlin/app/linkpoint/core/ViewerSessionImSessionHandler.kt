package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.MAX_TERRAIN_RAW_DOWNLOAD_BYTES
import app.linkpoint.core.ViewerSession.Companion.TERRAIN_RAW_SIZE_BYTES
import app.linkpoint.core.ViewerSession.Companion.sortRegionSearchResults
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialUpdate
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.applyMaterialIdUpdates
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.LandmarkParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedFavoriteLandmark
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.sendInstantMessageImpl(toId: UUID, text: String, peerName: String? = null) {
    val _ = sendInstantMessageResultImpl(toId, text, peerName)
}

internal fun ViewerSession.sendInstantMessageResultImpl(
    toId: UUID,
    text: String,
    peerName: String? = null,
): SessionActionResult {
    requireConnected()
    val t = text.trim()
    if (t.isEmpty()) return SessionActionResult.Skipped("Message is empty")
    recordUserActivity()
    val resolvedPeer = peerName?.takeIf { it.isNotBlank() }
        ?: names[toId]?.takeIf { it.isNotBlank() }
        ?: _friends.value.firstOrNull { it.id == toId }?.name?.takeIf { it.isNotBlank() }
    val hasActiveThread = _chat.value.any { it.kind == ChatKind.IM && it.fromId == toId }
    if (!hasActiveThread && !RlvaImGate.checkStartImOrNotice(this, toId, resolvedPeer)) {
        return SessionActionResult.BlockedByRlva(
            reason = "Instant messages are restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaImRestricted,
        )
    }
    if (!RlvaImGate.checkSendImOrNotice(this, toId, resolvedPeer)) {
        return SessionActionResult.BlockedByRlva(
            reason = "Instant messages are restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaImRestricted,
        )
    }
    setImTyping(toId, false)
    val sid = Messages.imSessionId(agentId, toId)
    val chunks = ChatOutboundPipeline.prepareOutbound(t, channel = 0, options = chatOutboundOptionsBacking.copy(wrapOutgoingOoc = false))
    if (chunks.isEmpty()) return SessionActionResult.Skipped("Message is empty")
    val emittedEntryIds = HashSet<Long>(chunks.size)
    val selfFullName = login!!.fullName
    for (chunk in chunks) {
        circuit!!.send(Messages.instantMessage(agentId, sessionId, selfFullName, toId, chunk))
        val entryId = appendLiveChat { id ->
            ChatEntry(
                id = id,
                kind = ChatKind.IM,
                fromId = toId,
                fromName = selfFullName,
                text = chunk,
                chatType = 1,
                sessionId = sid,
                outgoing = true,
                timestampMs = clock(),
                peerName = resolvedPeer,
            )
        }
        val _ = emittedEntryIds.add(entryId)
    }
    if (resolvedPeer == null && toId != Messages.NULL_UUID) {
        // Request only after the entry exists: a reply processed before
        // addChat would backfill nothing and leave peerName blank for good
        // (requestedNames also suppresses any re-request). The re-check
        // covers a reply to an earlier in-flight request landing between
        // the resolvedPeer lookup and addChat; a reply landing after the
        // re-check finds the entry already in _chat and backfills it.
        val learned = names[toId]?.takeIf { it.isNotBlank() }
        if (learned != null) {
            _chat.update { list ->
                list.map { e ->
                    if (e.id in emittedEntryIds && e.peerName.isNullOrBlank()) e.copy(peerName = learned) else e
                }
            }
        } else {
            requestNames(listOf(toId))
        }
    }
    return SessionActionResult.Executed
}

/**
 * Sends a 1-to-1 IM typing indicator (`ImDialog.TYPING_START` / `ImDialog.TYPING_STOP`) to
 * [toId]. Deduplicated per peer and safely no-ops when disconnected or targeting self/null.
 */
internal fun ViewerSession.setImTypingImpl(toId: UUID, typing: Boolean) {
    if (toId == Messages.NULL_UUID) return
    val c = circuit ?: run {
        if (!typing) synchronized(outgoingTypingLock) { outgoingImTypingPeers.remove(toId) }
        return
    }
    val fromName = login?.fullName ?: return
    if (toId == agentId) return
    val shouldSend = synchronized(outgoingTypingLock) {
        if (typing) {
            if (!typingSettingsBacking.sendImTypingIndicators || !RlvaImGate.canSendIm(rlva, toId, names[toId])) {
                false
            } else {
                outgoingImTypingPeers.add(toId)
            }
        } else {
            outgoingImTypingPeers.remove(toId)
        }
    }
    if (!shouldSend) return
    val dialog = if (typing) ImDialog.TYPING_START else ImDialog.TYPING_STOP
    c.send(Messages.instantMessage(agentId, sessionId, fromName, toId, "", dialog = dialog))
}

/**
 * Lazily start a group chat session on demand (bounded by [MAX_ACTIVE_GROUP_SESSIONS]).
 * Uses the region's `ChatSessionRequest` capability when advertised, falling back to UDP
 * `IM_SESSION_GROUP_START` (`dialog = 15`).
 */
internal fun ViewerSession.startGroupSessionImpl(groupId: UUID) {
    requireConnected()
    if (groupId == UUID(0, 0)) return
    if (!RlvaImGate.checkStartGroupSessionOrNotice(this, groupId)) return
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
        sendGroupSessionIm(oldId, ImDialog.SESSION_LEAVE)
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
                            sendGroupSessionIm(groupId, ImDialog.SESSION_GROUP_START)
                        }
                        markGroupSessionReady(groupId)
                    }
                }
            } finally {
                _groupSessionStartSettledCount.update { it + 1L }
            }
        }
    } else {
        sendGroupSessionIm(groupId, ImDialog.SESSION_GROUP_START)
        if (groupSessionEpoch.get() == myEpoch && _state.value == ConnectionState.CONNECTED) {
            markGroupSessionReady(groupId)
        }
        _groupSessionStartSettledCount.update { it + 1L }
    }
}

private fun ViewerSession.sendGroupSessionIm(groupId: UUID, dialog: Int) {
    val activeLogin = login ?: return
    circuit?.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = activeLogin.fullName,
            toId = groupId,
            text = "",
            dialog = dialog,
            sessionIdForIm = groupId,
        ),
    )
}
