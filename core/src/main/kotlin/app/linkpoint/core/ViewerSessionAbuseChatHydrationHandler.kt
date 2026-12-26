package app.linkpoint.core

import app.linkpoint.core.ViewerSession.BudgetEviction
import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.chat.ChatHistoryDeduplicator
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.GestureEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionAbuseChatHydrationHandler(
    private val session: ViewerSession,
    private val serverDmSyncHandler: ViewerSessionServerDmSyncHandler,
) {
    fun appendGroupChatEntry(
        groupId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = with(session) {
        chatHandler.appendGroupChatEntry(groupId, fromId, fromName, text, outgoing, fromLocalSend)
    }

    fun handleIncomingConferenceInvitation(
        confSessionId: UUID,
        senderId: UUID?,
        senderName: String,
        sessionName: String?,
        messageText: String,
    ) = with(session) {
        chatHandler.handleIncomingConferenceInvitation(confSessionId, senderId, senderName, sessionName, messageText)
    }

    fun trimParticipantsMapToCap(
        participants: LinkedHashMap<UUID, GroupSessionParticipant>,
        maxParticipants: Int,
        protectedSelfId: UUID?,
    ) {
        with(session) {
            val safeCap = maxParticipants.coerceAtLeast(1)
            if (participants.size <= safeCap) return
            val iterator = participants.entries.iterator()
            while (participants.size > safeCap && iterator.hasNext()) {
                val entry = iterator.next()
                if (protectedSelfId != null && entry.key == protectedSelfId) continue
                iterator.remove()
            }
            if (participants.size > safeCap) {
                val fallback = participants.entries.iterator()
                while (participants.size > safeCap && fallback.hasNext()) {
                    val _ = fallback.next()
                    fallback.remove()
                }
            }
        }
    }

    fun appendConferenceChatEntry(
        confSessionId: UUID,
        fromId: UUID?,
        fromName: String,
        text: String,
        outgoing: Boolean,
        fromLocalSend: Boolean = false,
    ) = with(session) {
        chatHandler.appendConferenceChatEntry(confSessionId, fromId, fromName, text, outgoing, fromLocalSend)
    }

    suspend fun postChatSessionRequest(
        capUrl: String,
        method: String,
        groupSessionId: UUID,
        params: Any? = null,
    ): ChatSessionRequestResult = with(session) {
        chatHandler.postChatSessionRequest(capUrl, method, groupSessionId, params)
    }

    suspend fun setGroupParticipantMute(
        groupId: UUID,
        targetAgentId: UUID,
        muteText: Boolean,
        muteVoice: Boolean,
    ): GroupModerationResult = with(session) {
        chatHandler.setGroupParticipantMute(groupId, targetAgentId, muteText, muteVoice)
    }

    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean {
        with(session) {
            val pending = voice.incomingCall.value ?: return false
            if (callId != null && pending.callId != callId) return false
            val capUrl = _capabilities.value["ChatSessionRequest"]
            if (pending.channelUri.isNotBlank() && capUrl != null) {
                scope.launch { postChatSessionRequest(capUrl, "accept invitation", pending.sessionId) }
            }
            var resolvedChannelInfo: app.linkpoint.core.voice.VoiceChannelInfo? = pending.channelInfo
            val accepted = voice.acceptIncomingCall(callId) { call ->
                val url = _capabilities.value["ChatSessionRequest"] ?: return@acceptIncomingCall null
                val res = postChatSessionRequest(url, "accept invitation", call.sessionId)
                if (!res.ok) return@acceptIncomingCall null
                res.voiceChannelInfo?.let { info ->
                    resolvedChannelInfo = info
                    return@acceptIncomingCall info.channel to info.credentials
                }
                val reply = res.body ?: return@acceptIncomingCall null
                val creds = reply["voice_credentials"].asLlsdMap() ?: reply["voice_info"].asLlsdMap()
                val uri = (creds?.get("channel_uri") ?: reply["channel_uri"])?.toString().orEmpty().trim()
                val cred = (creds?.get("channel_credentials") ?: reply["channel_credentials"])?.toString().orEmpty()
                if (uri.isNotEmpty()) {
                    resolvedChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo(channel = uri, credentials = cred)
                    uri to cred
                } else {
                    null
                }
            }
            if (accepted) {
                _activeVoiceChannelLabel.value = pending.label
                resolvedChannelInfo?.let { info ->
                    _activeMultiagentCall.value = app.linkpoint.core.voice.ActiveVoiceCall(
                        sessionId = pending.sessionId,
                        label = pending.label,
                        channelInfo = info,
                        isGroupCall = pending.isGroupCall,
                    )
                }
            }
            return accepted
        }
    }

    /**
     * Reject a pending incoming WebRTC voice call/session invite and notify the simulator via
     * `ChatSessionRequest` (`"decline invitation"`) when advertised.
     */
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean = with(session) {
        voice.rejectIncomingCall(callId) { call ->
            _capabilities.value["ChatSessionRequest"]?.let { capUrl ->
                scope.launch { postChatSessionRequest(capUrl, "decline invitation", call.sessionId) }
            }
        }
    }

    fun sendChat(text: String, chatType: Int = 1, channel: Int = 0) {
        with(session) {
            requireConnected()
            val t = text.trim()
            if (t.isEmpty()) return
            recordUserActivity()
            if (channel == 0 && !rlva.canSendChat(0)) {
                _notices.tryEmit(ViewerNotice.Error("Public chat is restricted by RLVa", typedReason = SessionNoticeReason.RlvaPublicChatRestricted))
                return
            }
            val outboundOptions = chatOutboundOptionsBacking
            val transformed = ChatOutboundPipeline.transformText(t, channel = channel, options = outboundOptions)
            if (channel == 0) {
                setLocalChatTyping(false)
                val matched = if (gesturesEnabled()) {
                    GestureEngine.matchChatTriggers(transformed, _activeGestures.value)
                } else {
                    null
                }
                if (matched != null) {
                    for (gesture in matched.gestures) {
                        scope.launch { executeGestureSteps(gesture) }
                    }
                    if (matched.revisedText.isNotBlank()) {
                        val parsed = LocalChatCommandParser.parse(matched.revisedText, defaultChatType = chatType)
                        if (parsed != null && rlva.canSendChat(parsed.channel)) {
                            for (chunk in ChatOutboundPipeline.splitForTransmission(parsed.message, outboundOptions, parsed.channel)) {
                                circuit!!.send(Messages.chatFromViewer(agentId, sessionId, chunk, parsed.chatType, parsed.channel))
                            }
                        }
                    }
                    return
                }
            }
            for (chunk in ChatOutboundPipeline.splitForTransmission(transformed, outboundOptions, channel)) {
                circuit!!.send(Messages.chatFromViewer(agentId, sessionId, chunk, chatType, channel))
            }
        }
    }

    /**
     * Broadcasts local chat typing status (`ChatType.START_TYPING` / `ChatType.STOP_TYPING`) on
     * channel `0` and starts/stops the matching typing animation (`ANIM_AGENT_TYPE` or the active
     * client AO `TYPING` slot override). Deduplicated so repeated calls with the same state do
     * not flood the simulator, and safely no-ops when disconnected or when RLVa blocks channel `0`.
     */
    fun setLocalChatTyping(typing: Boolean) {
        with(session) {
            val c = circuit ?: run {
                if (!typing) {
                    synchronized(outgoingTypingLock) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        activeTypingAnimationId = null
                    }
                }
                return
            }
            if (!rlva.canSendChat(0)) {
                var clearedTyping = false
                synchronized(outgoingTypingLock) {
                    if (localTypingIndicatorSent) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        clearedTyping = true
                    }
                    if (!typing) {
                        activeTypingAnimationId = null
                    }
                }
                if (clearedTyping) {
                    sendAgentUpdate()
                }
                return
            }
            var chatTypeToSend: Int? = null
            var animToSend: Pair<UUID, Boolean>? = null
            var typingStateChanged = false
            synchronized(outgoingTypingLock) {
                if (typing) {
                    val settings = typingSettingsBacking
                    if (settings.sendLocalTypingIndicators && !localTypingIndicatorSent) {
                        localTypingIndicatorSent = true
                        updateTypingAgentStateLocked(true)
                        chatTypeToSend = ChatType.START_TYPING
                        typingStateChanged = true
                    }
                    if (settings.playTypingAnimation && activeTypingAnimationId == null) {
                        val targetAnim = typingAnimationOverrideProvider?.invoke() ?: AvatarAnimations.TYPE_ANIM_ID
                        activeTypingAnimationId = targetAnim
                        animToSend = targetAnim to true
                    }
                } else {
                    if (localTypingIndicatorSent) {
                        localTypingIndicatorSent = false
                        updateTypingAgentStateLocked(false)
                        chatTypeToSend = ChatType.STOP_TYPING
                        typingStateChanged = true
                    }
                    activeTypingAnimationId?.let { prevAnim ->
                        activeTypingAnimationId = null
                        animToSend = prevAnim to false
                    }
                }
            }
            chatTypeToSend?.let { chatType ->
                c.send(Messages.chatFromViewer(agentId, sessionId, "", chatType, 0))
            }
            animToSend?.let { anim ->
                c.send(Messages.agentAnimations(agentId, sessionId, listOf(anim)))
            }
            if (typingStateChanged) {
                sendAgentUpdate()
            }
        }
    }

    /**
     * Submit an in-world abuse report explicitly confirmed by the resident.
     *
     * When [AbuseReportRequest.screenshotJ2kBytes] is non-empty and the simulator advertises
     * `SendUserReportWithScreenshot`, posts the LLSD metadata payload to the capability and uploads
     * the encoded JPEG2000 codestream to the returned one-time `uploader` URL (matching Official
     * Viewer `llfloaterreporter.cpp`). When the capability is absent or no screenshot is attached,
     * falls back cleanly to reliable zerocoded UDP `UserReport` (Low 133).
     */
    suspend fun submitAbuseReport(request: AbuseReportRequest): AbuseReportResult {
        with(session) {
            requireConnected()
            val cleanSummary = request.summary.trim()
            require(cleanSummary.isNotEmpty()) { "Abuse report summary must not be blank" }
            val cleanDetails = request.details.trim()
            val resolvedPosition = request.position ?: _agentPosition.value ?: Vec3.ZERO
            val resolvedRegionName = request.regionName?.takeIf { it.isNotBlank() }
                ?: _region.value?.name.orEmpty()
            val resolvedRegionId = request.regionId ?: _region.value?.regionId ?: Messages.NULL_UUID
            val resolvedVersion = request.versionString?.takeIf { it.isNotBlank() } ?: ViewerIdentity.IDENTITY

            val screenshotBytes = request.screenshotJ2kBytes?.takeIf { it.isNotEmpty() }
            val capUrl = _capabilities.value["SendUserReportWithScreenshot"]?.takeIf { it.isNotBlank() }

            if (screenshotBytes != null && capUrl != null) {
                val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(capUrl)
                val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                val screenshotId = request.screenshotId?.takeUnless { it == Messages.NULL_UUID } ?: UUID.randomUUID()
                val payloadMap = AbuseReportCodec.toLlsdMap(
                    request = request.copy(summary = cleanSummary, details = cleanDetails),
                    resolvedPosition = resolvedPosition,
                    resolvedRegionName = resolvedRegionName,
                    resolvedRegionId = resolvedRegionId,
                    resolvedScreenshotId = screenshotId,
                    resolvedVersionString = resolvedVersion,
                )
                val step1 = http.post(
                    capUrl,
                    Llsd.toXml(payloadMap).toByteArray(Charsets.UTF_8),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    30_000,
                    maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                )
                if (!step1.ok) {
                    throw java.io.IOException("Abuse report submission failed (HTTP ${step1.status}).")
                }
                val m1 = Llsd.parseXml(step1.body).asLlsdMap().orEmpty()
                val uploader = m1["uploader"]?.toString()?.takeIf { it.isNotBlank() }
                if (uploader != null) {
                    validateUploaderUrl(uploader)
                    val step2 = http.post(
                        uploader,
                        screenshotBytes,
                        "application/octet-stream",
                        mapOf("Accept" to "application/llsd+xml"),
                        45_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                    if (!step2.ok) {
                        throw java.io.IOException("Abuse report screenshot upload failed (HTTP ${step2.status}).")
                    }
                    val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
                    val state = m2["state"]?.toString()
                    if (state != null && state != "complete") {
                        val err = m2["error"].asLlsdMap()?.get("message")?.toString()
                            ?: "Abuse report screenshot upload failed ($state)."
                        throw java.io.IOException(err)
                    }
                    return AbuseReportResult(
                        transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                        screenshotUploaded = true,
                        screenshotId = screenshotId,
                        message = "Abuse report submitted with screenshot.",
                    )
                }
                val state = m1["state"]?.toString()
                if (state == "complete") {
                    return AbuseReportResult(
                        transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                        screenshotUploaded = false,
                        screenshotId = screenshotId,
                        message = "Abuse report submitted.",
                    )
                }
                val err = m1["error"].asLlsdMap()?.get("message")?.toString()
                    ?: "Simulator did not return a screenshot uploader URL."
                throw java.io.IOException(err)
            }

            val c = circuit ?: throw java.io.IOException("No active simulator circuit.")
            c.send(
                Messages.userReport(
                    agentId = agentId,
                    sessionId = sessionId,
                    reportType = request.reportType,
                    category = request.category.id,
                    position = resolvedPosition,
                    checkFlags = request.checkFlags,
                    screenshotId = Messages.NULL_UUID,
                    objectId = request.objectId ?: Messages.NULL_UUID,
                    abuserId = request.abuserId ?: Messages.NULL_UUID,
                    abuseRegionName = resolvedRegionName,
                    abuseRegionId = resolvedRegionId,
                    summary = cleanSummary,
                    details = cleanDetails,
                    versionString = resolvedVersion,
                ),
            )
            val confirmation = if (screenshotBytes != null) {
                "Abuse report submitted via simulator (screenshot upload unavailable in this region)."
            } else {
                "Abuse report submitted."
            }
            return AbuseReportResult(
                transport = AbuseReportTransport.UDP_FALLBACK,
                screenshotUploaded = false,
                screenshotId = null,
                message = confirmation,
            )
        }
    }

    /**
     * Prepends hydrated historical local/IM entries before any live session entries without
     * advancing live IDs, incrementing unread counts, or emitting live notifications.
     * Repeated calls replace previously hydrated local entries idempotently, atomically preserve
     * any historical server DM entries (`serverMessageId != null`) that arrived concurrently
     * while server DM sync is enabled, and deduplicate historical IMs against any live or
     * `ReadOfflineMsgs` entries already present.
     */
    fun hydrateChatHistory(entries: List<ChatEntry>) {
        with(session) {
            val historical = entries.filter { it.isHistorical && it.id < 0L }
            _chat.update { current ->
                val preserveServerDms = _serverDmSyncEnabled.value
                val live = ArrayList<ChatEntry>()
                val existingServerDms = ArrayList<ChatEntry>()
                for (entry in current) {
                    if (!entry.isHistorical) {
                        live.add(entry)
                    } else if (preserveServerDms && entry.serverMessageId != null) {
                        existingServerDms.add(entry)
                    }
                }
                val mergedHistorical = if (existingServerDms.isEmpty()) {
                    historical
                } else {
                    val nonImHistorical = ArrayList<ChatEntry>()
                    val incomingImsBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                    for (entry in historical) {
                        val sid = entry.sessionId
                        if (entry.kind == ChatKind.IM && sid != null) {
                            incomingImsBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        } else {
                            nonImHistorical.add(entry)
                        }
                    }
                    val serverDmsBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                    for (entry in existingServerDms) {
                        val sid = entry.sessionId
                        if (entry.kind == ChatKind.IM && sid != null) {
                            serverDmsBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        } else {
                            nonImHistorical.add(entry)
                        }
                    }
                    val allSessionIds = LinkedHashSet<UUID>(serverDmsBySession.size + incomingImsBySession.size)
                    allSessionIds.addAll(serverDmsBySession.keys)
                    allSessionIds.addAll(incomingImsBySession.keys)

                    val combined = ArrayList<ChatEntry>(nonImHistorical.size + existingServerDms.size + historical.size)
                    combined.addAll(nonImHistorical)
                    for (sid in allSessionIds) {
                        val serverList = serverDmsBySession[sid]
                        val incomingList = incomingImsBySession[sid]
                        when {
                            serverList.isNullOrEmpty() && !incomingList.isNullOrEmpty() -> combined.addAll(incomingList)

                            !serverList.isNullOrEmpty() && incomingList.isNullOrEmpty() -> combined.addAll(serverList)

                            !serverList.isNullOrEmpty() && !incomingList.isNullOrEmpty() -> {
                                combined.addAll(
                                    ChatHistoryDeduplicator.mergeImSources(
                                        primary = serverList,
                                        secondary = incomingList,
                                    ),
                                )
                            }
                        }
                    }
                    combined.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
                    combined
                }
                val dedupedHistorical = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
                    historical = mergedHistorical,
                    live = live,
                )
                (dedupedHistorical + live).takeLast(effectiveMaxChatEntries)
            }
            _chatHistoryHydrationInvocations.update { it + 1 }
        }
    }

    /**
     * Prepends hydrated historical group chat entries per group before any live session entries
     * without starting group sessions, incrementing unread counts, or emitting notifications.
     * Repeated calls replace previously hydrated entries idempotently.
     */
    fun hydrateGroupChatHistory(byGroup: Map<UUID, List<GroupChatEntry>>) {
        with(session) {
            var evictedByLru = false
            _groupChat.update { current ->
                val next = LinkedHashMap<UUID, List<GroupChatEntry>>()
                for ((groupId, existing) in current) {
                    val live = existing.filterNot { it.isHistorical }
                    if (live.isNotEmpty()) {
                        next[groupId] = live.takeLast(effectiveMaxGroupChatPerSession)
                    }
                }
                for ((groupId, entries) in byGroup) {
                    val historical = entries.filter { it.isHistorical && it.id < 0L }
                    if (historical.isEmpty()) continue
                    val live = next.remove(groupId).orEmpty()
                    next[groupId] = (historical + live).takeLast(effectiveMaxGroupChatPerSession)
                }
                val evictedSessions = if (next.size > effectiveMaxRetainedGroupChatSessions) ArrayList<UUID>(2) else null
                pruneSessionMapLru(
                    map = next,
                    maxSessions = effectiveMaxRetainedGroupChatSessions,
                    protectedId = null,
                    activeIds = startedGroupSessions.keys,
                    evictedSessionsOut = evictedSessions,
                )
                evictedByLru = !evictedSessions.isNullOrEmpty()
                next
            }
            val budgetEviction = enforceGlobalGroupAndConferenceChatBudget()
            if (evictedByLru || budgetEviction != null) {
                recomputeChatUnreadState()
            }
            _groupChatHistoryHydrationInvocations.update { it + 1 }
        }
    }

    /** Removes all hydrated historical chat, server DM history, and group chat entries while preserving live messages. */
    fun clearHistoricalChat() {
        with(session) {
            synchronized(serverDmCacheLock) {
                serverDmSyncHandler.cancelAndClearServerDmHistoryLocked()
                _chat.update { current -> current.filterNot { it.isHistorical } }
            }
            _groupChat.update { current ->
                val next = LinkedHashMap<UUID, List<GroupChatEntry>>()
                for ((groupId, entries) in current) {
                    val live = entries.filterNot { it.isHistorical }
                    if (live.isNotEmpty()) {
                        next[groupId] = live
                    }
                }
                next
            }
        }
    }

    /** Clears all retained in-memory local, IM, group, and conference transcripts and unread cursors. */
    fun clearRetainedChat() {
        with(session) {
            _chat.value = emptyList()
            _groupChat.value = emptyMap()
            _conferenceChat.value = emptyMap()
            resetUnreadCounts()
        }
    }

    /** Append a user-visible local system message to the chat transcript (e.g. slash command errors). */
    fun appendSystemMessage(text: String) {
        with(session) {
            val clean = text.trim()
            if (clean.isNotEmpty()) system(clean)
        }
    }

    fun <T> pruneSessionMapLru(
        map: LinkedHashMap<UUID, List<T>>,
        maxSessions: Int,
        protectedId: UUID?,
        activeIds: Set<UUID>,
        evictedSessionsOut: MutableList<UUID>? = null,
    ) {
        with(session) {
            while (map.size > maxSessions) {
                val victim =
                    map.keys.firstOrNull { it != protectedId && it !in activeIds }
                        ?: map.keys.firstOrNull { it != protectedId }
                        ?: break
                val _ = map.remove(victim)
                if (evictedSessionsOut != null) {
                    val _ = evictedSessionsOut.add(victim)
                }
            }
        }
    }

    fun enforceGlobalGroupAndConferenceChatBudget(
        protectedGroupId: UUID? = null,
        protectedConferenceId: UUID? = null,
    ): BudgetEviction? {
        with(session) {
            synchronized(chatBudgetLock) {
                val currentGroups = _groupChat.value
                val currentConferences = _conferenceChat.value
                var total = currentGroups.values.sumOf { it.size } + currentConferences.values.sumOf { it.size }
                if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) return null

                val groups = LinkedHashMap<UUID, List<GroupChatEntry>>(currentGroups)
                val conferences = LinkedHashMap<UUID, List<ConferenceChatEntry>>(currentConferences)
                val activeGroups = startedGroupSessions.keys.toSet()
                val activeConferences = _conferenceSessions.value.keys
                val eviction = BudgetEviction()
                var groupsModified = false
                var conferencesModified = false

                fun <T> shedFromMap(
                    map: LinkedHashMap<UUID, List<T>>,
                    protectedId: UUID?,
                    onlyInactive: Boolean,
                    activeIds: Set<UUID>,
                    onRemoveSession: (UUID) -> Unit,
                    onTrimEntries: (UUID, List<T>) -> Unit,
                ): Boolean {
                    if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) return false
                    var modified = false
                    val candidates = map.keys.filter { id ->
                        id != protectedId && (!onlyInactive || id !in activeIds)
                    }
                    for (id in candidates) {
                        if (total <= effectiveMaxTotalGroupAndConferenceChatEntries) break
                        val list = map[id] ?: continue
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        if (list.size <= excess) {
                            val _ = map.remove(id)
                            total -= list.size
                            onRemoveSession(id)
                            modified = true
                        } else {
                            val shed = list.subList(0, excess)
                            val remaining = ArrayList<T>(list.size - excess)
                            val _ = remaining.addAll(list.subList(excess, list.size))
                            map[id] = remaining
                            total -= excess
                            onTrimEntries(id, shed)
                            modified = true
                        }
                    }
                    return modified
                }

                // Pass 1: shed oldest inactive group and conference maps first.
                if (shedFromMap(groups, protectedGroupId, onlyInactive = true, activeIds = activeGroups, eviction::addRemovedGroupSession, eviction::addTrimmedGroupEntries)) {
                    groupsModified = true
                }
                if (shedFromMap(conferences, protectedConferenceId, onlyInactive = true, activeIds = activeConferences, eviction::addRemovedConferenceSession, eviction::addTrimmedConferenceEntries)) {
                    conferencesModified = true
                }

                // Pass 2: if still over budget, shed oldest non-protected maps regardless of active state.
                if (shedFromMap(groups, protectedGroupId, onlyInactive = false, activeIds = activeGroups, eviction::addRemovedGroupSession, eviction::addTrimmedGroupEntries)) {
                    groupsModified = true
                }
                if (shedFromMap(conferences, protectedConferenceId, onlyInactive = false, activeIds = activeConferences, eviction::addRemovedConferenceSession, eviction::addTrimmedConferenceEntries)) {
                    conferencesModified = true
                }

                // Pass 3: if even the single protected session exceeds the global cap, trim its oldest entries.
                if (total > effectiveMaxTotalGroupAndConferenceChatEntries && protectedGroupId != null) {
                    groups[protectedGroupId]?.let { list ->
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        val keep = (list.size - excess).coerceAtLeast(1)
                        val dropCount = list.size - keep
                        if (dropCount > 0) {
                            val shed = list.subList(0, dropCount)
                            val remaining = ArrayList<GroupChatEntry>(keep)
                            val _ = remaining.addAll(list.subList(dropCount, list.size))
                            groups[protectedGroupId] = remaining
                            total -= dropCount
                            eviction.addTrimmedGroupEntries(protectedGroupId, shed)
                            groupsModified = true
                        }
                    }
                }
                if (total > effectiveMaxTotalGroupAndConferenceChatEntries && protectedConferenceId != null) {
                    conferences[protectedConferenceId]?.let { list ->
                        val excess = total - effectiveMaxTotalGroupAndConferenceChatEntries
                        val keep = (list.size - excess).coerceAtLeast(1)
                        val dropCount = list.size - keep
                        if (dropCount > 0) {
                            val shed = list.subList(0, dropCount)
                            val remaining = ArrayList<ConferenceChatEntry>(keep)
                            val _ = remaining.addAll(list.subList(dropCount, list.size))
                            conferences[protectedConferenceId] = remaining
                            total -= dropCount
                            eviction.addTrimmedConferenceEntries(protectedConferenceId, shed)
                            conferencesModified = true
                        }
                    }
                }

                if (groupsModified) _groupChat.value = groups
                if (conferencesModified) _conferenceChat.value = conferences
                return if (groupsModified || conferencesModified) eviction else null
            }
        }
    }

    fun addChat(e: ChatEntry, trackUnread: Boolean = true) {
        val _ = appendChatEntry(trackUnread) { e }
    }

    /** Allocate the live ID and append the entry under the same budget lock. */
    fun appendLiveChat(trackUnread: Boolean = true, create: (Long) -> ChatEntry): Long = appendChatEntry(trackUnread) { create(session.nextId()) }.id

    private fun appendChatEntry(trackUnread: Boolean, create: () -> ChatEntry): ChatEntry = with(session) {
        val e = synchronized(chatBudgetLock) {
            val e = create()
            synchronized(unreadCursorLock) {
                if (!trackUnread && e.kind != ChatKind.IM) {
                    val _ = nonUnreadLocalIds.add(e.id)
                }
                var evictedSingle: ChatEntry? = null
                var evictedMany: List<ChatEntry>? = null
                _chat.update { cur ->
                    val dupIdx = if (!e.isHistorical && e.kind == ChatKind.IM) {
                        cur.indexOfFirst { existing ->
                            existing.isHistorical && ChatHistoryDeduplicator.isDuplicateIm(existing, e)
                        }
                    } else {
                        -1
                    }
                    val base = if (dupIdx >= 0) {
                        ArrayList<ChatEntry>(cur.size - 1).apply {
                            val _ = addAll(cur.subList(0, dupIdx))
                            val _ = addAll(cur.subList(dupIdx + 1, cur.size))
                        }
                    } else {
                        cur
                    }
                    val maxEntries = effectiveMaxChatEntries
                    if (base.size >= maxEntries) {
                        val dropCount = (base.size + 1) - maxEntries
                        if (dropCount == 1) {
                            evictedSingle = base[0]
                            evictedMany = null
                        } else {
                            evictedSingle = null
                            evictedMany = base.subList(0, dropCount)
                        }
                        val next = ArrayList<ChatEntry>(maxEntries)
                        val _ = next.addAll(base.subList(dropCount, base.size))
                        val _ = next.add(e)
                        next
                    } else {
                        evictedSingle = null
                        evictedMany = null
                        val next = ArrayList<ChatEntry>(base.size + 1)
                        val _ = next.addAll(base)
                        val _ = next.add(e)
                        next
                    }
                }

                val muted = _mutedIds.value
                val self = agentIdBacking
                val prevLocalCount = unreadLocalCount
                val appendedImSid = if (e.kind == ChatKind.IM) e.sessionId else null
                val prevAppendedImCount = if (appendedImSid != null) (unreadImCountsBacking[appendedImSid] ?: 0) else 0
                var otherImChanged = false

                if (isChatEntryUnread(e, self, muted)) {
                    if (e.kind == ChatKind.IM) {
                        if (appendedImSid != null) {
                            incrementUnreadMapCounter(unreadImCountsBacking, appendedImSid)
                        }
                    } else {
                        unreadLocalCount++
                    }
                }

                fun handleEvictedChatEntry(evicted: ChatEntry) {
                    if (isChatEntryUnread(evicted, self, muted)) {
                        if (evicted.kind == ChatKind.IM) {
                            val sid = evicted.sessionId
                            if (sid != null && decrementUnreadMapCounter(unreadImCountsBacking, sid) && sid != appendedImSid) {
                                otherImChanged = true
                            }
                        } else if (unreadLocalCount > 0) {
                            unreadLocalCount--
                        }
                    }
                    if (evicted.kind != ChatKind.IM) {
                        val _ = nonUnreadLocalIds.remove(evicted.id)
                    }
                }

                evictedSingle?.let(::handleEvictedChatEntry)
                evictedMany?.let { evictedList ->
                    for (evicted in evictedList) {
                        handleEvictedChatEntry(evicted)
                    }
                }

                val localChanged = unreadLocalCount != prevLocalCount
                val imChanged = otherImChanged ||
                    (appendedImSid != null && (unreadImCountsBacking[appendedImSid] ?: 0) != prevAppendedImCount)
                publishChatUnreadChanges(
                    localChanged = localChanged,
                    imChanged = imChanged,
                )
            }
            e
        }
        recentPeopleTracker.recordChatEntry(
            entry = e,
            selfId = agentIdBacking,
            knownNameLookup = { id -> names[id] },
        )?.let { _recentPeople.value = it }
        e
    }
}
