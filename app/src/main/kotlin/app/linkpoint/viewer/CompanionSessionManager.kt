package app.linkpoint.viewer

import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Unified inbox item belonging to a single headless companion alt session.
 * All items remain strictly isolated to their owning [CompanionAltState.accountScope].
 */
sealed class CompanionInboxItem {
    abstract val itemKey: String
    abstract val timestampMs: Long

    data class InstantMessage(
        val id: Long,
        val senderId: UUID?,
        val sessionId: UUID?,
        val senderName: String,
        val text: String,
        override val timestampMs: Long,
        val isOutgoing: Boolean,
    ) : CompanionInboxItem() {
        override val itemKey: String get() = "im:$id"
    }

    data class Payment(
        val notice: PaymentNotice,
    ) : CompanionInboxItem() {
        override val itemKey: String get() = "payment:${notice.id}"
        override val timestampMs: Long get() = notice.timestampMs
    }

    data class InventoryOffer(
        val offer: PendingOffer.InventoryOffer,
        override val timestampMs: Long,
    ) : CompanionInboxItem() {
        override val itemKey: String get() = "offer:${offer.id}"
    }

    data class GroupNoticeItem(
        val notice: GroupNotice,
    ) : CompanionInboxItem() {
        override val itemKey: String get() = "notice:${notice.id}"
        override val timestampMs: Long get() = notice.timestampMs
    }
}

/**
 * Immutable UI snapshot of one active or connecting headless companion alt session.
 */
data class CompanionAltState(
    val accountScope: String,
    val profile: SavedAccountProfile,
    val gridLabel: String,
    val connectionState: ConnectionState,
    val errorMessage: String? = null,
    val unreadCount: Int = 0,
    val selectedReplyPeerId: UUID? = null,
    val selectedReplyPeerName: String? = null,
    val items: List<CompanionInboxItem> = emptyList(),
)

/** Result of attempting to start a headless companion alt session. */
sealed class CompanionStartResult {
    data class Started(val accountScope: String) : CompanionStartResult()

    data class AlreadyActive(val accountScope: String) : CompanionStartResult()

    data object MatchesPrimaryAccount : CompanionStartResult()

    data object LimitReached : CompanionStartResult()

    data object MissingSavedPassword : CompanionStartResult()

    data object TermsNotAccepted : CompanionStartResult()
}

/**
 * Callbacks emitted by [CompanionSessionManager] when companion sessions attach, detach, or
 * receive new account-scoped inbox events.
 */
interface CompanionEventListener {
    fun onCompanionSessionAttached(
        accountScope: String,
        residentName: String,
        session: ViewerSession,
    ) {}

    fun onCompanionSessionDetached(accountScope: String) {}

    fun onCompanionStateChanged(activeCount: Int) {}

    fun onCompanionIncomingIm(
        accountScope: String,
        residentName: String,
        entry: ChatEntry,
    ) {}

    fun onCompanionPaymentNotice(
        accountScope: String,
        residentName: String,
        notice: PaymentNotice,
    ) {}

    fun onCompanionInventoryOffer(
        accountScope: String,
        residentName: String,
        offer: PendingOffer.InventoryOffer,
        timestampMs: Long,
    ) {}

    fun onCompanionGroupNotice(
        accountScope: String,
        residentName: String,
        notice: GroupNotice,
    ) {}

    companion object {
        val NoOp: CompanionEventListener = object : CompanionEventListener {}
    }
}

/**
 * Manages up to [MAX_COMPANION_SESSIONS] concurrent headless [ViewerSession] instances alongside
 * the primary 3D [ViewerHost.session], routing IMs, payment notices, group notices, and inventory
 * offers strictly within each alt's canonical [SavedAccountProfile.normalizedIdentity] scope.
 */
