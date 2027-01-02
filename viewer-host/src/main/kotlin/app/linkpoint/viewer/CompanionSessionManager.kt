package app.linkpoint.viewer

import android.os.SystemClock
import android.util.Log
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.RlvaImGate
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.login.LoginRetryClassifier
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.net.Socks5ProxyEndpoint
import app.linkpoint.core.trimLocalMeshes
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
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
 * Ephemeral credentials fetched per companion auto-reconnect attempt from Keystore-backed storage.
 * Never retained on [CompanionSessionManager] entries across backoff intervals.
 */
data class CompanionReconnectCredentials(
    val grid: Grid,
    val password: String,
    val mfaHash: String,
    val tosAccepted: Boolean,
) {
    override fun toString(): String = "CompanionReconnectCredentials(grid=${grid.key}, password=<redacted>, mfaHash=<redacted>, tosAccepted=$tosAccepted)"
}

/** Canonical account scope derived from the actual bound endpoint, not a mutable grid alias. */
internal fun companionCanonicalAccountScope(grid: Grid, residentName: String): String {
    val gridScope = GridCacheKey.fromGrid(grid)
    return "${gridScope}_${AccountKey.of(gridScope, residentName)}"
}

/** Metadata-only refreshes are harmless; endpoint, security policy and terms changes are not. */
internal fun sameCompanionGridEndpoint(expected: Grid, current: Grid): Boolean = expected.key.equals(current.key, ignoreCase = true) &&
    expected.loginUrl == current.loginUrl &&
    expected.kind == current.kind &&
    expected.allowCleartextCaps == current.allowCleartextCaps &&
    expected.allowInsecureTls == current.allowInsecureTls &&
    expected.tlsFingerprintSha256 == current.tlsFingerprintSha256 &&
    expected.termsUrl == current.termsUrl

/** Reason a companion alt stopped reconnecting and requires manual user attention. */
enum class CompanionDisconnectReason {
    /** Bounded auto-reconnect exhausted all retry attempts. */
    RETRY_EXHAUSTED,

    /** Grid demanded a multi-factor authentication code or rejected the MFA token. */
    MFA_REQUIRED,

    /** Grid permanently refused login credentials, ToS, account status, or viewer version. */
    AUTH_REFUSED,

    /** Simulator kicked the companion session. */
    KICKED,
}

/**
 * Resolves the aggregate [AutoReconnectState] across multiple controllers (e.g. primary and
 * companions), prioritizing [AutoReconnectState.Scheduled] with the earliest monotonic
 * `scheduledDeadlineElapsedMs` (falling back to `delayMs` when deadlines are absent) so
 * alarm scheduling always fires for the next due backoff attempt.
 */
fun resolveEffectiveAutoReconnectState(
    states: Iterable<AutoReconnectState>,
): AutoReconnectState {
    var earliestScheduled: AutoReconnectState.Scheduled? = null
    var attempting: AutoReconnectState.Attempting? = null
    var waitingForNetwork: AutoReconnectState.WaitingForNetwork? = null
    for (state in states) {
        when (state) {
            is AutoReconnectState.Scheduled -> {
                if (earliestScheduled == null || isEarlierScheduled(state, earliestScheduled)) {
                    earliestScheduled = state
                }
            }

            is AutoReconnectState.Attempting -> {
                if (attempting == null) attempting = state
            }

            is AutoReconnectState.WaitingForNetwork -> {
                if (waitingForNetwork == null) waitingForNetwork = state
            }

            AutoReconnectState.Idle,
            is AutoReconnectState.Exhausted,
            -> Unit
        }
    }
    return earliestScheduled ?: attempting ?: waitingForNetwork ?: AutoReconnectState.Idle
}

private fun isEarlierScheduled(
    candidate: AutoReconnectState.Scheduled,
    current: AutoReconnectState.Scheduled,
): Boolean {
    val candidateDeadline = candidate.scheduledDeadlineElapsedMs
    val currentDeadline = current.scheduledDeadlineElapsedMs
    if (candidateDeadline != null && currentDeadline != null) {
        return candidateDeadline < currentDeadline ||
            (candidateDeadline == currentDeadline && candidate.delayMs < current.delayMs)
    }
    return candidate.delayMs < current.delayMs
}

