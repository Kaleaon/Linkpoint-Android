package app.linkpoint.viewer

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.OfflineOutboxStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Immutable persistence identity bound to a single connected viewer session epoch.
 *
 * Background persistence collectors capture this snapshot before iterating entries and verify that
 * the session is still connected and that [epoch] still matches the active tracker before writing
 * to per-account storage, preventing delayed IO work from bleeding across grids after disconnect
 * or account switching.
 */
data class SessionPersistenceScope(
    val epoch: Long,
    val gridKey: String,
    val residentName: String,
    val accountKey: String,
    val legacyAccountKey: String,
    val selfId: UUID?,
)

/**
 * Thread-safe tracker managing the active [SessionPersistenceScope] and monotonic session epochs.
 */
internal class SessionPersistenceScopeTracker {
    private val epochCounter = AtomicLong(0L)
    private val _scopeFlow = MutableStateFlow<SessionPersistenceScope?>(null)

    /** Reactive stream of the currently active [SessionPersistenceScope], or `null` when invalidated. */
    val scopeFlow: StateFlow<SessionPersistenceScope?> = _scopeFlow.asStateFlow()

    /** Starts a new session epoch and publishes an immutable [SessionPersistenceScope]. */
    fun beginSession(
        gridKey: String,
        residentName: String,
        accountKey: String,
        legacyAccountKey: String,
        selfId: UUID?,
    ): SessionPersistenceScope {
        val next = SessionPersistenceScope(
            epoch = epochCounter.incrementAndGet(),
            gridKey = gridKey,
            residentName = residentName,
            accountKey = accountKey,
            legacyAccountKey = legacyAccountKey,
            selfId = selfId,
        )
        _scopeFlow.value = next
        return next
    }

    /**
     * Refines the active connected scope with resolved session metadata (`selfId` / `residentName`)
     * while preserving its epoch when the grid matches, or starts a new epoch if no scope is
     * currently active.
     */
    fun refineOrBeginConnected(
        gridKey: String,
        residentName: String,
        accountKey: String,
        legacyAccountKey: String,
        selfId: UUID?,
    ): SessionPersistenceScope {
        while (true) {
            val current = _scopeFlow.value
            if (current == null || current.gridKey != gridKey) {
                return beginSession(
                    gridKey = gridKey,
                    residentName = residentName,
                    accountKey = accountKey,
                    legacyAccountKey = legacyAccountKey,
                    selfId = selfId,
                )
            }
            val refined = current.copy(
                residentName = residentName,
                accountKey = accountKey,
                legacyAccountKey = legacyAccountKey,
                selfId = selfId ?: current.selfId,
            )
            if (refined == current) return current
            if (_scopeFlow.compareAndSet(current, refined)) {
                return refined
            }
        }
    }

    /** Invalidates the active session scope so all prior-epoch collectors drop subsequent writes. */
    fun invalidate() {
        _scopeFlow.value = null
    }

    /** Atomically captures and invalidates the active session scope, returning the prior scope or `null`. */
    fun captureAndInvalidate(): SessionPersistenceScope? = _scopeFlow.getAndUpdate { null }

    /** Returns the currently active [SessionPersistenceScope], or `null` when invalidated. */
    fun currentOrNull(): SessionPersistenceScope? = _scopeFlow.value

    /** Returns `true` iff [captured] still matches the currently active session epoch. */
    fun isActive(captured: SessionPersistenceScope): Boolean {
        val current = _scopeFlow.value ?: return false
        return current.epoch == captured.epoch
    }
}

internal fun ViewerHost.beginSessionPersistenceScope(
    gridKey: String,
    residentName: String,
    selfId: UUID?,
): SessionPersistenceScope {
    val cleanGrid = gridKey.trim().ifEmpty { Grid.AGNI.key }
    val cleanName = residentName.trim().ifEmpty { "resident" }
    return sessionPersistenceScopeTracker.beginSession(
        gridKey = cleanGrid,
        residentName = cleanName,
        accountKey = prefs.canonicalAccountScope(cleanGrid, cleanName),
        legacyAccountKey = "${cleanGrid}_$cleanName",
        selfId = selfId,
    )
}

internal fun ViewerHost.ensureConnectedPersistenceScope(selfId: UUID?): SessionPersistenceScope {
    val (grid, name) = activeGridAndResident()
    return sessionPersistenceScopeTracker.refineOrBeginConnected(
        gridKey = grid,
        residentName = name,
        accountKey = prefs.canonicalAccountScope(grid, name),
        legacyAccountKey = "${grid}_$name",
        selfId = selfId,
    )
}

