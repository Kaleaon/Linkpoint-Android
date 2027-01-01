package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InMemoryNotificationStore
import app.linkpoint.core.model.NotificationStore
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.tools.PresenceNoticeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress

internal const val DEFAULT_TEST_UDP_LINK_REPLY_TIMEOUT_MS: Long = 100L
internal const val DEFAULT_TEST_UDP_FOLDER_FETCH_TIMEOUT_MS: Long = 100L
internal const val DEFAULT_TEST_INVENTORY_OFFER_DELIVERY_TIMEOUT_MS: Long = 100L
internal const val DEFAULT_TEST_LOGOUT_TIMEOUT_MS: Long = 100L
internal const val DEFAULT_TEST_APPEARANCE_BAKE_RETRY_BASE_DELAY_MS: Long = 50L

/**
 * Deterministic fake monotonic clock backed by a [MutableStateFlow] so single-shot suspending
 * delays such as [ViewerSession]'s `backgroundPauseDelay` resume immediately when the clock
 * advances without polling or wall-clock sleeps.
 */
internal class FakeMonotonicClock(initialMs: Long) {
    private val now = MutableStateFlow(initialMs)
    private val waiters = MutableStateFlow(0)
    private val delayInvocationsState = MutableStateFlow(0)
    private val recordedDelaysLock = Any()
    private val recordedDelaysList = mutableListOf<Long>()

    val delayInvocations: Int get() = delayInvocationsState.value
    val activeWaiters: Int get() = waiters.value
    val recordedDelays: List<Long> get() = synchronized(recordedDelaysLock) { recordedDelaysList.toList() }

    fun get(): Long = now.value

    fun set(value: Long) {
        now.value = value
    }

    fun advanceBy(deltaMs: Long) {
        now.update { it + deltaMs }
    }

    suspend fun awaitDelay(delayMs: Long) {
        val deadline = now.value + delayMs
        synchronized(recordedDelaysLock) {
            val _ = recordedDelaysList.add(delayMs)
        }
        delayInvocationsState.update { it + 1 }
        waiters.update { it + 1 }
        try {
            val _ = now.first { it >= deadline }
        } finally {
            waiters.update { it - 1 }
        }
    }

    suspend fun awaitWaiter(timeoutMs: Long = 2_000L) {
        val _ = withTimeout(timeoutMs) {
            waiters.first { it > 0 }
        }
    }

    suspend fun awaitNoWaiters(timeoutMs: Long = 2_000L) {
        val _ = withTimeout(timeoutMs) {
            waiters.first { it == 0 }
        }
    }
}

/**
 * Seeds the live-circuit half of a faked connected session. The paid-upload
 * scope gate (ViewerSessionAssetUploadScope.currentUploadScope) requires
 * CONNECTED + session identity + a non-null circuit, so helpers that fake
 * only agent/session/state/caps now fail requestAssetUploadQuote with
 * "Upload quote requires an active session" before reaching the behaviour
 * under test. The circuit is never started and sends nothing; it exists so
 * the scope identity is real, and it closes when [scope] completes.
 * Idempotent: re-seeding a session that already has a circuit is a no-op.
 */
internal fun ViewerSession.seedActiveUploadCircuitForTest(scope: CoroutineScope) {
    if (circuit != null) return
    val seeded = Circuit(
        scope,
        InetSocketAddress(
            InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)),
            9000,
        ),
        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
    )
    circuit = seeded
    scope.coroutineContext[Job]?.invokeOnCompletion { seeded.close() }
}

/**
 * Shared test factory for [ViewerSession] that defaults to [EndpointPolicy.ALLOW_LOCAL] and short,
 * positive timeouts so non-live `:core` unit tests do not stall for seconds on unmocked UDP replies
 * or logout waits while still avoiding zero-millisecond race flakiness on slower CI runners.
 */
