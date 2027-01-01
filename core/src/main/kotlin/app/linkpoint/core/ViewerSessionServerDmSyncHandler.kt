package app.linkpoint.core

import app.linkpoint.core.chat.ChatHistoryDeduplicator
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

/** Fetch offline IMs once per login via ReadOfflineMsgs; UDP fallback on any failure. */
internal suspend fun ViewerSession.fetchOfflineMsgs(caps: Map<String, String>) {
    if (!offlineMsgsFetched.compareAndSet(false, true)) return
    val url = caps["ReadOfflineMsgs"]
    if (url.isNullOrBlank()) {
        circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
        return
    }
    val resp = runCatching {
        http.get(url, headers = mapOf("Accept" to "application/llsd+xml"))
    }.getOrNull()
    if (resp == null || resp.status !in 200..299) {
        circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
        return
    }
    val msgs = runCatching { OfflineImParser.parseXml(resp.body) }.getOrDefault(emptyList())
    for (m in msgs) {
        val propFlag = if (
            m.dialog == ImDialog.MESSAGE_FROM_AGENT ||
            m.dialog == ImDialog.SESSION_INVITE ||
            m.dialog == ImDialog.SESSION_SEND ||
            m.dialog == ImDialog.MESSAGE_FROM_OBJECT
        ) {
            MuteFlags.TEXT_CHAT
        } else {
            0L
        }
        val exemptLinden = m.dialog != ImDialog.MESSAGE_FROM_OBJECT && MuteListCodec.isLinden(m.fromName)
        if (!seenOfflineImKeys.add(offlineImKey(m))) continue
        if (!exemptLinden && isMuted(m.fromAgentId, m.fromName, propFlag)) {
            if (m.dialog == ImDialog.INVENTORY_OFFERED || m.dialog == ImDialog.TASK_INVENTORY_OFFERED) {
                autoDeclineInventoryOffer(m)
            }
            continue
        }
        onInstantMessage(m)
    }
}

internal fun ViewerSession.requestOfflineMsgsUdpFallback() {
    if (!offlineMsgsFetched.compareAndSet(false, true)) return
    circuit?.send(Messages.retrieveInstantMessages(agentId, sessionId))
}

/**
 * Enables or disables Second Life 26.5 server-side one-to-one direct message history sync
 * independently of local `ChatLogStore` logging.
 */
internal fun ViewerSession.setServerDmSyncEnabledImpl(enabled: Boolean) {
    var shouldLaunchHydration = false
    synchronized(serverDmCacheLock) {
        val previous = _serverDmSyncEnabled.value
        _serverDmSyncEnabled.value = enabled
        if (!enabled) {
            serverDmFetched.set(false)
            cancelAndClearServerDmHistoryLocked()
            _chat.update { current ->
                current.filterNot { it.isHistorical && it.serverMessageId != null }
            }
        } else if (!previous && _state.value == ConnectionState.CONNECTED) {
            shouldLaunchHydration = true
        }
    }
    if (shouldLaunchHydration) {
        val caps = gridCapabilityProfile.value.capabilities
        if (caps.isNotEmpty()) {
            launchServerDmHistoryHydration(caps)
        }
    }
}

internal fun ViewerSession.configureConnectedForServerDmTest(
    agentId: UUID,
    mutedIds: Set<UUID> = emptySet(),
    capabilities: Map<String, String> = emptyMap(),
) {
    agentIdBacking = agentId
    _state.value = ConnectionState.CONNECTED
    _mutedIds.value = mutedIds
    if (capabilities.isNotEmpty()) {
        _capabilities.value = capabilities
        _gridCapabilityProfile.value = _gridCapabilityProfile.value.copy(capabilities = capabilities)
    }
}

private fun ViewerSession.resolveKnownResidentName(residentId: UUID): String? = names[residentId]?.takeIf { it.isNotBlank() }
    ?: _friends.value.firstOrNull { it.id == residentId }?.name?.takeIf { it.isNotBlank() }

private fun ViewerSession.canReceiveServerDmFrom(
    residentId: UUID,
    residentName: String? = null,
): Boolean {
    if (!residentName.isNullOrBlank() && RlvaImGate.canReceiveIm(rlva, residentId, residentName)) {
        return true
    }
    val knownName = resolveKnownResidentName(residentId)
    return RlvaImGate.canReceiveIm(rlva, residentId, knownName ?: residentName)
}

