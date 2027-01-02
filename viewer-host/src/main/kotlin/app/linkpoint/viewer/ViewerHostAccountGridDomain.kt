package app.linkpoint.viewer

import android.content.Intent
import android.os.SystemClock
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeCache
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.net.evictConnectionPoolOffMainThread
import app.linkpoint.viewer.security.AndroidLoginCredentialGateway
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.LoginCredentialGateway
import app.linkpoint.viewer.security.PendingCredentialSave
import app.linkpoint.viewer.ui.PaymentTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

interface ViewerHostAccountGridDomain {
    fun evictAllHttpIdleConnections()
    fun clearGridHealthProbeCache()
    fun endpointPolicyForGrid(grid: Grid): EndpointPolicy
    val savedPasswordCount: MutableStateFlow<Int>
    val biometricPaymentConfirmEnabled: MutableStateFlow<Boolean>
    val biometricPaymentThresholdLinden: MutableStateFlow<Int>
    val biometricSavedAccountUnlockEnabled: MutableStateFlow<Boolean>
    fun setBiometricPaymentConfirmEnabled(enabled: Boolean)
    fun setBiometricPaymentThresholdLinden(threshold: Int)
    fun setBiometricSavedAccountUnlockEnabled(enabled: Boolean)
    val loginUi: MutableStateFlow<LoginUi>
    var credentialGateway: LoginCredentialGateway
    val credentialAutoPromptAttemptedThisSession: Boolean
    val credentialPromptDismissedThisSession: Boolean
    fun markCredentialAutoPromptAttempted()
    fun markCredentialPromptDismissed()
    val pendingCredentialSave: StateFlow<PendingCredentialSave?>
    fun consumePendingCredentialSave(id: String? = null)
    var logoutJob: kotlinx.coroutines.Job?
    val customGrids: MutableStateFlow<List<Grid>>
    val savedAccounts: MutableStateFlow<List<app.linkpoint.viewer.data.SavedAccountProfile>>
    val lindenLedgerStore: app.linkpoint.viewer.data.LindenLedgerStore
    val lindenLedger: LindenLedgerController
    val eventSessionStore: app.linkpoint.viewer.data.EventSessionStore
    val eventHostDeck: EventHostDeckController
    val autoReconnect: MutableStateFlow<Boolean>
    val autoReconnectState: StateFlow<AutoReconnectState>
    val altMonitorSheetOpen: MutableStateFlow<Boolean>
    fun effectiveConnectionState(): ConnectionState
    fun isReconnectOrLoginActive(): Boolean
    fun isAnySessionActiveOrReconnecting(): Boolean
    fun selectActiveGrid(
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = false,
    )
    fun syncActiveGridSelection(
        clearUntilRelogGroupSnoozes: Boolean = false,
    )
    suspend fun activateGrid(
        gridKey: String? = null,
        clearUntilRelogGroupSnoozes: Boolean = false,
    )
    fun syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Grid
    suspend fun switchActiveGridCacheForResolvedGridLocked(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Boolean
    fun reloadAccountScopedPreferencesFromStore()
    val activeGrid: StateFlow<Grid>
    val observedConnectedForTesting: StateFlow<Boolean>
    val sessionStateCollectorProcessedCountForTesting: StateFlow<Long>
    val paymentTarget: MutableStateFlow<PaymentTarget?>
    val profileTarget: MutableStateFlow<Pair<UUID, String>?>
    val pendingDisconnectedPassPayload: MutableStateFlow<app.linkpoint.core.tools.PairingPayload?>
    val mcpBearerToken: MutableStateFlow<String>
    val mcpRelayToken: MutableStateFlow<String>
    val externalRoutineTriggerToken: MutableStateFlow<String>
    fun cancelLogin()
    fun retryAutoReconnectNow()
    fun cancelAutoReconnect()
    fun clearLoginPrompt()
    fun clearSavedPasswordFor(gridKey: String, name: String)
    fun clearAllSavedPasswords()
    suspend fun <T> withGridCacheLock(action: suspend () -> T): T
    fun trackGridCacheJob(job: Job)
    suspend fun awaitGridCacheIdle()
    fun clearAllGridCaches()
    fun clearGridCache(gridKey: String)
    fun resolveGridDisplayLabel(gridKey: String): String
    fun configureAutoReconnectContextForTesting(grid: Grid, name: String, secret: String)
    fun logout()
    fun disconnectAllSessions()
    fun openProfile(id: UUID, name: String)
    fun openOwnProfile()
    fun dismissProfile()
    fun setDisplayNameFormat(format: app.linkpoint.core.model.DisplayNameFormat)
    fun dismissPendingDisconnectedPassPayload()
    fun dismissPendingInboundTextShare()
    fun dismissPendingInboundActions()
    fun activeDirectReplySessionScope(): ChatSessionScope?
    fun dismissPendingRoutineTrigger()
    fun setAutoReconnect(on: Boolean)
    fun resetMeteredSessionTraffic()
    suspend fun ensureMcpTokensLoaded()
    fun ensureMcpTokensLoadedAsync()
    fun rotateExternalRoutineTriggerToken()
    fun rotateMcpBearerToken()
    fun rotateMcpRelayToken()
    fun applyMcpPermissionProfile(profile: McpPermissionProfile)
    fun startLocalGrid(shareable: Boolean = false)
    fun stopLocalGrid()
    var gridLiveInfoFetcherOverride: (suspend (Grid) -> GridLiveInfo)?
    suspend fun fetchGridLiveInfo(grid: Grid): GridLiveInfo
    val gridHealthSnapshots: StateFlow<Map<String, GridHealthProbeResult>>
    val gridHealthRefreshing: StateFlow<Boolean>
    var gridHealthProberOverride: (suspend (List<Grid>) -> Map<String, GridHealthProbeResult>)?
    suspend fun probeAllSavedOnlineGrids(forceRefresh: Boolean = false): Map<String, GridHealthProbeResult>
    suspend fun probeCustomGridInfo(
        rawUri: String,
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
        tlsFingerprintSha256: String? = null,
    ): ProbedGridInfo
    suspend fun addCustomGrid(
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
        tlsFingerprintSha256: String? = null,
    ): Grid
    suspend fun updateCustomGrid(
        existingKey: String,
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
    ): Grid
    suspend fun refreshCustomGrid(
        existingKey: String,
        rawUri: String? = null,
        customLabel: String? = null,
        allowCleartextCaps: Boolean? = null,
        allowInsecureTls: Boolean? = null,
    ): Grid
    fun finishCustomGridUpdate(
        existingGrid: Grid,
        updatedGrid: Grid,
        updatedList: List<Grid>,
    ): Grid
    fun deleteCustomGrid(key: String)
    fun activeGridAndResident(): Pair<String, String>
    fun activeAccountLabel(): String
    fun updateLindenSpendGuardrails(config: LindenSpendGuardrailConfig)
    fun updateLindenTransactionCategory(noticeId: Long, category: SpendCategory?)
    suspend fun clearLindenLedger()
    var lastAccountCleanupJob: Job?
    fun saveAccountProfile(
        grid: Grid,
        residentName: String,
        startLocation: String = "last",
    ): SavedAccountProfile?
    fun openAltMonitorSheet(accountScope: String? = null)
    fun closeAltMonitorSheet()
    fun switchToSavedAccount(
        profile: SavedAccountProfile,
        biometricVerified: Boolean = false,
    )
}

internal class ViewerHostAccountGridDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostAccountGridDomain {
    private val host: ViewerHost get() = runtime.host
    private val activeGridCacheKey get() = runtime.activeGridCacheKey
    private val activeHttpClients get() = runtime.activeHttpClients
    private val app get() = runtime.app
    private val appInForeground get() = runtime.appInForeground
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val credentialGatewayOverride get() = runtime.credentialGatewayOverride
    private val gridCacheMutex get() = runtime.gridCacheMutex
    private var lindenLedgerStoreRef get() = runtime.lindenLedgerStoreRef
        set(value) {
            runtime.lindenLedgerStoreRef = value
        }
    private var loginJob get() = runtime.loginJob
        set(value) {
            runtime.loginJob = value
        }
    private val meteredTrafficTracker get() = runtime.meteredTrafficTracker
    private val networkMonitor get() = runtime.networkMonitor
    private val networkMonitorOverride get() = runtime.networkMonitorOverride
    private val pendingGridCacheJobs get() = runtime.pendingGridCacheJobs
    private val prefs get() = runtime.prefs
    private var retainedGrid get() = runtime.retainedGrid
        set(value) {
            runtime.retainedGrid = value
        }
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    internal val connectivityObserver: AndroidConnectivityObserver? =
        if (networkMonitorOverride == null) AndroidConnectivityObserver(app, networkMonitor) else null