class CompanionSessionManager(
    private val parentScope: CoroutineScope,
    private val activePrimaryAccountScope: () -> String,
    private val endpointPolicyForGrid: (Grid) -> EndpointPolicy,
    private val sessionFactory: (
        grid: Grid,
        accountScope: String,
        endpointPolicy: EndpointPolicy,
        sessionScope: CoroutineScope,
    ) -> ViewerSession,
    private val loginAction: suspend (
        grid: Grid,
        profile: SavedAccountProfile,
        password: String,
        mfaHash: String,
        endpointPolicy: EndpointPolicy,
    ) -> LoginResult,
    private val clock: () -> Long = System::currentTimeMillis,
    private val listener: CompanionEventListener = CompanionEventListener.NoOp,
    private val isAltActivelyViewed: (accountScope: String) -> Boolean = { false },
    private val maxCompanionSessionsProvider: () -> Int = { MAX_COMPANION_SESSIONS },
    private val deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
    private val heartbeatAction: suspend (ViewerSession, Long) -> Unit = { session, timeoutMs ->
        session.onBackgroundHeartbeatAndFlush(timeoutMs = timeoutMs)
    },
    private val completePendingPauseAction: (ViewerSession) -> Unit = { session ->
        session.completePendingBackgroundPause()
    },
    private val probeAfterHandoverAction: suspend (ViewerSession) -> Unit = { session ->
        session.probeOrReconnectAfterHandover()
    },
) {
    internal class BoundedDeduplicationSet<T>(
        private val maxSize: Int,
    ) {
        init {
            require(maxSize > 0) { "maxSize must be positive: $maxSize" }
        }

        private val entries = LinkedHashSet<T>()

        val size: Int
            get() = entries.size

        operator fun contains(element: T): Boolean = element in entries

        fun add(element: T): Boolean {
            if (!entries.add(element)) return false
            while (entries.size > maxSize) {
                val iterator = entries.iterator()
                if (!iterator.hasNext()) break
                val _ = iterator.next()
                iterator.remove()
            }
            return true
        }
    }

    private class ManagedCompanion(
        val accountScope: String,
        val profile: SavedAccountProfile,
        val gridLabel: String,
        val sessionScope: CoroutineScope,
        val session: ViewerSession,
        var connectJob: Job? = null,
        var connectionState: ConnectionState = ConnectionState.CONNECTING,
        var errorMessage: String? = null,
        var unreadCount: Int = 0,
        var selectedReplyPeerId: UUID? = null,
        var selectedReplyPeerName: String? = null,
        val imItems: ArrayList<CompanionInboxItem.InstantMessage> = ArrayList(),
        val paymentItems: ArrayList<CompanionInboxItem.Payment> = ArrayList(),
        val offerItems: LinkedHashMap<UUID, CompanionInboxItem.InventoryOffer> = LinkedHashMap(),
        val groupNoticeItems: ArrayList<CompanionInboxItem.GroupNoticeItem> = ArrayList(),
        val seenImIds: BoundedDeduplicationSet<Long> = BoundedDeduplicationSet(MAX_SEEN_IDS_PER_CATEGORY),
        val seenPaymentIds: BoundedDeduplicationSet<Long> = BoundedDeduplicationSet(MAX_SEEN_IDS_PER_CATEGORY),
        val seenOfferIds: BoundedDeduplicationSet<UUID> = BoundedDeduplicationSet(MAX_SEEN_IDS_PER_CATEGORY),
        val seenNoticeIds: BoundedDeduplicationSet<UUID> = BoundedDeduplicationSet(MAX_SEEN_IDS_PER_CATEGORY),
    ) {
        fun toSnapshot(): CompanionAltState {
            val combined = ArrayList<CompanionInboxItem>(
                imItems.size + paymentItems.size + offerItems.size + groupNoticeItems.size,
            )
            combined.addAll(paymentItems)
            combined.addAll(offerItems.values)
            combined.addAll(groupNoticeItems)
            combined.addAll(imItems)
            combined.sortByDescending { it.timestampMs }
            val bounded = if (combined.size > MAX_INBOX_ITEMS_PER_ALT) {
                combined.subList(0, MAX_INBOX_ITEMS_PER_ALT).toList()
            } else {
                combined
            }
            return CompanionAltState(
                accountScope = accountScope,
                profile = profile,
                gridLabel = gridLabel,
                connectionState = connectionState,
                errorMessage = errorMessage,
                unreadCount = unreadCount,
                selectedReplyPeerId = selectedReplyPeerId,
                selectedReplyPeerName = selectedReplyPeerName,
                items = bounded,
            )
        }
    }

    // Serializes event delivery with attach/detach; never acquire this while holding the
    // state lock. Listeners may query companion state without a lock inversion.
    private val eventDeliveryLock = Any()
    private val lock = Any()
    private val companions = LinkedHashMap<String, ManagedCompanion>()

    private val _companionAlts = MutableStateFlow<List<CompanionAltState>>(emptyList())

    /** Observable list of active or connecting headless companion alts (at most [MAX_COMPANION_SESSIONS]). */
    val companionAlts: StateFlow<List<CompanionAltState>> = _companionAlts.asStateFlow()

    /** Effective concurrent companion session cap for the current device tier (1..[MAX_COMPANION_SESSIONS]). */
    fun maxCompanionSessions(): Int = maxCompanionSessionsProvider().coerceIn(1, MAX_COMPANION_SESSIONS)

    /** Number of active or connecting companion sessions (0..[MAX_COMPANION_SESSIONS]). */
    fun activeSessionCount(): Int = synchronized(lock) {
        companions.values.count {
            it.connectionState == ConnectionState.CONNECTED ||
                it.connectionState == ConnectionState.CONNECTING ||
                it.connectionState == ConnectionState.RECONNECTING
        }
    }

    /** True while at least one companion session is connected, connecting, or reconnecting. */
    fun hasActiveCompanionSessions(): Boolean = activeSessionCount() > 0

    /**
     * Aggregate connection state across all tracked companion sessions, prioritized as
     * [ConnectionState.CONNECTED] > [ConnectionState.RECONNECTING] > [ConnectionState.CONNECTING] >
     * [ConnectionState.DISCONNECTED].
     */
    fun effectiveConnectionState(): ConnectionState = synchronized(lock) {
        var sawReconnecting = false
        var sawConnecting = false
        for (entry in companions.values) {
            when (entry.connectionState) {
                ConnectionState.CONNECTED -> return@synchronized ConnectionState.CONNECTED
                ConnectionState.RECONNECTING -> sawReconnecting = true
                ConnectionState.CONNECTING -> sawConnecting = true
                ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> Unit
            }
        }
        when {
            sawReconnecting -> ConnectionState.RECONNECTING
            sawConnecting -> ConnectionState.CONNECTING
            else -> ConnectionState.DISCONNECTED
        }
    }

    /** True while at least one companion session is connecting or reconnecting. */
    fun hasReconnectingOrConnectingSessions(): Boolean = synchronized(lock) {
        companions.values.any {
            it.connectionState == ConnectionState.CONNECTING ||
                it.connectionState == ConnectionState.RECONNECTING
        }
    }

    /**
     * True when every currently connected companion session has completed its background pause
     * transition (or when no companion session is currently [ConnectionState.CONNECTED]).
     */
    fun areAllConnectedSessionsPaused(): Boolean = synchronized(lock) {
        companions.values.all { entry ->
            entry.connectionState != ConnectionState.CONNECTED || entry.session.isAgentPaused.value
        }
    }

    /** Completes any pending background pause transition across all connected companion sessions. */
    fun completePendingBackgroundPauseForAll() {
        val connectedSessions = synchronized(lock) {
            companions.values
                .filter { it.connectionState == ConnectionState.CONNECTED }
                .map { it.session }
        }
        for (session in connectedSessions) {
            val _ = runCatching { completePendingPauseAction(session) }
        }
    }

    /**
     * Fans out a bounded background heartbeat and flush concurrently across all active
     * ([ConnectionState.CONNECTED] or [ConnectionState.RECONNECTING]) companion sessions.
     */
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
    ) {
        val eligibleSessions = synchronized(lock) {
            companions.values
                .filter {
                    it.connectionState == ConnectionState.CONNECTED ||
                        it.connectionState == ConnectionState.RECONNECTING
                }
                .map { it.session }
        }
        if (eligibleSessions.isEmpty()) return
        coroutineScope {
            for (session in eligibleSessions) {
                val _ = launch {
                    try {
                        heartbeatAction(session, timeoutMs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Isolate per-companion heartbeat failures so sibling sessions still flush.
                    }
                }
            }
        }
    }

    /**
     * Fans out post-handover / Doze-exit transport probing concurrently across all
     * [ConnectionState.CONNECTED] or [ConnectionState.RECONNECTING] companion sessions.
     */
    suspend fun probeOrReconnectAfterHandover() {
        val eligibleSessions = synchronized(lock) {
            companions.values
                .filter {
                    it.connectionState == ConnectionState.CONNECTED ||
                        it.connectionState == ConnectionState.RECONNECTING
                }
                .map { it.session }
        }
        if (eligibleSessions.isEmpty()) return
        coroutineScope {
            for (session in eligibleSessions) {
                val _ = launch {
                    try {
                        probeAfterHandoverAction(session)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Isolate per-companion probe failures so sibling sessions still recover.
                    }
                }
            }
        }
    }

    /** True when [accountScope] is currently tracked as a companion alt. */
    fun isMonitoring(accountScope: String): Boolean = synchronized(lock) {
        accountScope in companions
    }

    /** Returns the live [ViewerSession] for [accountScope], if currently managed. */
    internal fun sessionFor(accountScope: String): ViewerSession? = synchronized(lock) {
        companions[accountScope]?.session
    }

    /** Returns the [SavedAccountProfile] for [accountScope], if currently managed. */
    internal fun profileFor(accountScope: String): SavedAccountProfile? = synchronized(lock) {
        companions[accountScope]?.profile
    }

    /**
     * Starts a headless companion [ViewerSession] for [profile] without affecting the primary
     * 3D session. Passwords and MFA hashes are passed ephemerally from Keystore-backed
     * `SecretStore` and never retained in companion state.
     */
    fun startCompanion(
        profile: SavedAccountProfile,
        grid: Grid,
        password: String,
        mfaHash: String,
        tosAccepted: Boolean,
    ): CompanionStartResult {
        val accountScope = profile.normalizedIdentity()
        if (accountScope.equals(activePrimaryAccountScope(), ignoreCase = true)) {
            return CompanionStartResult.MatchesPrimaryAccount
        }
        val isLocalGrid = grid.key == Grid.LOCAL.key
        if (!isLocalGrid && !tosAccepted) {
            return CompanionStartResult.TermsNotAccepted
        }
        if (!isLocalGrid && password.isBlank()) {
            return CompanionStartResult.MissingSavedPassword
        }

        synchronized(eventDeliveryLock) {
            val maxSessions = maxCompanionSessions()
            val entry: ManagedCompanion
            synchronized(lock) {
                if (accountScope in companions) {
                    return CompanionStartResult.AlreadyActive(accountScope)
                }
                if (companions.size >= maxSessions) {
                    return CompanionStartResult.LimitReached
                }
                val sessionScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
                val gridPolicy = endpointPolicyForGrid(grid)
                val companionSession = sessionFactory(grid, accountScope, gridPolicy, sessionScope)
                companionSession.setForeground(false)
                entry = ManagedCompanion(
                    accountScope = accountScope,
                    profile = profile,
                    gridLabel = grid.label,
                    sessionScope = sessionScope,
                    session = companionSession,
                )
                companions[accountScope] = entry
            }

            publishSnapshot()
            deliverIfCurrent(entry) {
                listener.onCompanionSessionAttached(accountScope, profile.residentName, entry.session)
                attachSessionObservers(entry)
                entry.connectJob = launchCompanionLogin(
                    entry = entry,
                    grid = grid,
                    profile = profile,
                    password = password,
                    mfaHash = mfaHash,
                )
            }

            return CompanionStartResult.Started(accountScope)
        }
    }

    /**
     * Reconnects a disconnected companion alt session in place while preserving its inbox history,
     * deduplication state, and reply target. Returns [CompanionStartResult.AlreadyActive] without
     * cancelling the active job if the session is already connecting, connected, or reconnecting.
     */
    fun reconnectCompanion(
        profile: SavedAccountProfile,
        grid: Grid,
        password: String,
        mfaHash: String,
        tosAccepted: Boolean,
    ): CompanionStartResult {
        val accountScope = profile.normalizedIdentity()
        if (accountScope.equals(activePrimaryAccountScope(), ignoreCase = true)) {
            return CompanionStartResult.MatchesPrimaryAccount
        }
        val isLocalGrid = grid.key == Grid.LOCAL.key
        if (!isLocalGrid && !tosAccepted) {
            return CompanionStartResult.TermsNotAccepted
        }
        if (!isLocalGrid && password.isBlank()) {
            return CompanionStartResult.MissingSavedPassword
        }

        val entry = synchronized(lock) {
            val existing = companions[accountScope] ?: return@synchronized null
            if (existing.connectionState != ConnectionState.DISCONNECTED) {
                return CompanionStartResult.AlreadyActive(accountScope)
            }
            existing.connectJob?.cancel()
            existing.connectJob = null
            existing.errorMessage = null
            existing.connectionState = ConnectionState.RECONNECTING
            existing
        } ?: return startCompanion(
            profile = profile,
            grid = grid,
            password = password,
            mfaHash = mfaHash,
            tosAccepted = tosAccepted,
        )

        publishSnapshot()
        entry.connectJob = launchCompanionLogin(
            entry = entry,
            grid = grid,
            profile = profile,
            password = password,
            mfaHash = mfaHash,
        )

        return CompanionStartResult.Started(accountScope)
    }

    private fun launchCompanionLogin(
        entry: ManagedCompanion,
        grid: Grid,
        profile: SavedAccountProfile,
        password: String,
        mfaHash: String,
    ): Job = entry.sessionScope.launch {
        try {
            val gridPolicy = endpointPolicyForGrid(grid)
            val result = loginAction(grid, profile, password, mfaHash, gridPolicy)
            entry.session.connect(result, grid = grid)
            entry.session.completePendingBackgroundPause()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            synchronized(lock) {
                if (companions[entry.accountScope] === entry) {
                    entry.connectionState = ConnectionState.DISCONNECTED
                    entry.errorMessage = t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName
                }
            }
            publishSnapshot()
        }
    }

    /** Selects the active IM reply target peer for [accountScope]. */
    fun selectReplyTarget(
        accountScope: String,
        peerId: UUID,
        peerName: String,
    ) {
        val updated = synchronized(lock) {
            val entry = companions[accountScope] ?: return@synchronized false
            entry.selectedReplyPeerId = peerId
            entry.selectedReplyPeerName = peerName
            true
        }
        if (updated) publishSnapshot()
    }

    /** Clears the unread badge count for [accountScope]. */
    fun markAltRead(accountScope: String) {
        val updated = synchronized(lock) {
            val entry = companions[accountScope] ?: return@synchronized false
            if (entry.unreadCount == 0) return@synchronized false
            entry.unreadCount = 0
            true
        }
        if (updated) publishSnapshot()
    }

    /**
     * Sends an inline IM strictly over the companion [ViewerSession] belonging to [accountScope].
     * Never touches the primary 3D session.
     */
    fun sendInstantMessage(
        accountScope: String,
        peerId: UUID,
        text: String,
        peerName: String? = null,
    ): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val session = synchronized(lock) {
            val entry = companions[accountScope] ?: return@synchronized null
            if (entry.connectionState != ConnectionState.CONNECTED) return@synchronized null
            entry.selectedReplyPeerId = peerId
            if (!peerName.isNullOrBlank()) {
                entry.selectedReplyPeerName = peerName
            }
            entry.session
        } ?: return false
        session.sendInstantMessage(toId = peerId, text = trimmed, peerName = peerName)
        return true
    }

    /** Accepts a pending inventory offer strictly on the companion [ViewerSession] for [accountScope]. */
    fun acceptInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean {
        val pair = synchronized(lock) {
            val entry = companions[accountScope] ?: return@synchronized null
            val offerItem = entry.offerItems[offerId] ?: return@synchronized null
            entry.session to offerItem.offer
        } ?: return false
        pair.first.acceptOffer(pair.second)
        return true
    }

    /** Declines a pending inventory offer strictly on the companion [ViewerSession] for [accountScope]. */
    fun declineInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean {
        val pair = synchronized(lock) {
            val entry = companions[accountScope] ?: return@synchronized null
            val offerItem = entry.offerItems[offerId] ?: return@synchronized null
            entry.session to offerItem.offer
        } ?: return false
        pair.first.declineOffer(pair.second)
        return true
    }

    /**
     * Cleanly logs out and detaches the companion [ViewerSession] for [accountScope] without
     * affecting the primary 3D session or any other companion session.
     */
    suspend fun disconnectCompanion(accountScope: String) {
        // Any in-flight callback finishes before cleanup; a replacement session cannot
        // attach until this old generation's account-scoped cleanup has completed.
        val entry = synchronized(eventDeliveryLock) {
            val detached = synchronized(lock) {
                companions.remove(accountScope)
            } ?: return
            listener.onCompanionSessionDetached(accountScope)
            publishSnapshot()
            detached
        }
        entry.connectJob?.cancel()
        try {
            entry.session.logout()
        } catch (e: CancellationException) {
            entry.sessionScope.cancel()
            throw e
        } catch (_: Throwable) {
            // Best-effort logout during teardown; ensure scope cancellation still runs.
        } finally {
            entry.sessionScope.cancel()
        }
    }

    /** Disconnects all active companion sessions cleanly. */
    suspend fun disconnectAll() {
        val scopes = synchronized(lock) { companions.keys.toList() }
        for (scope in scopes) {
            disconnectCompanion(scope)
        }
    }

    /**
     * Trims memory held by active companion [ViewerSession] instances according to [tier].
     *
     * On [MemoryTrimTier.MODERATE] and [MemoryTrimTier.NORMAL], companions stay connected while
     * trimming navigation, inventory, and local-texture caches. On [MemoryTrimTier.AGGRESSIVE],
     * excess companions beyond [maxCompanionSessions] and non-viewed companions on
     * [DeviceTier.CONSTRAINED] devices are cleanly disconnected via [disconnectCompanion], while
     * retained companions also trim settings-asset and recent avatar animation caches.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val aggressive = tier.isAggressive
        val cap = maxCompanionSessions()
        val isConstrained = deviceTierProvider() == DeviceTier.CONSTRAINED
        val snapshot = synchronized(lock) { companions.values.toList() }
        if (snapshot.isEmpty()) return

        val scopesToDisconnect = if (aggressive) {
            selectScopesToDisconnectOnAggressive(
                entries = snapshot,
                cap = cap,
                isConstrained = isConstrained,
            )
        } else {
            emptySet()
        }

        for (entry in snapshot) {
            if (entry.accountScope in scopesToDisconnect) continue
            entry.session.trimNavigationCaches(tier)
            val _ = entry.session.trimInventoryMemory(aggressive = aggressive)
            val _ = entry.session.trimLocalTextures(aggressive = aggressive)
            if (aggressive) {
                entry.session.settingsAssets.trimMemory()
                entry.session.scene.trimRecentAvatarAnimations()
            }
        }

        if (scopesToDisconnect.isNotEmpty()) {
            val _ = parentScope.launch {
                for (scopeKey in scopesToDisconnect) {
                    disconnectCompanion(scopeKey)
                }
            }
        }
    }

    private fun selectScopesToDisconnectOnAggressive(
        entries: List<ManagedCompanion>,
        cap: Int,
        isConstrained: Boolean,
    ): Set<String> {
        val toDisconnect = LinkedHashSet<String>()
        val retained = ArrayList<ManagedCompanion>(entries.size)
        for (entry in entries) {
            if (isConstrained && !isAltActivelyViewed(entry.accountScope)) {
                val _ = toDisconnect.add(entry.accountScope)
            } else {
                val _ = retained.add(entry)
            }
        }
        if (retained.size > cap) {
            val prioritized = retained.sortedByDescending { isAltActivelyViewed(it.accountScope) }
            for (index in cap until prioritized.size) {
                val _ = toDisconnect.add(prioritized[index].accountScope)
            }
        }
        return toDisconnect
    }

    private fun attachSessionObservers(entry: ManagedCompanion) {
        val _ = entry.sessionScope.launch {
            entry.session.state.collect { state ->
                val changed = synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized false
                    val prev = entry.connectionState
                    if (state == ConnectionState.DISCONNECTED &&
                        (prev == ConnectionState.CONNECTING || prev == ConnectionState.RECONNECTING) &&
                        (entry.connectJob == null || entry.connectJob?.isActive == true)
                    ) {
                        return@synchronized false
                    }
                    entry.connectionState = state
                    if (state == ConnectionState.CONNECTED) {
                        entry.errorMessage = null
                    }
                    prev != state
                }
                if (changed) {
                    if (state == ConnectionState.CONNECTED) {
                        entry.session.completePendingBackgroundPause()
                    }
                    publishSnapshot()
                }
            }
        }

        val _ = entry.sessionScope.launch {
            var lastLiveChatId = Long.MIN_VALUE
            var historicalPrefixCount = 0
            var firstHistoricalId = Long.MIN_VALUE
            var lastHistoricalId = Long.MIN_VALUE
            entry.session.chat.collect { entries ->
                if (entries.isEmpty()) {
                    lastLiveChatId = Long.MIN_VALUE
                    historicalPrefixCount = 0
                    firstHistoricalId = Long.MIN_VALUE
                    lastHistoricalId = Long.MIN_VALUE
                    return@collect
                }

                // Identify candidate IMs outside synchronized(lock):
                // 1. Only scan the historical prefix when it actually changes (initial hydration or re-hydration).
                var candidates: ArrayList<ChatEntry>? = null
                if (entries[0].isHistorical) {
                    val prefixUnchanged = historicalPrefixCount > 0 &&
                        historicalPrefixCount <= entries.size &&
                        entries[0].id == firstHistoricalId &&
                        entries[historicalPrefixCount - 1].isHistorical &&
                        entries[historicalPrefixCount - 1].id == lastHistoricalId &&
                        (historicalPrefixCount == entries.size || !entries[historicalPrefixCount].isHistorical)
                    val singleFrontEviction = !prefixUnchanged &&
                        historicalPrefixCount > 1 &&
                        historicalPrefixCount - 1 <= entries.size &&
                        entries[historicalPrefixCount - 2].isHistorical &&
                        entries[historicalPrefixCount - 2].id == lastHistoricalId &&
                        (historicalPrefixCount - 1 == entries.size || !entries[historicalPrefixCount - 1].isHistorical)
                    if (singleFrontEviction) {
                        historicalPrefixCount -= 1
                        firstHistoricalId = entries[0].id
                    } else if (!prefixUnchanged) {
                        var idx = 0
                        while (idx < entries.size && entries[idx].isHistorical) {
                            val chat = entries[idx]
                            if (chat.kind == ChatKind.IM || chat.kind == ChatKind.OBJECT_IM) {
                                val list = candidates ?: ArrayList<ChatEntry>().also { candidates = it }
                                val _ = list.add(chat)
                            }
                            idx++
                        }
                        historicalPrefixCount = idx
                        firstHistoricalId = entries[0].id
                        lastHistoricalId = entries[idx - 1].id
                    }
                } else {
                    historicalPrefixCount = 0
                    firstHistoricalId = Long.MIN_VALUE
                    lastHistoricalId = Long.MIN_VALUE
                }

                // 2. Scan live tail entries in O(1) amortized time.
                val tailLiveId = entries.latestLiveChatId()
                if (tailLiveId != null && tailLiveId < lastLiveChatId) {
                    lastLiveChatId = Long.MIN_VALUE
                }
                lastLiveChatId = entries.forEachNewLiveChatEntry(lastLiveChatId) { chat ->
                    if (chat.kind == ChatKind.IM || chat.kind == ChatKind.OBJECT_IM) {
                        val list = candidates ?: ArrayList<ChatEntry>(1).also { candidates = it }
                        val _ = list.add(chat)
                    }
                }

                val pendingIms = candidates ?: return@collect
                var newlyArrived: ArrayList<ChatEntry>? = null
                var mutated = false
                synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized
                    val selfId = entry.session.selfId
                    for (chat in pendingIms) {
                        if (!entry.seenImIds.add(chat.id)) continue
                        val isOutgoing = selfId != null && chat.fromId == selfId
                        val senderName = chat.fromName.ifBlank { entry.profile.residentName }
                        val item = CompanionInboxItem.InstantMessage(
                            id = chat.id,
                            senderId = chat.fromId,
                            sessionId = chat.sessionId,
                            senderName = senderName,
                            text = chat.text,
                            timestampMs = chat.timestampMs.takeIf { it > 0L } ?: clock(),
                            isOutgoing = isOutgoing,
                        )
                        val _ = entry.imItems.add(item)
                        if (entry.imItems.size > MAX_INBOX_ITEMS_PER_ALT) {
                            val _ = entry.imItems.removeAt(0)
                        }
                        if (!isOutgoing && !chat.isHistorical) {
                            val replyPeer = chat.fromId ?: chat.sessionId
                            if (replyPeer != null && entry.selectedReplyPeerId == null) {
                                entry.selectedReplyPeerId = replyPeer
                                entry.selectedReplyPeerName = senderName
                            }
                            if (!isAltActivelyViewed(entry.accountScope)) {
                                entry.unreadCount += 1
                            }
                            val arrived = newlyArrived ?: ArrayList<ChatEntry>(1).also { newlyArrived = it }
                            val _ = arrived.add(chat)
                        }
                        mutated = true
                    }
                }
                if (mutated) {
                    publishSnapshot()
                    newlyArrived?.forEach { chat ->
                        deliverIfCurrent(entry) {
                            listener.onCompanionIncomingIm(
                                accountScope = entry.accountScope,
                                residentName = entry.profile.residentName,
                                entry = chat,
                            )
                        }
                    }
                }
            }
        }

        val _ = entry.sessionScope.launch {
            entry.session.paymentNotices.collect { notices ->
                val newlyArrived = ArrayList<PaymentNotice>()
                var mutated = false
                synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized
                    for (notice in notices) {
                        if (!entry.seenPaymentIds.add(notice.id)) continue
                        entry.paymentItems.add(CompanionInboxItem.Payment(notice))
                        if (entry.paymentItems.size > MAX_INBOX_ITEMS_PER_ALT) {
                            val _ = entry.paymentItems.removeAt(0)
                        }
                        if (notice.status == PaymentStatus.RECEIVED || notice.status == PaymentStatus.CONFIRMED) {
                            if (!isAltActivelyViewed(entry.accountScope)) {
                                entry.unreadCount += 1
                            }
                            newlyArrived.add(notice)
                        }
                        mutated = true
                    }
                }
                if (mutated) {
                    publishSnapshot()
                    for (notice in newlyArrived) {
                        deliverIfCurrent(entry) {
                            listener.onCompanionPaymentNotice(
                                accountScope = entry.accountScope,
                                residentName = entry.profile.residentName,
                                notice = notice,
                            )
                        }
                    }
                }
            }
        }

        val _ = entry.sessionScope.launch {
            entry.session.offers.collect { offers ->
                val newlyArrived = ArrayList<Pair<PendingOffer.InventoryOffer, Long>>()
                var mutated = false
                synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized
                    val activeInventoryOffers = offers.filterIsInstance<PendingOffer.InventoryOffer>()
                    val activeIds = activeInventoryOffers.mapTo(HashSet()) { it.id }
                    if (entry.offerItems.keys.retainAll(activeIds)) {
                        mutated = true
                    }
                    for (offer in activeInventoryOffers) {
                        if (offer.id !in entry.offerItems) {
                            val ts = clock()
                            entry.offerItems[offer.id] = CompanionInboxItem.InventoryOffer(
                                offer = offer,
                                timestampMs = ts,
                            )
                            if (entry.seenOfferIds.add(offer.id)) {
                                if (!isAltActivelyViewed(entry.accountScope)) {
                                    entry.unreadCount += 1
                                }
                                newlyArrived.add(offer to ts)
                            }
                            mutated = true
                        }
                    }
                }
                if (mutated) {
                    publishSnapshot()
                    for ((offer, ts) in newlyArrived) {
                        deliverIfCurrent(entry) {
                            listener.onCompanionInventoryOffer(
                                accountScope = entry.accountScope,
                                residentName = entry.profile.residentName,
                                offer = offer,
                                timestampMs = ts,
                            )
                        }
                    }
                }
            }
        }

        val _ = entry.sessionScope.launch {
            entry.session.groupNotices.collect { notices ->
                val newlyArrived = ArrayList<GroupNotice>()
                var mutated = false
                synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized
                    for (notice in notices) {
                        if (!entry.seenNoticeIds.add(notice.id)) continue
                        entry.groupNoticeItems.add(CompanionInboxItem.GroupNoticeItem(notice))
                        if (entry.groupNoticeItems.size > MAX_INBOX_ITEMS_PER_ALT) {
                            val _ = entry.groupNoticeItems.removeAt(0)
                        }
                        if (!isAltActivelyViewed(entry.accountScope)) {
                            entry.unreadCount += 1
                        }
                        newlyArrived.add(notice)
                        mutated = true
                    }
                }
                if (mutated) {
                    publishSnapshot()
                    for (notice in newlyArrived) {
                        deliverIfCurrent(entry) {
                            listener.onCompanionGroupNotice(
                                accountScope = entry.accountScope,
                                residentName = entry.profile.residentName,
                                notice = notice,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun deliverIfCurrent(entry: ManagedCompanion, deliver: () -> Unit) {
        synchronized(eventDeliveryLock) {
            if (!synchronized(lock) { companions[entry.accountScope] === entry }) return
            deliver()
        }
    }

    private fun publishSnapshot() {
        val snapshot: List<CompanionAltState>
        val activeCount: Int
        synchronized(lock) {
            snapshot = companions.values.map { it.toSnapshot() }
            activeCount = companions.values.count {
                it.connectionState == ConnectionState.CONNECTED ||
                    it.connectionState == ConnectionState.CONNECTING ||
                    it.connectionState == ConnectionState.RECONNECTING
            }
        }
        _companionAlts.value = snapshot
        listener.onCompanionStateChanged(activeCount)
    }

    companion object {
        /** Hard cap on concurrent headless companion alt sessions to bound battery, RAM, and login rates. */
        const val MAX_COMPANION_SESSIONS: Int = 2

        /** Maximum retained unified inbox items per companion alt. */
        const val MAX_INBOX_ITEMS_PER_ALT: Int = 100

        /** Fixed per-category deduplication set bound (4x [MAX_INBOX_ITEMS_PER_ALT]) to prevent unbounded heap growth. */
        const val MAX_SEEN_IDS_PER_CATEGORY: Int = MAX_INBOX_ITEMS_PER_ALT * 4

        /**
         * Creates a low-power headless [ViewerSession] with 3D/mesh/texture caches disabled and
         * [BackgroundPowerProfile] background heartbeat intervals applied from startup.
         */
        fun createHeadlessCompanionSession(
            http: Http,
            eventQueueHttp: Http = http,
            scope: CoroutineScope,
            endpointPolicy: EndpointPolicy,
            networkMonitor: NetworkMonitor? = null,
            monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
            clock: () -> Long = System::currentTimeMillis,
            isGroupMuted: (UUID) -> Boolean = { false },
        ): ViewerSession = ViewerSession(
            http = http,
            scope = scope,
            clock = clock,
            watchdogIntervalMs = BackgroundPowerProfile.BACKGROUND_WATCHDOG_INTERVAL_MS,
            parcelMediaAutoPlayEnabled = { false },
            tentativeAutoPlay = { false },
            mirrorScriptDebugToLocalChat = { false },
            gesturesEnabled = { false },
            assetDiskCache = null,
            textureDiskCache = null,
            networkMonitor = networkMonitor,
            monotonicClock = monotonicClock,
            pingIntervalMs = BackgroundPowerProfile.BACKGROUND_CIRCUIT_PING_SILENCE_MS,
            backgroundPauseDelayMs = 0L,
            foregroundIdleUpdateIntervalMs = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
            backgroundIdleUpdateIntervalMs = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
            agentUpdateIdleIntervalMs = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
            agentUpdatePausedIntervalMs = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
            isGroupMuted = isGroupMuted,
            endpointPolicy = endpointPolicy,
            deviceTier = DeviceTier.CONSTRAINED,
            eventQueueHttp = eventQueueHttp,
            studioLocalAssets = null,
        )
    }
}