internal fun ViewerSession.onRlvaRestrictionsChangedForServerDm() {
    if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED) return
    val caps = gridCapabilityProfile.value.capabilities
    val hasHistoryCap = !caps[Caps.CAP_PERSISTENT_CHAT_HISTORY].isNullOrBlank()
    val hasConversationsCap = !caps[Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS].isNullOrBlank()

    var shouldRelaunchInitialHydration = false
    val peersToResync = ArrayList<UUID>()

    synchronized(serverDmCacheLock) {
        if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED) return
        if (serverDmRlvaSkippedPeers.isEmpty() && !serverDmInitialPrefetchHadRlvaSkips.get()) {
            return
        }

        val newlyAllowedPeers = serverDmRlvaSkippedPeers.filter { peerId ->
            !isMuted(peerId, "", MuteFlags.TEXT_CHAT) && canReceiveServerDmFrom(peerId)
        }
        for (peerId in newlyAllowedPeers) {
            val _ = serverDmRlvaSkippedPeers.remove(peerId)
            val _ = serverDmTerminalPeers.remove(peerId)
            val _ = serverDmCursors.remove(peerId)
            val _ = peersToResync.add(peerId)
        }

        if (serverDmInitialPrefetchHadRlvaSkips.get() && (newlyAllowedPeers.isNotEmpty() || rlva.canReceiveIm(null))) {
            if (hasConversationsCap && hasHistoryCap) {
                serverDmInitialPrefetchHadRlvaSkips.set(false)
                serverDmFetched.set(false)
                shouldRelaunchInitialHydration = true
            }
        }
    }

    if (shouldRelaunchInitialHydration) {
        launchServerDmHistoryHydration(caps)
    } else if (hasHistoryCap && peersToResync.isNotEmpty()) {
        for (peerId in peersToResync) {
            requestServerDmPage(residentId = peerId, beforeMsgId = null)
        }
    }
}

internal fun ViewerSession.launchServerDmHistoryHydration(caps: Map<String, String>) {
    if (!_serverDmSyncEnabled.value) return
    val conversationsUrl = caps[Caps.CAP_PERSISTENT_CHAT_CONVERSATIONS]?.takeIf { it.isNotBlank() } ?: return
    val historyUrl = caps[Caps.CAP_PERSISTENT_CHAT_HISTORY]?.takeIf { it.isNotBlank() } ?: return
    if (!serverDmFetched.compareAndSet(false, true)) return
    val me = agentIdBacking ?: return
    if (me == Messages.NULL_UUID) return

    val job = scope.launch(Dispatchers.IO) {
        fetchInitialServerDmHistory(
            conversationsUrl = conversationsUrl,
            historyUrl = historyUrl,
            me = me,
        )
    }
    synchronized(serverDmJobLock) {
        serverDmHistoryJob?.cancel()
        serverDmHistoryJob = job
    }
}