    override fun evictAllHttpIdleConnections() {
        with(host) {
            val sharedPool = runtime.sharedHttpConnectionPool
            sharedPool?.let(::evictConnectionPoolOffMainThread)
            runtime.evictFallbackHttpPoolIfInitialized()
            for (client in activeHttpClients) {
                if (sharedPool == null || (client as? OkHttpViewerHttp)?.activeConnectionPool !== sharedPool) {
                    client.evictIdleConnections()
                }
            }
        }
    }

    override fun endpointPolicyForGrid(grid: Grid): EndpointPolicy {
        with(host) {
            // Second Life (Agni/Aditi) strictly requires verified HTTPS; never relax cleartext
            // or TLS verification for Linden Lab grids even if a Grid instance carries stale flags.
            if (GridInfoClient.isSecondLifeGrid(grid)) {
                return EndpointPolicy.forGrid(
                    allowsLocal = false,
                    allowCleartextCaps = false,
                    allowInsecureTls = false,
                    tlsFingerprintSha256 = null,
                )
            }
            // Per-grid transport policy: cleartext caps / unverified TLS come only
            // from this grid's explicit opt-ins (Grid.allowCleartextCaps /
            // allowInsecureTls; always false for Agni/Aditi). A custom grid the
            // user opted into cleartext may also live on loopback/LAN addresses
            // (typical self-hosted OpenSim), so local endpoints are allowed for
            // that grid only.
            val allowsLocal = grid.key == Grid.LOCAL.key ||
                (grid.isCustom && grid.allowCleartextCaps) ||
                (
                    grid.isCustom &&
                        EndpointPolicy.isExplicitLocalUrl(grid.loginUrl) &&
                        runCatching { EndpointPolicy.requireHttpsOrLoopback(grid.loginUrl) }.isSuccess
                    )
            return EndpointPolicy.forGrid(
                allowsLocal = allowsLocal,
                allowCleartextCaps = grid.allowCleartextCaps,
                allowInsecureTls = grid.allowInsecureTls,
                tlsFingerprintSha256 = if (grid.isCustom) {
                    EndpointPolicy.normalizeTlsFingerprint(grid.tlsFingerprintSha256)
                } else {
                    null
                },
            )
        }
    }

    override val savedPasswordCount = MutableStateFlow(0)

    override val biometricPaymentConfirmEnabled = MutableStateFlow(prefs.biometricPaymentConfirmEnabled)

    override val biometricPaymentThresholdLinden = MutableStateFlow(prefs.biometricPaymentThresholdLinden)

    override val biometricSavedAccountUnlockEnabled = MutableStateFlow(prefs.biometricSavedAccountUnlockEnabled)

    override fun setBiometricPaymentConfirmEnabled(enabled: Boolean) {
        with(host) {
            prefs.biometricPaymentConfirmEnabled = enabled
            biometricPaymentConfirmEnabled.value = enabled
        }
    }

    override fun setBiometricPaymentThresholdLinden(threshold: Int) {
        with(host) {
            val clamped = BiometricGatePolicy.clampThreshold(threshold)
            prefs.biometricPaymentThresholdLinden = clamped
            biometricPaymentThresholdLinden.value = clamped
        }
    }