fun resolveEffectiveAutoReconnectState(
    primaryState: AutoReconnectState,
    companionState: AutoReconnectState = AutoReconnectState.Idle,
): AutoReconnectState = resolveEffectiveAutoReconnectState(listOf(primaryState, companionState))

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

    fun onCompanionReconnectStopped(
        accountScope: String,
        residentName: String,
        reason: CompanionDisconnectReason,
        detail: String? = null,
    ) {}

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
    private val rebindActiveTransportAction: suspend (ViewerSession) -> Boolean = { session ->
        session.rebindActiveTransport()
    },
    private val networkMonitor: NetworkMonitor = BasicNetworkMonitor(),
    private val autoReconnectEnabledProvider: () -> Boolean = { true },
    private val credentialsProvider: (SavedAccountProfile) -> CompanionReconnectCredentials? = { null },
    private val withWakeLock: suspend (
        reason: String,
        block: suspend () -> ReconnectAttemptResult,
    ) -> ReconnectAttemptResult = { _, block -> block() },
    private val connectAction: suspend (
        session: ViewerSession,
        result: LoginResult,
        grid: Grid,
        isAutoReconnect: Boolean,
    ) -> Unit = { session, result, grid, isAutoReconnect ->
        session.connect(result, grid = grid, isAutoReconnect = isAutoReconnect)
    },
    private val reconnectMaxAttempts: Int = DEFAULT_RECONNECT_MAX_ATTEMPTS,
    private val reconnectBaseDelayMs: Long = DEFAULT_RECONNECT_BASE_DELAY_MS,
    private val reconnectMaxDelayMs: Long = DEFAULT_RECONNECT_MAX_DELAY_MS,
    private val reconnectDelayCalculator: ((attempt: Int) -> Long)? = null,
    private val monotonicClock: () -> Long = SystemClock::elapsedRealtime,
    private val logoutAction: suspend (ViewerSession) -> Unit = { session ->
        session.logout()
    },
    private val activePrimaryCanonicalAccountScope: () -> String = { "" },
    private val formatException: (Throwable) -> String = { DEFAULT_COMPANION_ERROR_MESSAGE },
) {
    class BoundedDeduplicationSet<T>(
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
        val boundGrid: Grid,
        val canonicalAccountScope: String,
        val sessionScope: CoroutineScope,
        val session: ViewerSession,
        val autoReconnectController: AutoReconnectController,
        var connectJob: Job? = null,
        var connectionState: ConnectionState = ConnectionState.CONNECTING,
        var armedForAutoReconnect: Boolean = false,
        var userDisconnected: Boolean = false,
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
        var gridKey: String = profile.gridKey.trim().lowercase(Locale.US)
        var gridCacheKey: String = GridCacheKey.fromIdentity(profile.gridKey)

        fun effectiveConnectionState(): ConnectionState = if (connectionState == ConnectionState.DISCONNECTED && autoReconnectController.isActive) {
            ConnectionState.RECONNECTING
        } else {
            connectionState
        }

        fun isActiveOrReconnecting(): Boolean {
            val state = effectiveConnectionState()
            return state == ConnectionState.CONNECTED ||
                state == ConnectionState.CONNECTING ||
                state == ConnectionState.RECONNECTING ||
                autoReconnectController.isActive
        }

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
                connectionState = effectiveConnectionState(),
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

    private val _companionAutoReconnectState = MutableStateFlow<AutoReconnectState>(AutoReconnectState.Idle)

    /** Aggregate auto-reconnect state across managed companion alts (earliest scheduled delay first). */
    val companionAutoReconnectState: StateFlow<AutoReconnectState> = _companionAutoReconnectState.asStateFlow()

    /** Effective concurrent companion session cap for the current device tier (1..[MAX_COMPANION_SESSIONS]). */
    fun maxCompanionSessions(): Int = maxCompanionSessionsProvider().coerceIn(1, MAX_COMPANION_SESSIONS)

    /** Number of active, connecting, or auto-reconnecting companion sessions (0..[MAX_COMPANION_SESSIONS]). */
    fun activeSessionCount(): Int = synchronized(lock) {
        companions.values.count {
            val state = it.effectiveConnectionState()
            state == ConnectionState.CONNECTED ||
                state == ConnectionState.CONNECTING ||
                state == ConnectionState.RECONNECTING
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun registerCompanionForTesting(
        accountScope: String,
        profile: SavedAccountProfile,
        gridLabel: String,
        boundGrid: Grid,
        canonicalAccountScope: String,
        sessionScope: CoroutineScope,
        session: ViewerSession,
        autoReconnectController: AutoReconnectController,
        connectionState: ConnectionState = ConnectionState.CONNECTED,
    ) {
        val entry = ManagedCompanion(
            accountScope = accountScope,
            profile = profile,
            gridLabel = gridLabel,
            boundGrid = boundGrid,
            canonicalAccountScope = canonicalAccountScope,
            sessionScope = sessionScope,
            session = session,
            autoReconnectController = autoReconnectController,
            connectionState = connectionState,
        )
        synchronized(lock) {
            companions[accountScope] = entry
        }
        attachSessionObservers(entry)
        publishSnapshot()
    }

    /** True while at least one companion session is connected, connecting, or reconnecting. */
    fun hasActiveCompanionSessions(): Boolean = activeSessionCount() > 0

    /** True while at least one companion session has an active [AutoReconnectController] loop. */
    fun hasActiveAutoReconnect(): Boolean = synchronized(lock) {
        companions.values.any { it.autoReconnectController.isActive }
    }

    /** True while any companion session is active or auto-reconnecting on [gridKey] or [gridCacheKey]. */
    fun hasActiveOrReconnectingSessionForGrid(
        gridKey: String,
        gridCacheKey: String,
    ): Boolean {
        val normalizedGridKey = gridKey.trim().lowercase(Locale.US)
        val normalizedCacheKey = gridCacheKey.trim()
        return synchronized(lock) {
            companions.values.any { entry ->
                entry.isActiveOrReconnecting() &&
                    (
                        (normalizedGridKey.isNotEmpty() && entry.gridKey == normalizedGridKey) ||
                            (normalizedCacheKey.isNotEmpty() && entry.gridCacheKey == normalizedCacheKey)
                        )
            }
        }
    }

    /** True while any companion session is active or auto-reconnecting on [gridCacheKey]. */
    fun hasActiveOrReconnectingCacheKey(gridCacheKey: String): Boolean {
        val normalizedCacheKey = gridCacheKey.trim()
        if (normalizedCacheKey.isEmpty()) return false
        return synchronized(lock) {
            companions.values.any { entry ->
                entry.isActiveOrReconnecting() && entry.gridCacheKey == normalizedCacheKey
            }
        }
    }

    /** Wakes any companion [AutoReconnectController] currently waiting in a scheduled backoff delay. */
    fun wakeScheduledAutoReconnects() {
        val controllers = synchronized(lock) {
            companions.values.map { it.autoReconnectController }
        }
        for (controller in controllers) {
            controller.wakeScheduledBackoff()
        }
    }

    /**
     * Wakes due scheduled companion [AutoReconnectController] backoffs (whose
     * `scheduledDeadlineElapsedMs` has elapsed) concurrently and awaits exit from `Scheduled` up
     * to [timeoutMs], leaving controllers with remaining backoff time in `Scheduled`. Refreshes
     * [companionAutoReconnectState] synchronously before returning so callers immediately observe
     * woken state transitions. Returns `true` if at least one companion woke.
     */
    suspend fun wakeScheduledAutoReconnectsAndAwait(
        timeoutMs: Long = AutoReconnectController.DEFAULT_WAKE_AWAIT_TIMEOUT_MS,
    ): Boolean {
        val controllers = synchronized(lock) {
            companions.values.map { it.autoReconnectController }
        }
        if (controllers.isEmpty()) {
            updateAggregateAutoReconnectState()
            return false
        }
        return try {
            coroutineScope {
                controllers.map { controller ->
                    async {
                        try {
                            controller.wakeScheduledBackoffAndAwait(timeoutMs = timeoutMs)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            false
                        }
                    }
                }.awaitAll().any { it }
            }
        } finally {
            updateAggregateAutoReconnectState()
        }
    }

    /** Cancels all active companion auto-reconnect loops (e.g. when the user disables auto-reconnect). */
    fun cancelAllAutoReconnects() {
        val hadActive = synchronized(lock) {
            var cancelled = false
            for (entry in companions.values) {
                if (entry.autoReconnectController.isActive) {
                    cancelled = true
                }
                entry.armedForAutoReconnect = false
                entry.autoReconnectController.cancel()
            }
            cancelled
        }
        updateAggregateAutoReconnectState()
        if (hadActive) {
            publishSnapshot()
        }
    }

    /**
     * Aggregate connection state across all tracked companion sessions, prioritized as
     * [ConnectionState.CONNECTED] > [ConnectionState.RECONNECTING] > [ConnectionState.CONNECTING] >
     * [ConnectionState.DISCONNECTED].
     */
    fun effectiveConnectionState(): ConnectionState = synchronized(lock) {
        var sawReconnecting = false
        var sawConnecting = false
        for (entry in companions.values) {
            when (entry.effectiveConnectionState()) {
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
            val state = it.effectiveConnectionState()
            state == ConnectionState.CONNECTING ||
                state == ConnectionState.RECONNECTING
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

    /** True when any managed companion session is [ConnectionState.CONNECTED] or [ConnectionState.RECONNECTING]. */
    internal fun hasActiveTransportSessions(): Boolean = synchronized(lock) {
        companions.values.any {
            it.connectionState == ConnectionState.CONNECTED ||
                it.connectionState == ConnectionState.RECONNECTING
        }
    }

    /**
     * Fans out active UDP/HTTP transport rebinding concurrently across all
     * [ConnectionState.CONNECTED] or [ConnectionState.RECONNECTING] companion sessions.
     * Returns `true` when there are no eligible companions or every eligible companion rebinds
     * successfully, and `false` if any eligible companion fails to rebind.
     */
    suspend fun rebindActiveTransport(): Boolean {
        val eligibleSessions = synchronized(lock) {
            companions.values
                .filter {
                    it.connectionState == ConnectionState.CONNECTED ||
                        it.connectionState == ConnectionState.RECONNECTING
                }
                .map { it.session }
        }
        if (eligibleSessions.isEmpty()) return true
        return coroutineScope {
            eligibleSessions.map { session ->
                async {
                    try {
                        rebindActiveTransportAction(session)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Isolate per-companion rebind failures so sibling sessions still attempt rebinding.
                        false
                    }
                }
            }.awaitAll().all { it }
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
        val canonicalScope = companionCanonicalAccountScope(grid, profile.residentName)
        if (matchesPrimaryAccount(accountScope, canonicalScope)) {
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
                val duplicate = companions.values.firstOrNull {
                    it.accountScope == accountScope || it.canonicalAccountScope == canonicalScope
                }
                if (duplicate != null) {
                    return CompanionStartResult.AlreadyActive(duplicate.accountScope)
                }
                if (companions.size >= maxSessions) {
                    return CompanionStartResult.LimitReached
                }
                val sessionScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
                val gridPolicy = endpointPolicyForGrid(grid)
                val companionSession = sessionFactory(grid, accountScope, gridPolicy, sessionScope)
                companionSession.setForeground(false)
                val autoReconnectController = AutoReconnectController(
                    scope = sessionScope,
                    networkMonitor = networkMonitor,
                    maxAttempts = reconnectMaxAttempts,
                    baseDelayMs = reconnectBaseDelayMs,
                    maxDelayMs = reconnectMaxDelayMs,
                    delayCalculator = reconnectDelayCalculator,
                    monotonicClock = monotonicClock,
                )
                entry = ManagedCompanion(
                    accountScope = accountScope,
                    profile = profile,
                    gridLabel = grid.label,
                    boundGrid = grid,
                    canonicalAccountScope = canonicalScope,
                    sessionScope = sessionScope,
                    session = companionSession,
                    autoReconnectController = autoReconnectController,
                ).apply {
                    gridKey = grid.key.trim().lowercase(Locale.US)
                    gridCacheKey = GridCacheKey.fromGrid(grid)
                }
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
        val canonicalScope = companionCanonicalAccountScope(grid, profile.residentName)
        if (matchesPrimaryAccount(accountScope, canonicalScope)) {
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
            // Do not repurpose a retained session/transport/inbox for a replacement endpoint.
            if (!sameCompanionGridEndpoint(existing.boundGrid, grid)) {
                return CompanionStartResult.MissingSavedPassword
            }
            if (existing.connectionState != ConnectionState.DISCONNECTED && !existing.autoReconnectController.isActive) {
                return CompanionStartResult.AlreadyActive(accountScope)
            }
            existing.autoReconnectController.cancel()
            existing.autoReconnectController.resetIfExhausted()
            existing.armedForAutoReconnect = false
            existing.connectJob?.cancel()
            existing.connectJob = null
            existing.gridKey = grid.key.trim().lowercase(Locale.US)
            existing.gridCacheKey = GridCacheKey.fromGrid(grid)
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

        updateAggregateAutoReconnectState()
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
            connectAction(entry.session, result, grid, false)
            entry.session.completePendingBackgroundPause()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val _ = runCatching {
                Log.w("CompanionSession", "Companion login failed for ${entry.accountScope} (${t::class.java.simpleName}): ${t.message}", t)
            }
            synchronized(lock) {
                if (companions[entry.accountScope] === entry) {
                    entry.connectionState = ConnectionState.DISCONNECTED
                    entry.errorMessage = formatException(t)
                }
            }
            publishSnapshot()
        }
    }

    private fun matchesPrimaryAccount(accountScope: String, canonicalScope: String): Boolean {
        val primaryScope = activePrimaryAccountScope()
        if (primaryScope.isNotEmpty() &&
            (canonicalScope.equals(primaryScope, ignoreCase = true) || accountScope.equals(primaryScope, ignoreCase = true))
        ) {
            return true
        }
        val primaryCanonical = activePrimaryCanonicalAccountScope()
        return primaryCanonical.isNotEmpty() &&
            (canonicalScope.equals(primaryCanonical, ignoreCase = true) || accountScope.equals(primaryCanonical, ignoreCase = true))
    }

    private fun canAutoReconnectEntry(entry: ManagedCompanion): Boolean = autoReconnectEnabledProvider() &&
        !matchesPrimaryAccount(entry.accountScope, entry.canonicalAccountScope) &&
        synchronized(lock) {
            companions[entry.accountScope] === entry && !entry.userDisconnected && entry.armedForAutoReconnect
        }

    private fun scheduleCompanionAutoReconnect(entry: ManagedCompanion) {
        if (!canAutoReconnectEntry(entry)) return
        val initialCreds = credentialsProvider(entry.profile) ?: return
        if (!areCredentialsEligible(initialCreds) || !sameCompanionGridEndpoint(entry.boundGrid, initialCreds.grid)) return
        val _ = entry.autoReconnectController.start(
            shouldContinue = {
                canAutoReconnectEntry(entry) &&
                    synchronized(lock) { entry.connectionState != ConnectionState.CONNECTED }
            },
            attemptReconnect = {
                if (!canAutoReconnectEntry(entry)) {
                    return@start ReconnectAttemptResult.ABORT
                }
                if (entry.session.state.value == ConnectionState.CONNECTED) {
                    return@start ReconnectAttemptResult.CONNECTED
                }
                val creds = credentialsProvider(entry.profile)
                if (creds == null || !areCredentialsEligible(creds) || !sameCompanionGridEndpoint(entry.boundGrid, creds.grid)) {
                    synchronized(lock) {
                        if (companions[entry.accountScope] === entry) {
                            entry.connectionState = ConnectionState.DISCONNECTED
                            entry.armedForAutoReconnect = false
                        }
                    }
                    publishSnapshot()
                    return@start ReconnectAttemptResult.ABORT
                }
                synchronized(lock) {
                    if (companions[entry.accountScope] === entry) {
                        entry.connectionState = ConnectionState.RECONNECTING
                        entry.errorMessage = null
                    }
                }
                publishSnapshot()
                withWakeLock(COMPANION_AUTO_RECONNECT_WAKE_LOCK_REASON) {
                    try {
                        currentCoroutineContext().ensureActive()
                        val freshCreds = credentialsProvider(entry.profile)
                        if (!canAutoReconnectEntry(entry) || freshCreds == null || !areCredentialsEligible(freshCreds) ||
                            !sameCompanionGridEndpoint(entry.boundGrid, freshCreds.grid)
                        ) {
                            return@withWakeLock ReconnectAttemptResult.ABORT
                        }
                        val gridPolicy = endpointPolicyForGrid(entry.boundGrid)
                        val result = loginAction(
                            entry.boundGrid,
                            entry.profile,
                            freshCreds.password,
                            freshCreds.mfaHash,
                            gridPolicy,
                        )
                        currentCoroutineContext().ensureActive()
                        val latestGrid = credentialsProvider(entry.profile)?.grid
                        if (!canAutoReconnectEntry(entry) || latestGrid == null || !sameCompanionGridEndpoint(entry.boundGrid, latestGrid)) {
                            return@withWakeLock ReconnectAttemptResult.ABORT
                        }
                        connectAction(entry.session, result, entry.boundGrid, true)
                        entry.session.completePendingBackgroundPause()
                        synchronized(lock) {
                            if (companions[entry.accountScope] === entry) {
                                entry.errorMessage = null
                            }
                        }
                        ReconnectAttemptResult.CONNECTED
                    } catch (e: CancellationException) {
                        throw e
                    } catch (failure: LoginFailure) {
                        val _ = runCatching {
                            Log.w(
                                "CompanionSession",
                                "Companion auto-reconnect login refused for ${entry.accountScope} (${failure.code}): ${failure.debugMessage}",
                                failure,
                            )
                        }
                        val decision = LoginRetryClassifier.classify(failure.code)
                        val msg = failure.gridMessage?.takeIf { it.isNotBlank() }
                            ?: formatException(failure)
                        synchronized(lock) {
                            if (companions[entry.accountScope] === entry) {
                                entry.connectionState = ConnectionState.DISCONNECTED
                                entry.errorMessage = msg
                                if (decision == ReconnectAttemptResult.ABORT) {
                                    entry.armedForAutoReconnect = false
                                }
                            }
                        }
                        publishSnapshot()
                        if (decision == ReconnectAttemptResult.ABORT) {
                            val normalizedCode = failure.code.trim().lowercase()
                            val reason = if (
                                failure.mfaRequired ||
                                normalizedCode == "mfa_required" ||
                                normalizedCode == "mfa_failed"
                            ) {
                                CompanionDisconnectReason.MFA_REQUIRED
                            } else {
                                CompanionDisconnectReason.AUTH_REFUSED
                            }
                            listener.onCompanionReconnectStopped(
                                accountScope = entry.accountScope,
                                residentName = entry.profile.residentName,
                                reason = reason,
                                detail = msg,
                            )
                        }
                        decision
                    } catch (t: Throwable) {
                        val _ = runCatching {
                            Log.w(
                                "CompanionSession",
                                "Companion auto-reconnect failed for ${entry.accountScope} (${t::class.java.simpleName}): ${t.message}",
                                t,
                            )
                        }
                        val msg = formatException(t)
                        synchronized(lock) {
                            if (companions[entry.accountScope] === entry) {
                                entry.connectionState = ConnectionState.DISCONNECTED
                                entry.errorMessage = msg
                            }
                        }
                        publishSnapshot()
                        ReconnectAttemptResult.RETRY
                    }
                }
            },
            onExhausted = {
                val detail = synchronized(lock) {
                    if (companions[entry.accountScope] === entry) {
                        entry.connectionState = ConnectionState.DISCONNECTED
                        entry.armedForAutoReconnect = false
                        entry.errorMessage
                    } else {
                        null
                    }
                }
                updateAggregateAutoReconnectState()
                publishSnapshot()
                listener.onCompanionReconnectStopped(
                    accountScope = entry.accountScope,
                    residentName = entry.profile.residentName,
                    reason = CompanionDisconnectReason.RETRY_EXHAUSTED,
                    detail = detail,
                )
            },
        )
    }

    private fun areCredentialsEligible(creds: CompanionReconnectCredentials): Boolean {
        val isLocalGrid = creds.grid.key == Grid.LOCAL.key
        if (isLocalGrid) return true
        return creds.tosAccepted && creds.password.isNotBlank()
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
            val resolvedPeerName = peerName?.takeIf { it.isNotBlank() } ?: entry.session.knownName(peerId)
            if (!RlvaImGate.canSendIm(entry.session.rlva, peerId, resolvedPeerName)) return@synchronized null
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

    /** Wait for every matching canonical or legacy-identity companion session to stop before primary sign-in. */
    suspend fun disconnectCompanionForPrimaryAccount(
        canonicalScope: String,
        accountScope: String? = null,
    ) {
        val matches = synchronized(lock) {
            companions.values.filter {
                it.canonicalAccountScope.equals(canonicalScope, ignoreCase = true) ||
                    (accountScope != null && it.accountScope.equals(accountScope, ignoreCase = true))
            }
        }
        for (entry in matches) {
            disconnectCompanion(entry.accountScope)
            // Do not dispatch primary login while a cancelled companion login is still running.
            entry.sessionScope.coroutineContext[Job]?.join()
        }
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
                companions.remove(accountScope)?.also { removed ->
                    removed.userDisconnected = true
                    removed.armedForAutoReconnect = false
                    removed.autoReconnectController.cancel()
                }
            } ?: return
            updateAggregateAutoReconnectState()
            listener.onCompanionSessionDetached(accountScope)
            publishSnapshot()
            detached
        }
        finishDisconnect(entry)
    }

    /** Finish tearing down an entry that has already been removed and reported detached. */
    private suspend fun finishDisconnect(entry: ManagedCompanion) {
        entry.connectJob?.cancel()
        logoutAndCancelSession(entry)
    }

    /** Disconnects all active companion sessions concurrently so teardown completes within one logout window. */
    suspend fun disconnectAll() {
        val entries = synchronized(lock) {
            if (companions.isEmpty()) return@synchronized emptyList()
            val removed = companions.values.toList()
            companions.clear()
            for (entry in removed) {
                entry.userDisconnected = true
                entry.armedForAutoReconnect = false
                entry.autoReconnectController.cancel()
            }
            removed
        }
        if (entries.isEmpty()) return
        updateAggregateAutoReconnectState()
        publishSnapshot()
        for (entry in entries) {
            listener.onCompanionSessionDetached(entry.accountScope)
            entry.connectJob?.cancel()
        }
        coroutineScope {
            for (entry in entries) {
                val _ = launch {
                    logoutAndCancelSession(entry)
                }
            }
        }
    }

    private suspend fun logoutAndCancelSession(entry: ManagedCompanion) {
        try {
            logoutAction(entry.session)
        } catch (e: CancellationException) {
            entry.sessionScope.cancel()
            throw e
        } catch (_: Throwable) {
            // Best-effort logout during teardown; ensure scope cancellation still runs.
        } finally {
            entry.sessionScope.cancel()
        }
    }

    /**
     * Trims memory held by active companion [ViewerSession] instances according to [tier].
     *
     * On [MemoryTrimTier.MODERATE] and [MemoryTrimTier.NORMAL], companions stay connected while
     * trimming navigation, inventory, and local-texture caches (and on [MemoryTrimTier.NORMAL],
     * also performing tier-aware settings-asset and recent avatar animation trims). On
     * [MemoryTrimTier.AGGRESSIVE], excess companions beyond [maxCompanionSessions] and non-viewed
     * companions on [DeviceTier.CONSTRAINED] devices are cleanly disconnected on [parentScope] via
     * [disconnectCompanionForTrim], which rechecks the selected session identity and the
     * current aggressive policy before disconnecting, while retained companions perform aggressive
     * settings-asset and recent avatar animation trims.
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
            entry.session.trimLegacyBakeCache()
            val _ = entry.session.trimLocalMeshes(aggressive = aggressive)
            if (tier != MemoryTrimTier.MODERATE) {
                entry.session.settingsAssets.trimMemory(tier)
                entry.session.scene.trimRecentAvatarAnimations()
            }
        }

        if (scopesToDisconnect.isNotEmpty()) {
            // Capture the exact entries selected by this trim. The delayed disconnect
            // rechecks identity and current policy, so a replacement session for the
            // same account (or a session that has become viewed / no longer excess)
            // is never disconnected by a stale trim.
            val candidates = snapshot.filter { it.accountScope in scopesToDisconnect }
            val _ = parentScope.launch {
                for (candidate in candidates) {
                    disconnectCompanionForTrim(candidate)
                }
            }
        }
    }

    /** Update the in-memory settings asset cache ceiling across all active companion sessions. */
    fun updateSettingsAssetCacheLimits(maxCachedBytes: Long) {
        val snapshot = synchronized(lock) { companions.values.toList() }
        for (entry in snapshot) {
            entry.session.settingsAssets.updateCacheLimits(maxCachedBytes)
        }
    }

    /** Recheck current policy and remove only the exact lifetime selected by the trim. */
    private suspend fun disconnectCompanionForTrim(candidate: ManagedCompanion) {
        val entry = synchronized(eventDeliveryLock) {
            val detached = synchronized(lock) {
                if (companions[candidate.accountScope] !== candidate) return@synchronized null
                val currentScopes = selectScopesToDisconnectOnAggressive(
                    entries = companions.values.toList(),
                    cap = maxCompanionSessions(),
                    isConstrained = deviceTierProvider() == DeviceTier.CONSTRAINED,
                )
                if (candidate.accountScope !in currentScopes) return@synchronized null
                companions.remove(candidate.accountScope)?.also { removed ->
                    removed.userDisconnected = true
                    removed.armedForAutoReconnect = false
                    removed.autoReconnectController.cancel()
                }
            } ?: return
            updateAggregateAutoReconnectState()
            listener.onCompanionSessionDetached(candidate.accountScope)
            publishSnapshot()
            detached
        }
        finishDisconnect(entry)
    }

    /**
     * Enforces the current [maxCompanionSessions] cap (e.g., after a runtime device-tier
     * downgrade). Actively viewed companion sessions are retained first; excess companions are
     * marked user-disconnected with auto-reconnect cancelled and cleanly disconnected on
     * [parentScope].
     */
    fun enforceSessionLimit() {
        val cap = maxCompanionSessions()
        val snapshot = synchronized(lock) { companions.values.toList() }
        if (snapshot.size <= cap) return
        val prioritized = snapshot.sortedByDescending { isAltActivelyViewed(it.accountScope) }
        val scopesToDisconnect = LinkedHashSet<String>()
        for (index in cap until prioritized.size) {
            val _ = scopesToDisconnect.add(prioritized[index].accountScope)
        }
        if (scopesToDisconnect.isNotEmpty()) {
            disconnectExcessScopes(scopesToDisconnect)
        }
    }

    private fun disconnectExcessScopes(scopesToDisconnect: Set<String>) {
        synchronized(lock) {
            for (scopeKey in scopesToDisconnect) {
                companions[scopeKey]?.let { entry ->
                    entry.userDisconnected = true
                    entry.armedForAutoReconnect = false
                    entry.autoReconnectController.cancel()
                }
            }
        }
        updateAggregateAutoReconnectState()
        val _ = parentScope.launch {
            for (scopeKey in scopesToDisconnect) {
                disconnectCompanion(scopeKey)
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
            var firstEmission = true
            entry.autoReconnectController.state.collect {
                updateAggregateAutoReconnectState()
                if (firstEmission) {
                    firstEmission = false
                } else {
                    publishSnapshot()
                }
            }
        }

        val _ = entry.sessionScope.launch {
            var firstEmission = true
            entry.session.isAgentPaused.collect {
                if (firstEmission) {
                    firstEmission = false
                } else {
                    val shouldPublish = synchronized(lock) {
                        companions[entry.accountScope] === entry &&
                            entry.connectionState == ConnectionState.CONNECTED
                    }
                    if (shouldPublish) {
                        publishSnapshot()
                    }
                }
            }
        }

        val _ = entry.sessionScope.launch {
            entry.session.state.collect { state ->
                var shouldTriggerAutoReconnect = false
                var shouldNotifyKick = false
                var kickDetail: String? = null
                val changed = synchronized(lock) {
                    if (companions[entry.accountScope] !== entry) return@synchronized false
                    val prev = entry.connectionState
                    if (state == ConnectionState.DISCONNECTED &&
                        !entry.armedForAutoReconnect &&
                        (prev == ConnectionState.CONNECTING || prev == ConnectionState.RECONNECTING) &&
                        (entry.connectJob == null || entry.connectJob?.isActive == true)
                    ) {
                        return@synchronized false
                    }
                    entry.connectionState = state
                    if (state == ConnectionState.CONNECTED) {
                        entry.armedForAutoReconnect = true
                        entry.errorMessage = null
                        if (entry.autoReconnectController.state.value !is AutoReconnectState.Attempting) {
                            entry.autoReconnectController.cancel()
                        }
                    } else if (state == ConnectionState.DISCONNECTED &&
                        entry.armedForAutoReconnect &&
                        !entry.userDisconnected &&
                        !entry.autoReconnectController.isActive
                    ) {
                        if (entry.session.lastDisconnectWasKick) {
                            entry.armedForAutoReconnect = false
                            shouldNotifyKick = true
                            kickDetail = entry.errorMessage
                        } else {
                            shouldTriggerAutoReconnect = true
                        }
                    }
                    prev != state
                }
                if (changed) {
                    if (state == ConnectionState.CONNECTED) {
                        entry.session.completePendingBackgroundPause()
                    }
                    if (shouldTriggerAutoReconnect) {
                        scheduleCompanionAutoReconnect(entry)
                    }
                    publishSnapshot()
                    if (shouldNotifyKick) {
                        listener.onCompanionReconnectStopped(
                            accountScope = entry.accountScope,
                            residentName = entry.profile.residentName,
                            reason = CompanionDisconnectReason.KICKED,
                            detail = kickDetail,
                        )
                    }
                }
            }
        }

        val _ = entry.sessionScope.launch {
            var previousLiveTailId: Long? = null
            var historicalPrefixCount = 0
            var firstHistoricalId = Long.MIN_VALUE
            var lastHistoricalId = Long.MIN_VALUE
            entry.session.chat.collect { entries ->
                if (entries.isEmpty()) {
                    previousLiveTailId = null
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

                // 2. Scan the append suffix by previous tail identity, not allocation order.
                previousLiveTailId = entries.forEachLiveChatAfterTail(previousLiveTailId) { chat ->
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

    private fun updateAggregateAutoReconnectState() {
        val aggregate = synchronized(lock) {
            resolveEffectiveAutoReconnectState(companions.values.map { it.autoReconnectController.state.value })
        }
        _companionAutoReconnectState.value = aggregate
    }

    private fun publishSnapshot() {
        val snapshot: List<CompanionAltState>
        val activeCount: Int
        synchronized(lock) {
            snapshot = companions.values.map { it.toSnapshot() }
            activeCount = companions.values.count {
                val state = it.effectiveConnectionState()
                state == ConnectionState.CONNECTED ||
                    state == ConnectionState.CONNECTING ||
                    state == ConnectionState.RECONNECTING
            }
        }
        _companionAlts.value = snapshot
        listener.onCompanionStateChanged(activeCount)
    }

    companion object {
        /** Hard cap on concurrent headless companion alt sessions to bound battery, RAM, and login rates. */
        const val MAX_COMPANION_SESSIONS: Int = CompanionSessionContracts.MAX_COMPANION_SESSIONS

        /** Maximum retained unified inbox items per companion alt. */
        const val MAX_INBOX_ITEMS_PER_ALT: Int = 100

        /** Fixed per-category deduplication set bound (4x [MAX_INBOX_ITEMS_PER_ALT]) to prevent unbounded heap growth. */
        const val MAX_SEEN_IDS_PER_CATEGORY: Int = MAX_INBOX_ITEMS_PER_ALT * 4

        /** Default bounded exponential-backoff retry cap per companion alt. */
        const val DEFAULT_RECONNECT_MAX_ATTEMPTS: Int = 10

        /** Default initial backoff delay before the first companion auto-reconnect attempt. */
        const val DEFAULT_RECONNECT_BASE_DELAY_MS: Long = 2_000L

        /** Default maximum backoff delay cap between companion auto-reconnect attempts. */
        const val DEFAULT_RECONNECT_MAX_DELAY_MS: Long = 30_000L

        /** Wake lock reason tag for bounded companion login handshake attempts. */
        const val COMPANION_AUTO_RECONNECT_WAKE_LOCK_REASON: String = "companion_auto_reconnect_attempt"

        /** Neutral fallback message used when no localized exception formatter is injected. */
        const val DEFAULT_COMPANION_ERROR_MESSAGE: String = "Something went wrong. Please try again."

        /**
         * Creates a low-power headless [ViewerSession] with 3D/mesh/texture caches disabled,
         * [BackgroundPowerProfile] background heartbeat intervals applied from startup, and an
         * isolated [ErrorRecoveryManager] bound to [networkMonitor] and [scope] for bounded
         * `WATCHDOG` UDP rebind recovery without affecting the primary UI error state.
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
            socks5ProxyProvider: () -> Socks5ProxyEndpoint? = { null },
        ): ViewerSession {
            val resolvedNetworkMonitor = networkMonitor ?: BasicNetworkMonitor()
            val isolatedErrorRecovery = ErrorRecoveryManager(
                networkMonitor = resolvedNetworkMonitor,
                scope = scope,
            )
            return ViewerSession(
                http = http,
                scope = scope,
                socks5ProxyProvider = socks5ProxyProvider,
                clock = clock,
                watchdogIntervalMs = BackgroundPowerProfile.BACKGROUND_WATCHDOG_INTERVAL_MS,
                parcelMediaAutoPlayEnabled = { false },
                tentativeAutoPlay = { false },
                mirrorScriptDebugToLocalChat = { false },
                gesturesEnabled = { false },
                assetDiskCache = null,
                textureDiskCache = null,
                errorRecoveryManager = isolatedErrorRecovery,
                networkMonitor = resolvedNetworkMonitor,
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
}