internal suspend fun ViewerSession.fetchInitialServerDmHistory(
    conversationsUrl: String,
    historyUrl: String,
    me: UUID,
) {
    val summaries = ServerDmHistoryClient.fetchConversationSummaries(
        http = http,
        conversationsUrl = conversationsUrl,
        agentId = me,
        endpointPolicy = endpointPolicy,
        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
    ) ?: return
    if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) return

    val defaults = tierDefaults
    val maxInitialThreads = defaults.serverDmInitialPrefetchThreads.coerceAtLeast(1)
    val pageLimit = defaults.serverDmPageLimit.coerceIn(1, ServerDmHistoryClient.DEFAULT_PAGE_LIMIT)

    val rlvaSkippedInPrefetch = ArrayList<UUID>()
    val ordered = summaries
        .asSequence()
        .filterNot { isMuted(it.residentId, "", MuteFlags.TEXT_CHAT) }
        .filter { summary ->
            val allowed = canReceiveServerDmFrom(summary.residentId)
            if (!allowed) {
                val _ = rlvaSkippedInPrefetch.add(summary.residentId)
            }
            allowed
        }
        .sortedByDescending { it.lastMsgKey }
        .take(maxInitialThreads)
        .toList()
    if (rlvaSkippedInPrefetch.isNotEmpty()) {
        synchronized(serverDmCacheLock) {
            for (peerId in rlvaSkippedInPrefetch) {
                val _ = serverDmRlvaSkippedPeers.add(peerId)
                val _ = serverDmTerminalPeers.remove(peerId)
            }
            serverDmInitialPrefetchHadRlvaSkips.set(true)
        }
    }
    if (ordered.isEmpty()) return

    val semaphore = Semaphore(SERVER_DM_FETCH_CONCURRENCY)
    val fetchedPages = coroutineScope {
        ordered.map { summary ->
            async {
                semaphore.withPermit {
                    if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) {
                        return@withPermit null
                    }
                    try {
                        ServerDmHistoryClient.fetchHistoryPage(
                            http = http,
                            historyUrl = historyUrl,
                            agentId = me,
                            residentId = summary.residentId,
                            beforeMsgId = null,
                            limit = pageLimit,
                            endpointPolicy = endpointPolicy,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }
    if (!_serverDmSyncEnabled.value || _state.value != ConnectionState.CONNECTED || agentIdBacking != me) return
    if (fetchedPages.isNotEmpty()) {
        // Apply oldest-to-newest so the most recent conversation lands at the MRU end.
        applyServerDmHistoryPages(me, fetchedPages.asReversed())
    }
}

/**
 * Ensures at least the initial server DM history page has been fetched for [residentId] when
 * the resident opens a direct message thread.
 */
internal fun ViewerSession.ensureServerDmThreadLoadedImpl(residentId: UUID) {
    if (!_serverDmSyncEnabled.value) return
    if (_state.value != ConnectionState.CONNECTED) return
    val alreadyLoaded = synchronized(serverDmCacheLock) {
        val existing = serverDmHistoryBacking.remove(residentId)
        if (existing != null) {
            serverDmHistoryBacking[residentId] = existing
            true
        } else {
            residentId in serverDmTerminalPeers
        }
    }
    if (alreadyLoaded) return
    requestServerDmPage(residentId = residentId, beforeMsgId = null)
}

/**
 * Fetches the next older page of server DM history for [residentId] using the stored cursor.
 * No-ops cleanly if server sync is disabled, capability is unavailable, or history is exhausted.
 */
internal fun ViewerSession.requestOlderServerDmPageImpl(residentId: UUID) {
    if (!_serverDmSyncEnabled.value) return
    if (_state.value != ConnectionState.CONNECTED) return
    val cursor = synchronized(serverDmCacheLock) {
        if (residentId in serverDmTerminalPeers) return
        val existing = serverDmHistoryBacking.remove(residentId)
        if (existing != null) {
            serverDmHistoryBacking[residentId] = existing
        }
        serverDmCursors[residentId]
    }
    requestServerDmPage(residentId = residentId, beforeMsgId = cursor)
}

private fun ViewerSession.requestServerDmPage(residentId: UUID, beforeMsgId: String?) {
    val me = agentId
    if (me == Messages.NULL_UUID || residentId == Messages.NULL_UUID || residentId == me) return
    if (isMuted(residentId, "", MuteFlags.TEXT_CHAT)) return
    if (!canReceiveServerDmFrom(residentId)) {
        synchronized(serverDmCacheLock) {
            val _ = serverDmRlvaSkippedPeers.add(residentId)
            val _ = serverDmTerminalPeers.remove(residentId)
        }
        return
    }
    val historyUrl = gridCapabilityProfile.value.capability(Caps.CAP_PERSISTENT_CHAT_HISTORY) ?: return
    if (serverDmPageJobs[residentId]?.isActive == true) return

    val pageLimit = tierDefaults.serverDmPageLimit.coerceIn(1, ServerDmHistoryClient.DEFAULT_PAGE_LIMIT)
    _serverDmLoadingPeers.update { it + residentId }
    val job = scope.launch(Dispatchers.IO) {
        try {
            val page = ServerDmHistoryClient.fetchHistoryPage(
                http = http,
                historyUrl = historyUrl,
                agentId = me,
                residentId = residentId,
                beforeMsgId = beforeMsgId,
                limit = pageLimit,
                endpointPolicy = endpointPolicy,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (page != null && _serverDmSyncEnabled.value && _state.value == ConnectionState.CONNECTED && agentId == me) {
                applyServerDmHistoryPage(me, page)
            }
        } finally {
            _serverDmLoadingPeers.update { it - residentId }
            val _ = serverDmPageJobs.remove(residentId)
        }
    }
    serverDmPageJobs[residentId] = job
}

private fun ViewerSession.activeInFlightServerDmPeers(): Set<UUID> {
    if (serverDmPageJobs.isEmpty()) return emptySet()
    val active = HashSet<UUID>()
    for ((peerId, job) in serverDmPageJobs) {
        if (job.isActive) {
            val _ = active.add(peerId)
        }
    }
    return active
}

private fun ViewerSession.enforceServerDmHistoryCapsLocked(
    maxPeers: Int,
    maxMessagesPerPeer: Int,
    maxTotalMessages: Int,
    protectedPeers: Set<UUID>,
    evictedPeersOut: MutableSet<UUID>,
): Boolean {
    var modified = false

    // 1. Enforce per-peer message cap (keep newest messages).
    val iterator = serverDmHistoryBacking.entries.iterator()
    while (iterator.hasNext()) {
        val entry = iterator.next()
        val msgs = entry.value
        if (msgs.size > maxMessagesPerPeer) {
            val _ = entry.setValue(msgs.takeLast(maxMessagesPerPeer))
            modified = true
        }
    }

    // 2. Enforce peer count LRU cap (prefer evicting non-in-flight peers first).
    while (serverDmHistoryBacking.size > maxPeers) {
        val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers }
            ?: serverDmHistoryBacking.keys.firstOrNull()
            ?: break
        val _ = serverDmHistoryBacking.remove(victim)
        val _ = evictedPeersOut.add(victim)
        modified = true
    }

    // 3. Enforce total message cap across all retained peers.
    var totalMessages = serverDmHistoryBacking.values.sumOf { it.size }
    while (totalMessages > maxTotalMessages && serverDmHistoryBacking.isNotEmpty()) {
        val nonEmptyCount = serverDmHistoryBacking.values.count { it.isNotEmpty() }
        if (nonEmptyCount <= 1) {
            val onlyPeer = serverDmHistoryBacking.entries.firstOrNull { it.value.isNotEmpty() } ?: break
            val trimmed = onlyPeer.value.takeLast(maxTotalMessages)
            totalMessages -= (onlyPeer.value.size - trimmed.size)
            val _ = onlyPeer.setValue(trimmed)
            modified = true
            break
        }
        val victim = serverDmHistoryBacking.entries
            .firstOrNull { (peerId, msgs) -> msgs.isNotEmpty() && peerId !in protectedPeers }
            ?.key
            ?: serverDmHistoryBacking.entries.firstOrNull { (_, msgs) -> msgs.isNotEmpty() }?.key
            ?: break
        val removed = serverDmHistoryBacking.remove(victim) ?: break
        totalMessages -= removed.size
        val _ = evictedPeersOut.add(victim)
        modified = true
    }

    return modified
}

private fun ViewerSession.removeEvictedServerDmCompanionMetadataLocked(evictedPeers: Set<UUID>) {
    if (evictedPeers.isEmpty()) return
    for (peerId in evictedPeers) {
        val _ = serverDmCursors.remove(peerId)
        val _ = serverDmTerminalPeers.remove(peerId)
    }
}

internal fun ViewerSession.trimServerDmHistoryToCaps(defaults: DeviceTierDefaults) {
    val maxPeers = defaults.serverDmMaxRetainedPeers.coerceAtLeast(1)
    val maxMessagesPerPeer = defaults.serverDmMaxMessagesPerPeer.coerceAtLeast(1)
    val maxTotalMessages = defaults.serverDmMaxTotalMessages.coerceAtLeast(1)
    val protectedPeers = activeInFlightServerDmPeers()
    synchronized(serverDmCacheLock) {
        if (serverDmHistoryBacking.isEmpty()) return
        val evictedPeers = HashSet<UUID>()
        val changed = enforceServerDmHistoryCapsLocked(
            maxPeers = maxPeers,
            maxMessagesPerPeer = maxMessagesPerPeer,
            maxTotalMessages = maxTotalMessages,
            protectedPeers = protectedPeers,
            evictedPeersOut = evictedPeers,
        )
        if (evictedPeers.isNotEmpty()) {
            removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
            _serverDmHasMore.update { it - evictedPeers }
        }
        if (changed) {
            _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
        }
    }
}

internal fun ViewerSession.trimServerDmCaches(tier: MemoryTrimTier) {
    val protectedPeers = activeInFlightServerDmPeers()
    synchronized(serverDmCacheLock) {
        when (tier) {
            MemoryTrimTier.MODERATE -> {
                if (serverDmHistoryBacking.isEmpty()) return
                val targetPeers = (serverDmHistoryBacking.size / 2).coerceAtLeast(1)
                val evictedPeers = HashSet<UUID>()
                while (serverDmHistoryBacking.size > targetPeers) {
                    val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers } ?: break
                    val _ = serverDmHistoryBacking.remove(victim)
                    val _ = evictedPeers.add(victim)
                }
                if (evictedPeers.isNotEmpty()) {
                    removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                    _serverDmHasMore.update { it - evictedPeers }
                    _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
                }
            }

            MemoryTrimTier.NORMAL -> {
                if (serverDmHistoryBacking.isEmpty()) return
                val targetPeers = SERVER_DM_NORMAL_TRIM_PEER_FLOOR
                val evictedPeers = HashSet<UUID>()
                while (serverDmHistoryBacking.size > targetPeers) {
                    val victim = serverDmHistoryBacking.keys.firstOrNull { it !in protectedPeers } ?: break
                    val _ = serverDmHistoryBacking.remove(victim)
                    val _ = evictedPeers.add(victim)
                }
                if (evictedPeers.isNotEmpty()) {
                    removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
                    _serverDmHasMore.update { it - evictedPeers }
                    _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)
                }
            }

            MemoryTrimTier.AGGRESSIVE -> {
                val hadAny = serverDmHistoryBacking.isNotEmpty() ||
                    serverDmCursors.isNotEmpty() ||
                    serverDmTerminalPeers.isNotEmpty() ||
                    _serverDmHasMore.value.isNotEmpty()
                if (!hadAny) return
                serverDmHistoryBacking.clear()
                serverDmCursors.clear()
                serverDmTerminalPeers.clear()
                _serverDmHistory.value = emptyMap()
                _serverDmHasMore.value = emptyMap()
            }
        }
    }
}

internal fun ViewerSession.applyServerDmHistoryPages(me: UUID, pages: List<ServerDmHistoryPage>) {
    if (pages.isEmpty() || !_serverDmSyncEnabled.value) return

    val filteredPages = ArrayList<Pair<ServerDmHistoryPage, List<ServerDmMessage>>>(pages.size)
    val rlvaFilteredPeers = HashSet<UUID>()
    for (page in pages) {
        val peerRows = ArrayList<ServerDmMessage>(page.messages.size)
        var droppedIncomingByRlva = false
        for (row in page.messages) {
            if (row.fromId == me) {
                val _ = peerRows.add(row)
            } else if (!isMuted(row.fromId, row.fromName, MuteFlags.TEXT_CHAT)) {
                if (canReceiveServerDmFrom(row.fromId, row.fromName)) {
                    val _ = peerRows.add(row)
                } else {
                    droppedIncomingByRlva = true
                }
            }
        }
        if (droppedIncomingByRlva) {
            val _ = rlvaFilteredPeers.add(page.residentId)
        }
        val _ = filteredPages.add(page to peerRows)
    }
    val defaults = tierDefaults
    val maxPeers = defaults.serverDmMaxRetainedPeers.coerceAtLeast(1)
    val maxMessagesPerPeer = defaults.serverDmMaxMessagesPerPeer.coerceAtLeast(1)
    val maxTotalMessages = defaults.serverDmMaxTotalMessages.coerceAtLeast(1)
    val protectedPeers = activeInFlightServerDmPeers()
    val friendsSnapshot = _friends.value

    synchronized(serverDmCacheLock) {
        if (!_serverDmSyncEnabled.value) return
        val hasMoreUpdates = LinkedHashMap<UUID, Boolean>(filteredPages.size)
        val batchMerged = LinkedHashMap<UUID, List<ServerDmMessage>>(filteredPages.size)
        for ((page, filteredRows) in filteredPages) {
            val peerId = page.residentId
            val rlvaFiltered = peerId in rlvaFilteredPeers
            if (rlvaFiltered) {
                val _ = serverDmRlvaSkippedPeers.add(peerId)
                val _ = serverDmTerminalPeers.remove(peerId)
                if (page.terminal || page.nextCursor == null) {
                    val _ = serverDmCursors.remove(peerId)
                    hasMoreUpdates[peerId] = false
                } else {
                    serverDmCursors[peerId] = page.nextCursor
                    hasMoreUpdates[peerId] = true
                }
                if (filteredRows.isEmpty() && peerId !in serverDmHistoryBacking) {
                    continue
                }
            } else if (page.terminal || page.nextCursor == null) {
                val _ = serverDmCursors.remove(peerId)
                val _ = serverDmTerminalPeers.add(peerId)
                hasMoreUpdates[peerId] = false
            } else {
                serverDmCursors[peerId] = page.nextCursor
                val _ = serverDmTerminalPeers.remove(peerId)
                hasMoreUpdates[peerId] = true
            }
            val existing = serverDmHistoryBacking.remove(peerId).orEmpty()
            val byMsgId = LinkedHashMap<String, ServerDmMessage>(existing.size + filteredRows.size)
            for (m in existing) byMsgId[m.msgId] = m
            for (m in filteredRows) byMsgId[m.msgId] = m
            val sorted = byMsgId.values.sortedWith(compareBy<ServerDmMessage> { it.timestampMs }.thenBy { it.key })
            val peerMerged = if (sorted.size > maxMessagesPerPeer) sorted.takeLast(maxMessagesPerPeer) else sorted
            serverDmHistoryBacking[peerId] = peerMerged
            batchMerged[peerId] = peerMerged
        }

        val evictedPeers = HashSet<UUID>()
        val _ = enforceServerDmHistoryCapsLocked(
            maxPeers = maxPeers,
            maxMessagesPerPeer = maxMessagesPerPeer,
            maxTotalMessages = maxTotalMessages,
            protectedPeers = protectedPeers,
            evictedPeersOut = evictedPeers,
        )
        if (evictedPeers.isNotEmpty()) {
            removeEvictedServerDmCompanionMetadataLocked(evictedPeers)
            for (evicted in evictedPeers) {
                val _ = hasMoreUpdates.remove(evicted)
                val _ = batchMerged.remove(evicted)
            }
        }
        for ((peerId, retained) in serverDmHistoryBacking) {
            if (peerId in batchMerged) {
                batchMerged[peerId] = retained
            }
        }
        _serverDmHasMore.update { current ->
            val base = if (evictedPeers.isEmpty()) current else current - evictedPeers
            base + hasMoreUpdates
        }
        _serverDmHistory.value = LinkedHashMap(serverDmHistoryBacking)

        // Incrementally merge only the affected peer(s)' incoming page rows into `_chat` so
        // unrelated IM sessions and local chat never enter pairwise deduplication scans, and
        // empty/terminal pages do not emit redundant `_chat` updates. Held inside
        // `serverDmCacheLock` so `setServerDmSyncEnabled(false)` cannot observe an empty
        // pre-commit `_chat` and allow a stale CAS commit after disable returns.
        val incomingBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>(filteredPages.size)
        for ((page, filteredRows) in filteredPages) {
            if (filteredRows.isEmpty()) continue
            val peerId = page.residentId
            val imSession = Messages.imSessionId(me, peerId)
            if (imSession == Messages.NULL_UUID) continue
            val peerMerged = batchMerged[peerId].orEmpty()
            val peerName = names[peerId]?.takeIf { it.isNotBlank() }
                ?: friendsSnapshot.firstOrNull { it.id == peerId }?.name?.takeIf { it.isNotBlank() }
                ?: peerMerged.lastOrNull { it.fromId != me }?.fromName?.takeIf { it.isNotBlank() }
                ?: filteredRows.lastOrNull { it.fromId != me }?.fromName?.takeIf { it.isNotBlank() }
            val sessionEntries = incomingBySession.getOrPut(imSession) { ArrayList(filteredRows.size) }
            for (msg in filteredRows) {
                val outgoing = msg.fromId == me
                val _ = sessionEntries.add(
                    ChatEntry(
                        id = serverDmDeterministicId(msg.msgId),
                        kind = ChatKind.IM,
                        fromId = peerId,
                        fromName = msg.fromName.ifBlank { peerName ?: "Resident" },
                        text = msg.message,
                        chatType = 1,
                        sessionId = imSession,
                        outgoing = outgoing,
                        timestampMs = msg.timestampMs,
                        peerName = peerName,
                        isHistorical = true,
                        serverMessageId = msg.msgId,
                    ),
                )
            }
        }
        if (incomingBySession.isNotEmpty()) {
            _chat.update { current ->
                val affectedHistoricalBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>(incomingBySession.size)
                val otherHistorical = ArrayList<ChatEntry>(current.size)
                val live = ArrayList<ChatEntry>()
                val affectedLiveBySession = LinkedHashMap<UUID, MutableList<ChatEntry>>()
                for (entry in current) {
                    val sid = entry.sessionId
                    if (entry.isHistorical) {
                        if (entry.kind == ChatKind.IM && sid != null && sid in incomingBySession) {
                            val _ = affectedHistoricalBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        } else {
                            val _ = otherHistorical.add(entry)
                        }
                    } else {
                        val _ = live.add(entry)
                        if (entry.kind == ChatKind.IM && sid != null && sid in incomingBySession) {
                            val _ = affectedLiveBySession.getOrPut(sid) { ArrayList() }.add(entry)
                        }
                    }
                }
                val allHistorical = ArrayList<ChatEntry>(current.size + incomingBySession.values.sumOf { it.size })
                val _ = allHistorical.addAll(otherHistorical)
                for ((imSession, incomingEntries) in incomingBySession) {
                    val mergedPeerHistorical = ChatHistoryDeduplicator.mergeImSources(
                        primary = incomingEntries,
                        secondary = affectedHistoricalBySession[imSession].orEmpty(),
                    )
                    val dedupedPeerHistorical = ChatHistoryDeduplicator.filterHistoricalDuplicatesAgainstLive(
                        historical = mergedPeerHistorical,
                        live = affectedLiveBySession[imSession].orEmpty(),
                    )
                    val _ = allHistorical.addAll(dedupedPeerHistorical)
                }
                allHistorical.sortWith(compareBy<ChatEntry> { it.timestampMs }.thenBy { it.id })
                (allHistorical + live).takeLast(effectiveMaxChatEntries)
            }
        }
    }
}

private fun ViewerSession.serverDmDeterministicId(msgId: String): Long {
    var hash = -3750763034362895579L
    val key = "server_dm|$msgId"
    for (ch in key) {
        hash = hash xor ch.code.toLong()
        hash *= 1099511628211L
    }
    val positive = (hash and Long.MAX_VALUE).let { if (it == 0L) 1L else it }
    return -positive
}

internal fun ViewerSession.cancelAndClearServerDmHistory() {
    synchronized(serverDmCacheLock) {
        cancelAndClearServerDmHistoryLocked()
    }
}

/** Caller must hold [serverDmCacheLock]. */
internal fun ViewerSession.cancelAndClearServerDmHistoryLocked() {
    synchronized(serverDmJobLock) {
        serverDmHistoryJob?.cancel()
        serverDmHistoryJob = null
    }
    serverDmPageJobs.values.forEach { it.cancel() }
    serverDmPageJobs.clear()
    serverDmHistoryBacking.clear()
    serverDmCursors.clear()
    serverDmTerminalPeers.clear()
    serverDmRlvaSkippedPeers.clear()
    serverDmInitialPrefetchHadRlvaSkips.set(false)
    _serverDmHistory.value = emptyMap()
    _serverDmHasMore.value = emptyMap()
    _serverDmLoadingPeers.value = emptySet()
}

internal fun ViewerSession.sendFriendRequestImpl(toId: UUID, message: String = "Would you like to be my friend?") {
    requireConnected()
    require(toId != agentId) { "You cannot befriend yourself" }
    // The transaction id of a friendship offer is carried in the IM session id field.
    circuit!!.send(Messages.instantMessage(agentId, sessionId, login!!.fullName, toId, message.trim(), dialog = 38, sessionIdForIm = UUID.randomUUID()))
    _outgoingFriendRequests.update { it + toId }
    system(SystemChatReason.FriendRequestSent)
}

internal fun ViewerSession.offerCallingCardImpl(toId: UUID, transactionId: UUID = UUID.randomUUID()) {
    requireConnected()
    require(toId != agentId) { "You cannot offer a calling card to yourself" }
    require(toId != Messages.NULL_UUID) { "Invalid calling card recipient" }
    circuit!!.send(Messages.offerCallingCard(agentId, sessionId, toId, transactionId))
    system(SystemChatReason.CallingCardOffered)
}

/** Offer [toId] a teleport to where we are. */
internal fun ViewerSession.offerTeleportImpl(toId: UUID, message: String = "Join me") {
    val _ = offerTeleportResultImpl(toId, message)
}

/**
 * Offer [toId] a teleport to where we are and return a typed [SessionActionResult] distinguishing
 * dispatched `StartLure` packets from RLVa `@showloc`, `@startim`, or `@sendim` blocks.
 */
internal fun ViewerSession.offerTeleportResultImpl(
    toId: UUID,
    message: String = "Join me",
    peerName: String? = null,
): SessionActionResult {
    requireConnected()
    require(toId != agentId) { "You cannot offer a teleport to yourself" }
    val resolvedPeer = peerName?.takeIf { it.isNotBlank() }
        ?: names[toId]?.takeIf { it.isNotBlank() }
        ?: _friends.value.firstOrNull { it.id == toId }?.name?.takeIf { it.isNotBlank() }
    val isLinden = !resolvedPeer.isNullOrBlank() && MuteListCodec.isLinden(resolvedPeer)
    if (!isLinden && !rlva.canShowLocation()) {
        val reason = "Teleport lures are restricted by RLVa"
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                reason,
                typedReason = SessionNoticeReason.RlvaTeleportLureRestricted,
            ),
        )
        return SessionActionResult.BlockedByRlva(
            reason = reason,
            typedReason = SessionNoticeReason.RlvaTeleportLureRestricted,
        )
    }
    if (!RlvaImGate.checkStartImOrNotice(this, toId, resolvedPeer)) {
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
    circuit!!.send(Messages.startLure(agentId, sessionId, toId, message.trim()))
    system(SystemChatReason.TeleportOfferSent)
    return SessionActionResult.Executed
}