    override fun setBiometricSavedAccountUnlockEnabled(enabled: Boolean) {
        with(host) {
            prefs.biometricSavedAccountUnlockEnabled = enabled
            biometricSavedAccountUnlockEnabled.value = enabled
        }
    }

    override val loginUi = MutableStateFlow<LoginUi>(LoginUi.Idle)

    /** Testable Jetpack Credential Manager gateway; overridable in JVM/Robolectric tests. */
    @Volatile
    override var credentialGateway: LoginCredentialGateway = credentialGatewayOverride ?: AndroidLoginCredentialGateway()

    @Volatile
    override var credentialAutoPromptAttemptedThisSession: Boolean = false
        internal set

    @Volatile
    override var credentialPromptDismissedThisSession: Boolean = false
        internal set

    override fun markCredentialAutoPromptAttempted() {
        this@ViewerHostAccountGridDomainImpl.credentialAutoPromptAttemptedThisSession = true
    }

    override fun markCredentialPromptDismissed() {
        this@ViewerHostAccountGridDomainImpl.credentialAutoPromptAttemptedThisSession = true
        this@ViewerHostAccountGridDomainImpl.credentialPromptDismissedThisSession = true
    }

    internal val _pendingCredentialSave = MutableStateFlow<PendingCredentialSave?>(null)

    /** One-shot request emitted after a successful remote login with a manually entered/edited password. */
    override val pendingCredentialSave: StateFlow<PendingCredentialSave?> = _pendingCredentialSave.asStateFlow()

    override fun consumePendingCredentialSave(id: String?) {
        with(host) {
            if (id == null || _pendingCredentialSave.value?.id == id) {
                _pendingCredentialSave.value = null
            }
        }
    }

    override var logoutJob: kotlinx.coroutines.Job?
        get() = if (runtime.isHostInitialized) runtime.host.logoutJob else null
        set(value) {
            if (runtime.isHostInitialized) runtime.host.logoutJob = value
        }

    internal val sessionPersistenceScopeTracker = SessionPersistenceScopeTracker()

    @Volatile internal var userInitiatedLogout: Boolean = false

    override val customGrids = MutableStateFlow(prefs.loadCustomGrids())

    override val savedAccounts = MutableStateFlow(prefs.loadSavedAccounts())

    override val lindenLedgerStore = LindenLedgerStore(
        rootDir = File(app.filesDir, "linden_ledger"),
        maxRecords = prefs.deviceTierDefaults.lindenLedgerMaxRecordsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.lindenLedgerMaxBytes,
    ).also { lindenLedgerStoreRef = it }

    override val lindenLedger = LindenLedgerController(
        store = lindenLedgerStore,
        prefs = prefs,
        scope = scope,
        ioDispatcher = runtime.persistenceIoDispatcher,
        onConfirmedOutgoingObjectPayment = { accountKey, notice ->
            with(host) {
                val pos = session.agentPosition.value
                val _ = landWatchdog.onConfirmedOutgoingObjectPayment(
                    accountKey = accountKey,
                    notice = notice,
                    currentRegionName = session.region.value?.name.orEmpty(),
                    localX = pos?.x?.toInt() ?: 128,
                    localY = pos?.y?.toInt() ?: 128,
                    localZ = pos?.z?.toInt() ?: 25,
                    gridHost = activeGridCacheKey.value,
                )
            }
        },
        onReceivedIncomingPayment = { accountKey, notice ->
            with(host) {
                val _ = landWatchdog.onIncomingPayment(
                    accountKey = accountKey,
                    notice = notice,
                )
            }
        },
    )

    override val eventSessionStore = EventSessionStore(
        rootDir = File(app.filesDir, "event_sessions"),
    )

    override val eventHostDeck: EventHostDeckController by lazy {
        EventHostDeckController(
            sessionStore = eventSessionStore,
            venueProfileStore = host.parcelVenueProfileStore,
            lindenLedger = lindenLedger,
            scope = scope,
            sendLocalChatAction = { text ->
                if (host.session.state.value != ConnectionState.CONNECTED) {
                    false
                } else {
                    host.session.sendChat(text, chatType = 1, channel = 0)
                    true
                }
            },
            canSendPublicChat = {
                !host.rlvaEnabled.value || host.session.rlva.canSendChat(0)
            },
            isConnectedProvider = { host.session.state.value == ConnectionState.CONNECTED },
            selfAvatarIdProvider = { host.session.selfId },
            knownNamesProvider = { host.session.knownNames.value },
            paymentNoticesFlowProvider = { host.session.paymentNotices },
            submitConfirmedPaymentAction = { targetId, targetName, amount, description ->
                host.session.submitConfirmedPayment(
                    targetId = targetId,
                    targetName = targetName,
                    amount = amount,
                    isResident = true,
                    ownerName = null,
                    description = description,
                    usingCustomInput = true,
                )
            },
            ioDispatcher = runtime.persistenceIoDispatcher,
        )
    }

    internal var recentPeopleBoundAccountScope: String? = null

    internal var lastPersistedRecentAccountScope: String? = null

    /** Lumiya-style auto-reconnect: re-login at last location after an unexpected disconnect. */
    override val autoReconnect = MutableStateFlow(prefs.autoReconnect)

    internal val autoReconnectController = AutoReconnectController(
        scope = scope,
        networkMonitor = networkMonitor,
        maxAttempts = ReconnectBackoff.MAX_ATTEMPTS,
        baseDelayMs = ReconnectBackoff.BASE_DELAY_MS,
        maxDelayMs = ReconnectBackoff.MAX_DELAY_MS,
        delayCalculator = { attempt -> with(host) { ReconnectBackoff.computeDelayMs(attempt - 1) } },
        monotonicClock = SystemClock::elapsedRealtime,
    )