internal fun ViewerHost.invalidateSessionPersistenceScope() {
    sessionPersistenceScopeTracker.invalidate()
}

internal fun ViewerHost.captureAndInvalidateSessionPersistenceScope(): SessionPersistenceScope? = sessionPersistenceScopeTracker.captureAndInvalidate()

/**
 * Connected-only persistence scope resolver for async session collectors.
 * Returns `null` whenever disconnected, tearing down, or invalidated instead of falling back
 * to [Prefs.gridKey].
 */
internal fun ViewerHost.connectedPersistenceScope(): SessionPersistenceScope? {
    if (session.state.value == ConnectionState.DISCONNECTED || session.isTearingDown) {
        return null
    }
    return sessionPersistenceScopeTracker.currentOrNull()
}

internal fun ViewerHost.isPersistenceScopeActive(captured: SessionPersistenceScope): Boolean {
    if (session.state.value == ConnectionState.DISCONNECTED || session.isTearingDown) {
        return false
    }
    return sessionPersistenceScopeTracker.isActive(captured)
}

/**
 * Processes a batch of `session.chat` entries bound to a connected [SessionPersistenceScope].
 *
 * When chat logging is disabled or no connected scope is active, advances and returns the local
 * watermark past retained live entries so stale messages are never replayed into a subsequent grid.
 */
internal fun persistChatEntriesBatch(
    entries: List<ChatEntry>,
    lastRecordedChatId: Long,
    chatLogsEnabled: Boolean,
    resolveConnectedScope: () -> SessionPersistenceScope?,
    isScopeActive: (SessionPersistenceScope) -> Boolean,
    knownName: (UUID) -> String?,
    fallbackSelfId: () -> UUID?,
    offlineOutboxStore: OfflineOutboxStore,
    chatLogStore: ChatLogStore,
): Long {
    val persistenceScope = if (chatLogsEnabled) resolveConnectedScope() else null
    if (persistenceScope == null) {
        val latest = entries.latestLiveChatId()
        return if (latest != null) maxOf(lastRecordedChatId, latest) else lastRecordedChatId
    }
    return entries.forEachNewLiveChatEntry(lastRecordedChatId) { e ->
        if (e.kind == ChatKind.SYSTEM) return@forEachNewLiveChatEntry
        if (!isScopeActive(persistenceScope)) return@forEachNewLiveChatEntry
        val (chKey, chLabel) = when (e.kind) {
            ChatKind.IM -> {
                val sid = e.sessionId?.toString() ?: e.fromId?.toString() ?: "im"
                val partner = if (!e.outgoing) {
                    e.fromName.ifBlank { "IM" }
                } else {
                    e.peerName?.takeIf { it.isNotBlank() }
                        ?: e.fromId?.let { knownName(it) }
                        ?: "IM"
                }
                val imChannelKey = "im_$sid"
                val selfId = persistenceScope.selfId ?: fallbackSelfId()
                val peerId = when {
                    e.fromId != null && e.fromId != selfId -> e.fromId

                    e.sessionId != null && selfId != null -> UUID(
                        e.sessionId!!.mostSignificantBits xor selfId.mostSignificantBits,
                        e.sessionId!!.leastSignificantBits xor selfId.leastSignificantBits,
                    )

                    else -> null
                }
                if (peerId != null) {
                    if (!isScopeActive(persistenceScope)) return@forEachNewLiveChatEntry
                    val _ = offlineOutboxStore.recordImPeer(persistenceScope.accountKey, imChannelKey, peerId, partner)
                }
                imChannelKey to "IM · $partner"
            }

            ChatKind.OBJECT_IM -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

            ChatKind.LOCAL -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

            ChatKind.SYSTEM -> return@forEachNewLiveChatEntry
        }
        if (!isScopeActive(persistenceScope)) return@forEachNewLiveChatEntry
        chatLogStore.append(
            persistenceScope.accountKey,
            ChatLogRecord(
                timestampMs = e.timestampMs,
                channelKey = chKey,
                channelLabel = chLabel,
                senderName = e.fromName.ifBlank { "Resident" },
                message = e.text,
                outgoing = e.outgoing,
            ),
            legacyAccountKey = persistenceScope.legacyAccountKey,
        )
    }
}

/**
 * Processes a batch of `session.groupChat` entries bound to a connected [SessionPersistenceScope].
 *
 * Advances [lastRecordedGroupIds] even when disconnected or when the epoch becomes inactive so
 * discarded disconnected state is never replayed into the next grid.
 */