/** Ask [toId] to offer us a teleport (`IM_TELEPORT_REQUEST`, dialog = 26). */
internal fun ViewerSession.requestTeleportImpl(toId: UUID, message: String = "Could you send me a teleport?") {
    val _ = requestTeleportResultImpl(toId, message)
}

/**
 * Ask [toId] to offer us a teleport (`IM_TELEPORT_REQUEST`, dialog = 26) and return a typed
 * [SessionActionResult] distinguishing dispatched packets from RLVa `@startim` or `@sendim` blocks.
 */
internal fun ViewerSession.requestTeleportResultImpl(
    toId: UUID,
    message: String = "Could you send me a teleport?",
    peerName: String? = null,
): SessionActionResult {
    requireConnected()
    require(toId != agentId) { "You cannot request a teleport from yourself" }
    val resolvedPeer = peerName?.takeIf { it.isNotBlank() }
        ?: names[toId]?.takeIf { it.isNotBlank() }
        ?: _friends.value.firstOrNull { it.id == toId }?.name?.takeIf { it.isNotBlank() }
    if (!RlvaImGate.checkStartImOrNotice(this, toId, resolvedPeer)) {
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
    circuit!!.send(
        Messages.instantMessage(
            agentId = agentId,
            sessionId = sessionId,
            fromName = login!!.fullName,
            toId = toId,
            text = message.trim(),
            dialog = ImDialog.TELEPORT_REQUEST,
            sessionIdForIm = UUID.randomUUID(),
        ),
    )
    system(SystemChatReason.TeleportRequestSent)
    return SessionActionResult.Executed
}

/** Terminate friendship with [friendId] (`TerminateFriendship`, Low 300). */
internal fun ViewerSession.removeFriendImpl(friendId: UUID) {
    requireConnected()
    val friendName = names[friendId] ?: _friends.value.firstOrNull { it.id == friendId }?.name ?: "friend"
    circuit!!.send(Messages.terminateFriendship(agentId, sessionId, friendId))
    pruneFriendLocations(listOf(friendId))
    _trackedFriendLocation.update { tracked -> if (tracked?.friendId == friendId) null else tracked }
    _friends.update { list -> list.filterNot { it.id == friendId } }
    system(SystemChatReason.RemovedFriend(friendName))
}

/** Update granted online/map/modify rights for [friendId] (`GrantUserRights`, Low 320). */
internal fun ViewerSession.grantFriendRightsImpl(friendId: UUID, rightsMask: Int) {
    requireConnected()
    val clamped = rightsMask and (FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY)
    circuit!!.send(Messages.grantUserRights(agentId, sessionId, friendId, clamped))
    _friends.update { list ->
        list.map { f -> if (f.id == friendId) f.copy(rightsGiven = clamped) else f }
    }
}

/**
 * Query a friend's live global map position via `FindAgent` (Low 256).
 * Updates [trackedFriendLocation] immediately to [TrackedFriendLocation.Status.SEARCHING],
 * then transitions to [TrackedFriendLocation.Status.LOCATED] or [TrackedFriendLocation.Status.UNAVAILABLE]
 * when the simulator replies.
 */
internal fun ViewerSession.findFriendOnMapImpl(friendId: UUID) {
    requireConnected()
    val friendName = names[friendId] ?: _friends.value.firstOrNull { it.id == friendId }?.name
    _trackedFriendLocation.value = TrackedFriendLocation(
        friendId = friendId,
        friendName = friendName,
        status = TrackedFriendLocation.Status.SEARCHING,
        updatedAtMs = System.currentTimeMillis(),
    )
    circuit!!.send(Messages.findAgent(agentId, friendId))
}