    /** Observable bounded exponential-backoff auto-reconnect state for UI banners and ViewerService. */
    override val autoReconnectState: StateFlow<AutoReconnectState> = autoReconnectController.state

    /** Controls visibility of the Alt Monitor bottom sheet. */
    override val altMonitorSheetOpen = MutableStateFlow(false)

    override fun effectiveConnectionState(): ConnectionState = with(host) {
        resolveForegroundServiceConnectionState(
            connectionState = session.state.value,
            loginInProgress = loginUi.value is LoginUi.Working,
            autoReconnectActive = isAutoReconnectActive(),
            companionState = companionSessionManager.effectiveConnectionState(),
        )
    }

    override fun isReconnectOrLoginActive(): Boolean {
        with(host) {
            val state = session.state.value
            return state == ConnectionState.CONNECTING ||
                state == ConnectionState.RECONNECTING ||
                loginUi.value is LoginUi.Working ||
                isAutoReconnectActive() ||
                companionSessionManager.hasReconnectingOrConnectingSessions()
        }
    }

    internal fun isEffectiveAgentPaused(
        primaryState: ConnectionState,
        primaryAgentPaused: Boolean,
        companionState: ConnectionState,
        companionsAllPaused: Boolean,
    ): Boolean = with(host) {
        resolveKeepaliveAgentPaused(
            primaryState = primaryState,
            primaryAgentPaused = primaryAgentPaused,
            companionState = companionState,
            companionsAllPaused = companionsAllPaused,
        )
    }

    internal fun isLindenSessionActiveOrReconnecting(): Boolean = with(host) {
        isEffectiveSessionActive(
            connectionState = session.state.value,
            loginInProgress = loginUi.value is LoginUi.Working,
            autoReconnectActive = isAutoReconnectActive(),
        )
    }

    override fun isAnySessionActiveOrReconnecting(): Boolean = with(host) {
        isPrimarySessionActiveOrReconnecting() ||
            companionSessionManager.hasActiveCompanionSessions() ||
            companionSessionManager.hasActiveAutoReconnect()
    }

    internal fun resolveActiveGrid(): Grid {
        with(host) {
            if (worldSession.value != null) {
                activeWorldGrid?.let { return it }
            }
            return resolveActiveGridState(
                retainedGrid = retainedGrid,
                lindenSessionActiveOrReconnecting = isLindenSessionActiveOrReconnecting(),
                selectedGridKey = prefs.gridKey,
                customGrids = customGrids.value,
            )
        }
    }

    internal fun refreshActiveGrid() {
        with(host) {
            _activeGrid.value = resolveActiveGrid()
        }
    }