internal fun persistGroupChatBatch(
    byGroup: Map<UUID, List<GroupChatEntry>>,
    lastRecordedGroupIds: MutableMap<UUID, Long>,
    chatLogsEnabled: Boolean,
    resolveConnectedScope: () -> SessionPersistenceScope?,
    isScopeActive: (SessionPersistenceScope) -> Boolean,
    resolveGroupName: (UUID) -> String,
    chatLogStore: ChatLogStore,
) {
    val persistenceScope = if (chatLogsEnabled) resolveConnectedScope() else null
    if (persistenceScope == null) {
        for ((gid, list) in byGroup) {
            list.latestLiveGroupChatId()?.let { maxId ->
                val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
                lastRecordedGroupIds[gid] = maxOf(prev, maxId)
            }
        }
        return
    }
    for ((gid, list) in byGroup) {
        val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
        var groupName: String? = null
        val updatedId = list.forEachNewLiveGroupChatEntry(prev) { g ->
            if (!isScopeActive(persistenceScope)) return@forEachNewLiveGroupChatEntry
            val resolvedGroupName = groupName ?: resolveGroupName(gid).also { groupName = it }
            chatLogStore.append(
                persistenceScope.accountKey,
                ChatLogRecord(
                    timestampMs = g.timestampMs,
                    channelKey = "group_$gid",
                    channelLabel = "Group · $resolvedGroupName",
                    senderName = g.fromName.ifBlank { "Resident" },
                    message = g.text,
                    outgoing = g.outgoing,
                ),
                legacyAccountKey = persistenceScope.legacyAccountKey,
            )
        }
        if (updatedId != Long.MIN_VALUE) {
            lastRecordedGroupIds[gid] = updatedId
        }
    }
}

/**
 * Processes a batch of `session.groupNotices` bound to a connected [SessionPersistenceScope].
 *
 * Returns the updated `firstEmission` flag. Always advances [seenNoticeIds] when skipping
 * disconnected or invalidated notices so stale notices are never replayed into the next grid.
 * Seeds [seenNoticeIds] with [restoredNoticeIds] before iterating so notices restored from a
 * reconnect snapshot neither append duplicate chat log entries nor re-fire [onIncomingGroupNotice].
 */
internal fun persistGroupNoticesBatch(
    notices: List<GroupNotice>,
    seenNoticeIds: MutableSet<UUID>,
    firstEmission: Boolean,
    chatLogsEnabled: Boolean,
    resolveConnectedScope: () -> SessionPersistenceScope?,
    isScopeActive: (SessionPersistenceScope) -> Boolean,
    chatLogStore: ChatLogStore,
    onIncomingGroupNotice: (GroupNotice) -> Unit,
    restoredNoticeIds: Set<UUID> = emptySet(),
): Boolean {
    if (notices.isEmpty()) {
        seenNoticeIds.clear()
        return false
    }
    if (firstEmission) {
        for (n in notices) {
            val _ = seenNoticeIds.add(n.id)
        }
        return false
    }
    if (restoredNoticeIds.isNotEmpty()) {
        val _ = seenNoticeIds.addAll(restoredNoticeIds)
    }
    val persistenceScope = resolveConnectedScope()
    if (persistenceScope == null) {
        for (n in notices) {
            val _ = seenNoticeIds.add(n.id)
        }
        return false
    }
    for (notice in notices) {
        if (!seenNoticeIds.add(notice.id)) continue
        if (!isScopeActive(persistenceScope)) {
            for (remaining in notices) {
                val _ = seenNoticeIds.add(remaining.id)
            }
            break
        }
        if (chatLogsEnabled) {
            val groupLabel = notice.groupName.takeIf { it.isNotBlank() && it != "—" } ?: "Group"
            val logText = buildString {
                if (notice.subject.isNotBlank()) append("[Notice] ").append(notice.subject.trim())
                if (notice.body.isNotBlank()) {
                    if (isNotEmpty()) append(" — ")
                    append(notice.body.trim())
                }
            }
            if (logText.isNotEmpty()) {
                if (!isScopeActive(persistenceScope)) {
                    for (remaining in notices) {
                        val _ = seenNoticeIds.add(remaining.id)
                    }
                    break
                }
                chatLogStore.append(
                    persistenceScope.accountKey,
                    ChatLogRecord(
                        timestampMs = notice.timestampMs,
                        channelKey = "group_${notice.groupId}",
                        channelLabel = "Group · $groupLabel",
                        senderName = notice.senderName.ifBlank { groupLabel },
                        message = logText,
                        outgoing = false,
                    ),
                    legacyAccountKey = persistenceScope.legacyAccountKey,
                )
            }
        }
        onIncomingGroupNotice(notice)
    }
    return false
}