internal fun createTestViewerSession(
    http: Http,
    scope: CoroutineScope,
    circuitFactory: ((CoroutineScope, String, Int) -> Circuit)? = null,
    clock: () -> Long = System::currentTimeMillis,
    monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    handshakeTimeoutMs: Long = 30_000L,
    movementRetryIntervalMs: Long = DEFAULT_MOVEMENT_RETRY_INTERVAL_MS,
    silenceTimeoutMs: Long = 60_000L,
    watchdogIntervalMs: Long = 5_000L,
    pingIntervalMs: Long = 5_000L,
    pingTimeoutMs: Long = 5_000L,
    maxMissedPings: Int = 3,
    assetDiskCache: DiskByteCache? = null,
    networkMonitor: NetworkMonitor? = null,
    errorRecoveryManager: ErrorRecoveryManager? = null,
    teleportTimeoutMs: Long = 45_000L,
    reconnectProbeMs: Long = 3_000L,
    eventQueueBaseBackoffMs: Long = 1_000L,
    backgroundPauseDelayMs: Long = 10_000L,
    foregroundIdleUpdateIntervalMs: Long = 1_000L,
    backgroundIdleUpdateIntervalMs: Long = 2_000L,
    appearanceBakeDebounceMs: Long = AppearanceBakeCoordinator.DEFAULT_DEBOUNCE_MS,
    appearanceBakeRetryBaseDelayMs: Long = DEFAULT_TEST_APPEARANCE_BAKE_RETRY_BASE_DELAY_MS,
    endpointPolicy: EndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
    mapStateFlushWindowMs: Long = MAP_STATE_FLUSH_WINDOW_MS,
    settleDelay: suspend (Long) -> Unit = { delay(it) },
    backgroundPauseDelay: suspend (Long) -> Unit = { delay(it) },
    oneShotAnimationDelay: suspend (Long) -> Unit = { delay(it) },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    logoutTimeoutMs: Long = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
    udpUploadTimeoutMs: Long = app.linkpoint.core.net.UdpAssetUploader.DEFAULT_UPLOAD_TIMEOUT_MS,
    udpLinkReplyTimeoutMs: Long = DEFAULT_TEST_UDP_LINK_REPLY_TIMEOUT_MS,
    udpFolderFetchTimeoutMs: Long = DEFAULT_TEST_UDP_FOLDER_FETCH_TIMEOUT_MS,
    inventoryOfferDeliveryTimeoutMs: Long = DEFAULT_TEST_INVENTORY_OFFER_DELIVERY_TIMEOUT_MS,
    maxMediaFrameQueueBytes: Long = DeviceTierDefaults.forTier(deviceTier).mediaFrameQueueMaxBytes,
    presenceNoticeFormatter: PresenceNoticeFormatter = PresenceNoticeFormatter.Default,
    mirrorScriptDebugToLocalChat: () -> Boolean = { false },
    mirrorObjectChatToLocalChat: () -> Boolean = { true },
    defaultCreationPermissions: () -> DefaultCreationPermissions = { DefaultCreationPermissions.DEFAULT },
    initialChatOutboundOptions: ChatOutboundOptions = ChatOutboundOptions.DEFAULT,
    studioLocalAssets: app.linkpoint.core.image.StudioLocalAssetStore? = null,
    initialLocalMeshMaxTotalBytes: Long? = null,
    notificationStore: NotificationStore = InMemoryNotificationStore(),
): ViewerSession {
    require(udpLinkReplyTimeoutMs > 0L) { "udpLinkReplyTimeoutMs must be positive" }
    require(udpFolderFetchTimeoutMs > 0L) { "udpFolderFetchTimeoutMs must be positive" }
    require(inventoryOfferDeliveryTimeoutMs > 0L) { "inventoryOfferDeliveryTimeoutMs must be positive" }
    require(logoutTimeoutMs > 0L) { "logoutTimeoutMs must be positive" }
    require(appearanceBakeRetryBaseDelayMs > 0L) { "appearanceBakeRetryBaseDelayMs must be positive" }
    return ViewerSession(
        http = http,
        scope = scope,
        circuitFactory = circuitFactory,
        clock = clock,
        monotonicClock = monotonicClock,
        handshakeTimeoutMs = handshakeTimeoutMs,
        movementRetryIntervalMs = movementRetryIntervalMs,
        silenceTimeoutMs = silenceTimeoutMs,
        watchdogIntervalMs = watchdogIntervalMs,
        pingIntervalMs = pingIntervalMs,
        pingTimeoutMs = pingTimeoutMs,
        maxMissedPings = maxMissedPings,
        mirrorScriptDebugToLocalChat = mirrorScriptDebugToLocalChat,
        mirrorObjectChatToLocalChat = mirrorObjectChatToLocalChat,
        defaultCreationPermissions = defaultCreationPermissions,
        assetDiskCache = assetDiskCache,
        networkMonitor = networkMonitor,
        errorRecoveryManager = errorRecoveryManager,
        teleportTimeoutMs = teleportTimeoutMs,
        reconnectProbeMs = reconnectProbeMs,
        eventQueueBaseBackoffMs = eventQueueBaseBackoffMs,
        backgroundPauseDelayMs = backgroundPauseDelayMs,
        foregroundIdleUpdateIntervalMs = foregroundIdleUpdateIntervalMs,
        backgroundIdleUpdateIntervalMs = backgroundIdleUpdateIntervalMs,
        appearanceBakeDebounceMs = appearanceBakeDebounceMs,
        appearanceBakeRetryBaseDelayMs = appearanceBakeRetryBaseDelayMs,
        endpointPolicy = endpointPolicy,
        mapStateFlushWindowMs = mapStateFlushWindowMs,
        settleDelay = settleDelay,
        backgroundPauseDelay = backgroundPauseDelay,
        oneShotAnimationDelay = oneShotAnimationDelay,
        deviceTier = deviceTier,
        maxMediaFrameQueueBytes = maxMediaFrameQueueBytes,
        logoutTimeoutMs = logoutTimeoutMs,
        udpUploadTimeoutMs = udpUploadTimeoutMs,
        presenceNoticeFormatter = presenceNoticeFormatter,
        initialChatOutboundOptions = initialChatOutboundOptions,
        studioLocalAssets = studioLocalAssets,
        initialLocalMeshMaxTotalBytes = initialLocalMeshMaxTotalBytes,
        notificationStore = notificationStore,
    ).apply {
        this.udpLinkReplyTimeoutMs = udpLinkReplyTimeoutMs
        this.udpFolderFetchTimeoutMs = udpFolderFetchTimeoutMs
        this.inventoryOfferDeliveryTimeoutMs = inventoryOfferDeliveryTimeoutMs
    }
}