    /**
     * Centralized grid-activation coordinator. Persists [gridKey] to [prefs], resolves the
     * effective active grid via [resolveActiveGrid] (preserving `retainedGrid` or an active
     * local world session while connected), refreshes [_activeGrid] and grid-scoped preferences,
     * and switches disk/in-memory/WebView/sound caches under [gridCacheMutex] when disconnected.
     */
    override fun selectActiveGrid(
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean,
    ) = with(host) {
        selectActiveGridImpl(gridKey = gridKey, clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    /**
     * Synchronizes [_activeGrid], [Prefs.activeGridCacheKey], grid-scoped preferences, and
     * (asynchronously under [gridCacheMutex]) disk caches to the current [resolveActiveGrid]
     * when disconnected.
     */
    override fun syncActiveGridSelection(
        clearUntilRelogGroupSnoozes: Boolean,
    ) = with(host) {
        syncActiveGridSelectionImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    /**
     * Suspend variant of [selectActiveGrid] for coroutine callers that await completion of the
     * cache transition under [gridCacheMutex].
     */
    override suspend fun activateGrid(
        gridKey: String?,
        clearUntilRelogGroupSnoozes: Boolean,
    ) = with(host) {
        activateGridImpl(gridKey = gridKey, clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    /**
     * Synchronously resolves the effective active grid via [resolveActiveGrid], updates
     * [_activeGrid], and when disconnected updates [Prefs.activeGridCacheKey],
     * [activeGridDisplayLabel], and reloads grid-scoped preferences. When a Linden or local world
     * session is active or reconnecting, preserves the session's active cache namespace.
     */
    override fun syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes: Boolean,
    ): Grid = with(host) {
        syncActiveGridStateInMemoryImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    /**
     * Switches active grid caches to [resolveActiveGrid] while the caller already holds
     * [gridCacheMutex]. Returns `true` if the active disk cache namespace changed.
     */
    override suspend fun switchActiveGridCacheForResolvedGridLocked(
        clearUntilRelogGroupSnoozes: Boolean,
    ): Boolean = with(host) {
        switchActiveGridCacheForResolvedGridLockedImpl(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    override fun reloadAccountScopedPreferencesFromStore() = with(host) {
        reloadAccountScopedPreferencesFromStoreImpl()
    }

    internal fun activeGridLabel(): String = with(host) {
        activeGrid.value.label
    }

    // Retained for auto-relogin only (Lumiya keeps authParams in memory for the
    // process lifetime). Cleared on explicit logout / alt switch; never persisted
    // beyond the existing opt-in saved-password store.
    internal val _userWantsConnected = MutableStateFlow(false)

    internal var userWantsConnected: Boolean
        get() = _userWantsConnected.value
        set(value) {
            _userWantsConnected.value = value
        }

    internal val _activeGrid = MutableStateFlow(Grid.byKey(prefs.gridKey, customGrids.value))

    /** Read-only active grid for the current session (or selected login grid when disconnected). */
    override val activeGrid: StateFlow<Grid> = _activeGrid.asStateFlow()

    @Volatile internal var wasConnected = false

    internal val _observedConnected = MutableStateFlow(false)

    override val observedConnectedForTesting: StateFlow<Boolean> = _observedConnected.asStateFlow()

    internal val _sessionStateCollectorProcessedCount = MutableStateFlow(0L)

    /**
     * Number of session-state emissions the background collector has fully
     * processed. Lets tests deterministically await the initial DISCONNECTED
     * emission instead of sleeping on the wall clock.
     */
    override val sessionStateCollectorProcessedCountForTesting: StateFlow<Long> =
        _sessionStateCollectorProcessedCount.asStateFlow()

    @Volatile internal var lastDisconnectWasKick = false

    /** Active resident or in-world object L$ payment modal target, or null when closed. */
    override val paymentTarget = MutableStateFlow<PaymentTarget?>(null)

    /** Active resident profile modal target (self or another resident), or null when closed. */
    override val profileTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Inbound resident pass, group invite, or L$ payment request queued while disconnected. */
    override val pendingDisconnectedPassPayload = MutableStateFlow<app.linkpoint.core.tools.PairingPayload?>(null)

    override val mcpBearerToken = MutableStateFlow("")

    override val mcpRelayToken = MutableStateFlow("")

    override val externalRoutineTriggerToken = MutableStateFlow("")

    internal fun login(
        grid: Grid,
        name: String,
        password: String,
        remember: Boolean,
        start: String,
        mfaToken: String,
        savePassword: Boolean,
        tosAccepted: Boolean,
        isAutoReconnect: Boolean,
        passwordEditedManually: Boolean,
    ) = with(host) {
        loginImpl(
            grid = grid,
            name = name,
            password = password,
            remember = remember,
            start = start,
            mfaToken = mfaToken,
            savePassword = savePassword,
            tosAccepted = tosAccepted,
            isAutoReconnect = isAutoReconnect,
            passwordEditedManually = passwordEditedManually,
        )
    }

    /** Immediately cancels any in-flight login HTTP request, auto-reconnect loop, region handshake, or logout wait. */
    override fun cancelLogin() = with(host) {
        cancelLoginImpl()
    }

    /** Wakes any scheduled auto-reconnect backoff immediately and triggers active recovery. */
    override fun retryAutoReconnectNow() = with(host) {
        retryAutoReconnectNowImpl()
    }

    /** Cancels any active or exhausted auto-reconnect loop and tears down its foreground service and continuity state. */
    override fun cancelAutoReconnect() = with(host) {
        cancelAutoReconnectImpl()
    }

    override fun clearLoginPrompt() = with(host) {
        clearLoginPromptImpl()
    }

    override fun clearSavedPasswordFor(gridKey: String, name: String) {
        with(host) {
            prefs.clearSavedPassword(gridKey, name)
            savedPasswordCount.value = prefs.savedPasswordCount()
        }
    }

    override fun clearAllSavedPasswords() {
        with(host) {
            prefs.clearAllSavedPasswords()
            savedPasswordCount.value = prefs.savedPasswordCount()
        }
    }

    /** Runs [action] while holding [gridCacheMutex] to serialize cache configuration and transitions. */
    override suspend fun <T> withGridCacheLock(action: suspend () -> T): T = with(host) {
        gridCacheMutex.withLock { action() }
    }

    override fun trackGridCacheJob(job: Job) {
        with(host) {
            val _ = pendingGridCacheJobs.add(job)
            val _ = job.invokeOnCompletion { val _ = pendingGridCacheJobs.remove(job) }
        }
    }

    /** Suspends until any in-flight serialized grid cache operation releases [gridCacheMutex]. */
    override suspend fun awaitGridCacheIdle() {
        with(host) {
            while (true) {
                val jobs = pendingGridCacheJobs.toList()
                if (jobs.isEmpty()) break
                jobs.forEach { it.join() }
            }
            gridCacheMutex.withLock {}
        }
    }

    /**
     * Switch all disk and in-memory caches to [grid]'s isolated namespace before connecting to a
     * session on that grid, preventing cross-grid asset/UUID collisions and data leakage.
     */
    internal suspend fun switchActiveGridCache(
        grid: Grid,
        updateLindenSession: Boolean,
        clearUntilRelogGroupSnoozes: Boolean,
        drainPendingPurges: Boolean,
        shouldProceedLocked: () -> Boolean,
    ) {
        with(host) {
            gridCacheMutex.withLock {
                if (!shouldProceedLocked()) return
                switchActiveGridCacheLocked(
                    grid = grid,
                    updateLindenSession = updateLindenSession,
                    clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
                    drainPendingPurges = drainPendingPurges,
                )
            }
        }
    }

    internal fun reloadGridScopedPrefs(
        targetKey: String,
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = true,
    ) {
        with(host) {
            val reloadedOverrides = prefs.loadAvatarOverrideRecords(targetKey)
            avatarOverrideRecords.value = reloadedOverrides
            avatarOverrides.value = reloadedOverrides.mapValues { it.value.override }
            contacts.value = prefs.loadContacts(targetKey)
            chatTranslationAutoThreadIds.value = prefs.loadChatTranslationAutoThreadIds(targetKey)
            chatAiOptOutThreadIds.value = prefs.loadChatAiOptOutThreadIds(targetKey)
            val reloadedCustomUiSoundUuids = AudioSettings.loadCustomUiSoundUuids(prefs, targetKey)
            val updatedAudio = audioSettings.value.copy(customUiSoundUuids = reloadedCustomUiSoundUuids)
            audioSettings.value = updatedAudio
            uiSounds.onSettingsChanged(updatedAudio)
            reloadPersistedGroupChatSilence(targetKey, clearUntilRelog = clearUntilRelogGroupSnoozes)
            val reloadedRlvaOwners = prefs.loadRlvaTrustedOwnersForAccount(activeAccountKey(), targetKey)
            rlvaTrustedOwners.value = reloadedRlvaOwners
            reloadKeywordAlertAndAutoReplacePrefs()
            val reloadedRlvaPolicy = prefs.loadRlvaTrustPolicy(targetKey)
            rlvaTrustPolicy.value = reloadedRlvaPolicy
            val reloadedLovenseConfig = prefs.loadLovenseConfig(targetKey)
            lovenseConfig.value = reloadedLovenseConfig
            lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(targetKey)
            recentTeleportLocations.value = prefs.loadRecentTeleportLocations(gridKey)
            syncFavoriteLandmarkOrderFromPrefs()
            syncUserProtectedFoldersFromPrefs()
            session.setRlvaTrustedOwners(reloadedRlvaOwners)
            session.setRlvaTrustPolicy(reloadedRlvaPolicy)
            session.configureLovense(reloadedLovenseConfig)
            reloadAutomationPrefs(targetKey, cancelPendingTriggers = true)
        }
    }

    internal fun resolveActiveAccountScopeOrNull(): String? {
        with(host) {
            val (gridKey, residentName) = resolveEffectiveGridAndResidentOrNull() ?: return null
            return prefs.canonicalAccountScope(gridKey, residentName)
        }
    }

    /** Clear cached data and ephemeral session caches across ALL grids (active + inactive grids + any legacy un-namespaced caches). */
    override fun clearAllGridCaches() = with(host) {
        clearAllGridCachesImpl()
    }

    /**
     * Clear cached data and ephemeral session caches for a single grid identified by [gridKey].
     * Evaluates [AssetCacheManager.activeGridKey] inside [Dispatchers.IO] under [gridCacheMutex]
     * so UI callers never block on `AssetCacheManager.lock` and active-grid checks never race with
     * concurrent grid switches: clears the active grid via [clearActiveGridCachesLocked] when
     * [gridKey] matches the active grid, or deletes only the inactive grid directory, its WebView
     * profile, and its session caches without disturbing active caches or media otherwise.
     */
    override fun clearGridCache(gridKey: String) = with(host) {
        clearGridCacheImpl(gridKey)
    }

    /**
     * Resolve a human-readable display label for a per-grid cache directory key, matching built-in
     * presets and saved [customGrids] before falling back to [gridKey].
     */
    override fun resolveGridDisplayLabel(gridKey: String): String = with(host) {
        resolveGridCacheDisplayLabel(gridKey, customGrids.value)
    }

    override fun configureAutoReconnectContextForTesting(grid: Grid, name: String, secret: String) = with(host) {
        configureAutoReconnectContextForTestingImpl(grid, name, secret)
    }

    internal fun clearSessionTransientStateBridge(
        userInitiated: Boolean,
        clearTransientUserStores: Boolean = userInitiated,
        clearOutboundChat: Boolean = true,
    ) = with(host) {
        clearSessionTransientState(
            userInitiated = userInitiated,
            clearTransientUserStores = clearTransientUserStores,
            clearOutboundChat = clearOutboundChat,
        )
    }

    @Volatile
    internal var disconnectAllInProgress: Boolean = false

    override fun logout() {
        with(host) {
            if (isGuestHandoffActive) return
            logoutImpl()
        }
    }

    /**
     * Full teardown entry point (used by [ViewerService.ACTION_DISCONNECT]) that logs out the
     * primary session and disconnects all companion sessions concurrently before stopping
     * [ViewerService].
     */
    override fun disconnectAllSessions() = with(host) {
        performLogoutImpl(includeCompanions = true)
    }

    /** Open the unified full-screen resident profile for [id]. */
    override fun openProfile(id: UUID, name: String) {
        with(host) {
            if (isGuestHandoffActive) return
            profileTarget.value = id to name.ifBlank { session.knownName(id) ?: "Resident" }
            notificationDrawerOpen.value = false
            placesDrawerOpen.value = false
            val _ = requestAppNavigation(
                tab = "MORE",
                moreScreen = "PROFILE",
                zenMode = false,
                preserveReturnDestination = true,
                pushMoreScreen = true,
            )
        }
    }

    /** Open the signed-in resident's own unified full-screen profile. */
    override fun openOwnProfile() {
        with(host) {
            if (isGuestHandoffActive) return
            val self = session.selfId ?: return
            val label = session.selfName?.takeIf { it.isNotBlank() } ?: session.knownName(self) ?: localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.MORE_PROFILE_LABEL))
            openProfile(self, label)
        }
    }

    override fun dismissProfile() {
        with(host) {
            profileTarget.value = null
        }
    }

    /** Persist and apply the resident display name format preference immediately across the active session. */
    override fun setDisplayNameFormat(format: app.linkpoint.core.model.DisplayNameFormat) {
        with(host) {
            prefs.displayNameFormat = format
            session.setDisplayNameFormat(format)
        }
    }

    override fun dismissPendingDisconnectedPassPayload() {
        with(host) {
            pendingDisconnectedPassPayload.value = null
        }
    }

    override fun dismissPendingInboundTextShare() {
        with(host) {
            pendingInboundTextShare.value = null
        }
    }

    override fun dismissPendingInboundActions() {
        with(host) {
            cleanupStagedPendingUpload(pendingInboundUpload.value)
            pendingInboundUpload.value = null
            pendingInboundTextShare.value = null
            pendingShortcutAction.value = null
            pendingBiometricAccountSwitch.value = null
            shortcutOutfitEquipCoordinator.cancelPending()
            eventReadyKitCoordinator.cancelAll()
        }
    }

    override fun activeDirectReplySessionScope(): ChatSessionScope? = with(host) {
        activeDirectReplySessionScopeImpl()
    }

    override fun dismissPendingRoutineTrigger() {
        with(host) {
            pendingRoutineTrigger.value = null
        }
    }

    internal fun syncAgentLanguageToSession(
        systemLocale: Locale,
    ) {
        with(host) {
            val languageCode = AppLanguages.toSecondLifeLanguageCode(
                selectedTag = appLanguageTag.value,
                systemLocale = systemLocale,
            )
            session.updateAgentLanguage(
                language = languageCode,
                isPublic = _shareLanguageWithObjects.value,
            )
        }
    }

    override fun setAutoReconnect(on: Boolean) {
        with(host) {
            prefs.autoReconnect = on
            autoReconnect.value = on
            if (!on) {
                companionSessionManager.cancelAllAutoReconnects()
                val wasAutoReconnectActive = autoReconnectController.isActive
                if (wasAutoReconnectActive && session.state.value != ConnectionState.CONNECTED) {
                    userWantsConnected = false
                    autoReconnectController.cancel()
                    loginJob?.cancel()
                    loginJob = null
                    loginUi.value = LoginUi.Idle
                    refreshActiveGrid()
                    val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                    session.clearReconnectSnapshot()
                    session.clearVoiceContinuity()
                    chatTranslationController.resetSessionState()
                    chatIntelligenceController.resetSessionState()
                    voiceLiveCaptions.resetForDisconnect()
                    parcelAudio.resetMeteredAudioOverride()
                    parcelAudio.clearReconnectMediaContinuity()
                    clearUntilRelogGroupSnoozes()
                    if (session.state.value != ConnectionState.DISCONNECTED) {
                        scope.launch {
                            session.cancelConnection()
                            stopSessionForegroundService()
                        }
                    } else {
                        stopSessionForegroundService()
                    }
                    backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                        clearSessionNotifications()
                    }
                } else {
                    autoReconnectController.cancel()
                    if (session.state.value == ConnectionState.DISCONNECTED) {
                        session.clearVoiceContinuity()
                        chatTranslationController.resetSessionState()
                        chatIntelligenceController.resetSessionState()
                        stopSessionForegroundService()
                    }
                }
            }
        }
    }

    /** Resets the per-session metered MB counter, breakdown buckets, and clears any active budget warnings. */
    override fun resetMeteredSessionTraffic() {
        with(host) {
            meteredTrafficTracker.resetSession(isMeteredNow = networkMonitor.isMetered.value)
            _cellularBudgetWarningActive.value = false
            _cellularHourlyBudgetWarningActive.value = false
        }
    }

    // ---- Local & Internet MCP Server Control & Safety (delegated to ViewerHostMcpController) ----
    override suspend fun ensureMcpTokensLoaded() {
        with(host) {
            if (mcpBearerToken.value.isNotEmpty() &&
                mcpRelayToken.value.isNotEmpty() &&
                externalRoutineTriggerToken.value.isNotEmpty()
            ) {
                return
            }
            withContext(Dispatchers.IO) {
                mcpTokensMutex.withLock {
                    if (mcpBearerToken.value.isEmpty()) {
                        mcpBearerToken.value = prefs.mcpBearerToken
                    }
                    if (mcpRelayToken.value.isEmpty()) {
                        mcpRelayToken.value = prefs.mcpRelayToken
                    }
                    if (externalRoutineTriggerToken.value.isEmpty()) {
                        externalRoutineTriggerToken.value = prefs.externalRoutineTriggerToken
                    }
                }
            }
        }
    }

    override fun ensureMcpTokensLoadedAsync() {
        with(host) {
            if (mcpBearerToken.value.isNotEmpty() &&
                mcpRelayToken.value.isNotEmpty() &&
                externalRoutineTriggerToken.value.isNotEmpty()
            ) {
                return
            }
            val _ = scope.launch(Dispatchers.IO) {
                ensureMcpTokensLoaded()
            }
        }
    }

    override fun rotateExternalRoutineTriggerToken() = with(host) {
        mcpController.rotateExternalRoutineTriggerToken()
    }

    override fun rotateMcpBearerToken() = with(host) {
        mcpController.rotateMcpBearerToken()
    }

    override fun rotateMcpRelayToken() = with(host) {
        mcpController.rotateMcpRelayToken()
    }

    override fun applyMcpPermissionProfile(profile: McpPermissionProfile) = with(host) {
        mcpController.applyMcpPermissionProfile(profile)
    }

    override fun startLocalGrid(shareable: Boolean) {
        with(host) {
            val intent = Intent(app, LocalGridService::class.java)
                .putExtra(LocalGridService.EXTRA_ENABLED, true)
                .putExtra(LocalGridService.EXTRA_SHAREABLE, shareable)
            startLocalGridForegroundService(
                appInForeground = appInForeground.value,
                serviceRunning = LocalGridService.activeInstance != null,
                currentStatus = LocalGridRuntime.status.value,
                currentLocalGridEnabled = prefs.localGridEnabled,
                setLocalGridEnabled = { prefs.localGridEnabled = it },
                setLocalGridShareable = { prefs.localGridShareable = shareable },
                updateStatus = { LocalGridRuntime.update(it) },
                startForegroundService = { app.startForegroundService(intent) },
                backgroundStartMessage =
                localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_BACKGROUND_START)),
                foregroundServiceFailureMessage =
                localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_FOREGROUND_SERVICE_FAILED)),
            )
        }
    }

    override fun stopLocalGrid() {
        with(host) {
            prefs.localGridEnabled = false
            app.stopService(Intent(app, LocalGridService::class.java))
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
    }

    @androidx.annotation.VisibleForTesting
    override var gridLiveInfoFetcherOverride: (suspend (Grid) -> GridLiveInfo)? = null

    override suspend fun fetchGridLiveInfo(grid: Grid): GridLiveInfo = with(host) {
        fetchGridLiveInfoImpl(grid)
    }

    internal val gridHealthProbeCache = GridHealthProbeCache()
    internal val gridHealthStateLock = Any()
    internal val gridHealthInvalidationEpochs = HashMap<String, Long>()
    internal val _gridHealthSnapshots = MutableStateFlow<Map<String, GridHealthProbeResult>>(emptyMap())
    override val gridHealthSnapshots: StateFlow<Map<String, GridHealthProbeResult>> = _gridHealthSnapshots.asStateFlow()

    internal val _gridHealthRefreshing = MutableStateFlow(false)
    override val gridHealthRefreshing: StateFlow<Boolean> = _gridHealthRefreshing.asStateFlow()

    @androidx.annotation.VisibleForTesting
    override var gridHealthProberOverride: (suspend (List<Grid>) -> Map<String, GridHealthProbeResult>)? = null

    override fun clearGridHealthProbeCache() {
        synchronized(gridHealthStateLock) {
            gridHealthProbeCache.invalidateAll()
        }
    }

    internal fun invalidateGridHealthState(vararg gridKeys: String) {
        val normalizedKeys = gridKeys
            .asSequence()
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
        if (normalizedKeys.isEmpty()) return
        synchronized(gridHealthStateLock) {
            for (key in normalizedKeys) {
                gridHealthInvalidationEpochs[key] = (gridHealthInvalidationEpochs[key] ?: 0L) + 1L
                gridHealthProbeCache.invalidate(key)
            }
            _gridHealthSnapshots.update { current ->
                val filtered = current.filterKeys { it.trim().lowercase(Locale.US) !in normalizedKeys }
                if (filtered.size == current.size) current else filtered
            }
        }
    }

    override suspend fun probeAllSavedOnlineGrids(forceRefresh: Boolean): Map<String, GridHealthProbeResult> = with(host) {
        probeAllSavedOnlineGridsImpl(
            forceRefresh = forceRefresh,
            cache = gridHealthProbeCache,
            snapshotsFlow = _gridHealthSnapshots,
            refreshingFlow = _gridHealthRefreshing,
            stateLock = gridHealthStateLock,
            invalidationEpochs = gridHealthInvalidationEpochs,
        )
    }

    override suspend fun probeCustomGridInfo(
        rawUri: String,
        allowCleartextCaps: Boolean,
        allowInsecureTls: Boolean,
        tlsFingerprintSha256: String?,
    ): ProbedGridInfo = with(host) {
        probeCustomGridInfoImpl(
            rawUri = rawUri,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            tlsFingerprintSha256 = tlsFingerprintSha256,
        )
    }

    override suspend fun addCustomGrid(
        rawUri: String,
        customLabel: String,
        allowCleartextCaps: Boolean,
        allowInsecureTls: Boolean,
        tlsFingerprintSha256: String?,
    ): Grid = with(host) {
        addCustomGridImpl(
            rawUri = rawUri,
            customLabel = customLabel,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            tlsFingerprintSha256 = tlsFingerprintSha256,
        )
    }

    override suspend fun updateCustomGrid(
        existingKey: String,
        rawUri: String,
        customLabel: String,
        allowCleartextCaps: Boolean,
        allowInsecureTls: Boolean,
    ): Grid = with(host) {
        updateCustomGridImpl(
            existingKey = existingKey,
            rawUri = rawUri,
            customLabel = customLabel,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
        )
    }

    override suspend fun refreshCustomGrid(
        existingKey: String,
        rawUri: String?,
        customLabel: String?,
        allowCleartextCaps: Boolean?,
        allowInsecureTls: Boolean?,
    ): Grid = with(host) {
        refreshCustomGridImpl(
            existingKey = existingKey,
            rawUri = rawUri,
            customLabel = customLabel,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
        )
    }

    @androidx.annotation.VisibleForTesting
    override fun finishCustomGridUpdate(
        existingGrid: Grid,
        updatedGrid: Grid,
        updatedList: List<Grid>,
    ): Grid = with(host) {
        finishCustomGridUpdateImpl(
            existingGrid = existingGrid,
            updatedGrid = updatedGrid,
            updatedList = updatedList,
        )
    }

    override fun deleteCustomGrid(key: String) = with(host) {
        deleteCustomGridImpl(key)
    }

    // ---- Per-Account Chat & IM Logs (Zero-Permission App-Private Storage) ----------------------
    override fun activeGridAndResident(): Pair<String, String> = with(host) {
        activeGridAndResidentImpl()
    }

    override fun activeAccountLabel(): String = with(host) {
        activeAccountLabelImpl()
    }

    override fun updateLindenSpendGuardrails(config: LindenSpendGuardrailConfig) = with(host) {
        updateLindenSpendGuardrailsImpl(config)
    }

    override fun updateLindenTransactionCategory(noticeId: Long, category: SpendCategory?) = with(host) {
        updateLindenTransactionCategoryImpl(noticeId, category)
    }

    override suspend fun clearLindenLedger() = with(host) {
        clearLindenLedgerImpl()
    }

    // ---- Multi-Account Alt Switcher ------------------------------------------------------------
    @Volatile
    override var lastAccountCleanupJob: Job? = null

    /**
     * Save or update a resident account profile before connecting.
     *
     * Validates a non-blank [residentName], preserves any existing `lastLoginMs` timestamp when
     * updating an already saved profile (or uses `0L` for a brand-new profile), and persists only
     * non-secret profile metadata via [Prefs.upsertSavedAccount]. Passwords and MFA hashes stay
     * strictly inside Keystore-backed [SecretStore].
     */
    override fun saveAccountProfile(
        grid: Grid,
        residentName: String,
        startLocation: String,
    ): SavedAccountProfile? = with(host) {
        saveAccountProfileImpl(grid, residentName, startLocation)
    }

    /** Opens the Alt Monitor bottom sheet and selects [accountScope] (or the first active companion). */
    override fun openAltMonitorSheet(accountScope: String?) = with(host) {
        openAltMonitorSheetImpl(accountScope)
    }

    /** Closes the Alt Monitor bottom sheet. */
    override fun closeAltMonitorSheet() = with(host) {
        closeAltMonitorSheetImpl()
    }

    /**
     * Switch cleanly to a saved alt profile. If currently logged in, logs out first; if a saved
     * Keystore password exists and grid ToS is already accepted, signs right in automatically,
     * otherwise lands on LoginScreen pre-filled for that alt.
     */
    override fun switchToSavedAccount(
        profile: SavedAccountProfile,
        biometricVerified: Boolean,
    ) = with(host) {
        switchToSavedAccountImpl(profile, biometricVerified = biometricVerified)
    }
}
