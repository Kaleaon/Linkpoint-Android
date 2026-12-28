package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

/**
 * Returns true when a [ViewerNotice.Error] represents expected in-progress transient recovery
 * (such as capability restoration probing or a UDP circuit timeout during mobile rebind) that
 * should be recorded silently as a breadcrumb without alert sound or an auto-bug-report.
 */
fun isTransientSessionRecoveryNotice(
    notice: ViewerNotice.Error,
    connectionState: ConnectionState,
): Boolean = notice.transientRecovery ||
    (
        connectionState == ConnectionState.RECONNECTING &&
            (
                notice.typedReason is SessionNoticeReason.CircuitRequestUnanswered ||
                    notice.text == "The simulator did not answer the circuit request"
                )
        )

/**
 * Returns true when a [ViewerNotice.Error] represents expected in-progress transient recovery
 * or an expected Second Life platform limit (such as exceeding the 60-wearable cap) that
 * should be recorded as a breadcrumb rather than filing a `NON_FATAL_ERROR` auto-bug-report.
 */
fun shouldSuppressSessionErrorBugReport(
    notice: ViewerNotice.Error,
    connectionState: ConnectionState,
): Boolean = isTransientSessionRecoveryNotice(notice, connectionState) ||
    notice.typedReason is SessionNoticeReason.MaxWornWearablesExceeded

suspend fun ensureLocalGridReady(
    statusFlow: StateFlow<LocalGridStatus> = LocalGridRuntime.status,
    timeoutMs: Long = LOCAL_GRID_START_TIMEOUT_MS,
    canStartInForeground: Boolean = true,
    backgroundStartMessage: String = LOCAL_GRID_BACKGROUND_START_MESSAGE,
    startTimeoutMessage: (Long) -> String = { seconds ->
        "Local region simulator did not start within $seconds seconds."
    },
    startLocalGrid: () -> Unit,
): LocalGridStatus {
    val current = statusFlow.value
    if (current is LocalGridStatus.Hosting) return current
    if (current is LocalGridStatus.Stopped || current is LocalGridStatus.Failed) {
        if (!canStartInForeground) {
            return LocalGridStatus.Failed(backgroundStartMessage)
        }
        startLocalGrid()
    }
    return withTimeoutOrNull(timeoutMs) {
        statusFlow.first { it is LocalGridStatus.Hosting || it is LocalGridStatus.Failed }
    } ?: LocalGridStatus.Failed(startTimeoutMessage(timeoutMs / 1000))
}

data class ResolvedLoginTarget(
    val grid: Grid,
    val password: String,
)

fun resolveLocalLoginTarget(
    grid: Grid,
    enteredPassword: String,
    readyStatus: LocalGridStatus?,
    activeSecret: String?,
): ResolvedLoginTarget {
    if (grid.key != Grid.LOCAL.key) {
        return ResolvedLoginTarget(grid = grid, password = enteredPassword)
    }
    val hosting = readyStatus as? LocalGridStatus.Hosting
    val effectiveGrid = if (hosting != null) grid.copy(loginUrl = hosting.loginUrl) else grid
    val effectivePassword = if (hosting != null) activeSecret ?: enteredPassword else enteredPassword
    return ResolvedLoginTarget(grid = effectiveGrid, password = effectivePassword)
}

/** What the login screen shows after an attempt. */
sealed class LoginUi {
    data object Idle : LoginUi()
    data object Working : LoginUi()
    data class NeedsMfa(
        val message: String,
        val rejectedCode: Boolean = false,
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()

    data class Failed(
        val message: String,
        val code: String = "login_failed",
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()
}

/**
 * Process-local in-memory login form credential draft preserved across Activity recreation
 * (such as runtime language changes) without writing plaintext passwords to Android
 * `savedInstanceState` bundles or `Prefs`.
 */
data class LoginFormDraft(
    val accountKey: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val passwordEditedManually: Boolean = false,
    val unlockedAccountKey: String? = null,
) {
    fun matchesAccount(currentAccountKey: String): Boolean = accountKey.isNotEmpty() && accountKey == currentAccountKey

    fun hasRestorableState(): Boolean = password.isNotEmpty() || passwordVisible || passwordEditedManually || unlockedAccountKey != null
}

/** Persistent post-disconnect alert shown on [app.linkpoint.viewer.ui.LoginScreen] after an unexpected drop. */
data class DisconnectNotice(
    val reason: String,
    val regionName: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val kicked: Boolean = false,
    val typedReason: DisconnectReason = DisconnectReason.fromLegacyReason(reason, kicked),
) {
    fun formattedDetail(): String {
        val cleanReason = reason.trim().ifBlank { "The simulator stopped responding" }.trimEnd('.')
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
        return if (cleanRegion != null && !cleanReason.contains(cleanRegion, ignoreCase = true)) {
            "$cleanReason in $cleanRegion."
        } else {
            "$cleanReason."
        }
    }
}

/**
 * Controls the login disconnect banner may offer. A kick is
 * acknowledge-only: auto-reconnect is already cancelled and the
 * session must not be resumed from the banner, so neither
 * Reconnect, the dismiss X, nor retained chat is offered — the
 * single Acknowledge control returns to the login form.
 */
data class DisconnectBannerActions(
    val showReconnect: Boolean,
    val showDismiss: Boolean,
    val showAcknowledge: Boolean,
    val showViewChat: Boolean,
)

fun disconnectBannerActions(
    kicked: Boolean,
    hasRetainedChat: Boolean,
): DisconnectBannerActions = if (kicked) {
    DisconnectBannerActions(
        showReconnect = false,
        showDismiss = false,
        showAcknowledge = true,
        showViewChat = false,
    )
} else {
    DisconnectBannerActions(
        showReconnect = true,
        showDismiss = true,
        showAcknowledge = false,
        showViewChat = hasRetainedChat,
    )
}

fun hasRetainedLiveChat(
    chat: List<ChatEntry>,
    groupChat: Map<UUID, List<GroupChatEntry>>,
    conferenceChat: Map<UUID, List<ConferenceChatEntry>>,
): Boolean = chat.any { !it.isHistorical } ||
    groupChat.values.any { entries -> entries.any { !it.isHistorical } } ||
    conferenceChat.values.any { it.isNotEmpty() }

/** Session-scoped clipboard for Build Studio transform copy/paste across prim selections. */
data class BuildTransformClipboard(
    val position: Vec3? = null,
    val size: Vec3? = null,
    val rotationDegrees: Vec3? = null,
)

/** Session-scoped clipboard for Build Studio prim shape and sculpt copy/paste across selections. */
data class BuildShapeClipboard(
    val params: PrimParams? = null,
    val sculpt: SculptInfo? = null,
) {
    val hasShape: Boolean
        get() = params != null
}

/**
 * Returns true when starting or updating [LocalGridService] via `startForegroundService` is safe:
 * below Android 12 (API 31) background foreground-service starts are allowed, and on Android 12+
 * either the app is in the foreground or [LocalGridService] is already running (safe to update in
 * place while the app is in the background).
 */
fun shouldStartLocalGridForegroundService(
    appInForeground: Boolean,
    serviceRunning: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = sdkInt < Build.VERSION_CODES.S || appInForeground || serviceRunning

/**
 * Polls live connectivity and wakes any scheduled auto-reconnect backoff when the app returns to
 * the foreground. [refreshConnectivity] runs before [wakeScheduledBackoff] so `NetworkMonitor`
 * reflects live capabilities before the wake signal fires.
 */
fun resumeConnectivityAndReconnectOnForegroundReturn(
    connectionState: ConnectionState,
    autoReconnectActive: Boolean,
    refreshConnectivity: () -> Unit,
    wakeScheduledBackoff: () -> Unit,
) {
    if (connectionState != ConnectionState.DISCONNECTED || autoReconnectActive) {
        refreshConnectivity()
    }
    if (autoReconnectActive) {
        wakeScheduledBackoff()
    }
}

/**
 * Formats the [ViewerService] foreground notification status text for active [AutoReconnectState]
 * phases, matching the `autoReconnectState` collector in [ViewerHost].
 */
fun formatAutoReconnectStatusText(state: AutoReconnectState): String? = when (state) {
    is AutoReconnectState.WaitingForNetwork -> "Waiting for network…"
    is AutoReconnectState.Scheduled -> "Reconnecting (${state.attempt}/${state.maxAttempts})…"
    is AutoReconnectState.Attempting -> "Reconnecting (${state.attempt}/${state.maxAttempts})…"
    AutoReconnectState.Idle, is AutoReconnectState.Exhausted -> null
}

/**
 * Returns `true` when [state] represents an active auto-reconnect lifecycle (`WaitingForNetwork`,
 * `Scheduled`, or `Attempting`), and `false` for terminal/inactive states (`Idle`, `Exhausted`).
 */
fun isAutoReconnectStateActive(state: AutoReconnectState): Boolean = state.isActive

/**
 * Resolves the effective [ConnectionState] for [ViewerService] notifications, Wi-Fi lock policy,
 * and reconciliation. While auto-reconnect is active (`autoReconnectActive == true`, defaulting to
 * `autoReconnectState.isActive`) and the live transport is `DISCONNECTED`, treats `DISCONNECTED`
 * as `RECONNECTING` so foreground service protection, Wi-Fi locks, and reconnecting titles remain
 * intact across waits, backoffs, and reconnect login attempts. Otherwise, while
 * `LoginClient.login()` is in flight (`loginInProgress == true`), treats `DISCONNECTED` as
 * `CONNECTING` so the foreground notification shows connecting status without publishing online
 * presence.
 */
fun resolveEffectiveKeepaliveConnectionState(
    primaryState: ConnectionState,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): ConnectionState = when {
    primaryState == ConnectionState.CONNECTED || companionState == ConnectionState.CONNECTED -> ConnectionState.CONNECTED
    primaryState == ConnectionState.RECONNECTING || companionState == ConnectionState.RECONNECTING -> ConnectionState.RECONNECTING
    primaryState == ConnectionState.CONNECTING || companionState == ConnectionState.CONNECTING -> ConnectionState.CONNECTING
    else -> primaryState
}

fun resolveKeepaliveAgentPaused(
    primaryState: ConnectionState,
    primaryAgentPaused: Boolean,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
    companionsAllPaused: Boolean = true,
): Boolean {
    val primaryConnected = primaryState == ConnectionState.CONNECTED
    val companionConnected = companionState == ConnectionState.CONNECTED
    return when {
        primaryConnected && companionConnected -> primaryAgentPaused && companionsAllPaused
        primaryConnected -> primaryAgentPaused
        companionConnected -> companionsAllPaused
        else -> primaryAgentPaused
    }
}

fun isPrimarySessionRecoveryEligible(primaryState: ConnectionState): Boolean = primaryState == ConnectionState.CONNECTED || primaryState == ConnectionState.RECONNECTING

fun resolveForegroundServiceConnectionState(
    connectionState: ConnectionState,
    loginInProgress: Boolean = false,
    autoReconnectState: AutoReconnectState = AutoReconnectState.Idle,
    autoReconnectActive: Boolean = autoReconnectState.isActive,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): ConnectionState {
    val primaryEffective = when {
        connectionState == ConnectionState.DISCONNECTED && autoReconnectActive -> ConnectionState.RECONNECTING
        connectionState == ConnectionState.DISCONNECTED && loginInProgress -> ConnectionState.CONNECTING
        else -> connectionState
    }
    return resolveEffectiveKeepaliveConnectionState(
        primaryState = primaryEffective,
        companionState = companionState,
    )
}

/**
 * Returns `true` when the resolved effective connection state should keep session power/Wi-Fi
 * locks active (`CONNECTED`, `CONNECTING`, or `RECONNECTING`).
 */
fun isEffectiveSessionActive(
    connectionState: ConnectionState,
    loginInProgress: Boolean = false,
    autoReconnectActive: Boolean = false,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): Boolean {
    val effectiveState = resolveForegroundServiceConnectionState(
        connectionState = connectionState,
        loginInProgress = loginInProgress,
        autoReconnectActive = autoReconnectActive,
        companionState = companionState,
    )
    return effectiveState == ConnectionState.CONNECTED ||
        effectiveState == ConnectionState.CONNECTING ||
        effectiveState == ConnectionState.RECONNECTING
}

/**
 * Resolves the active [Grid] for [ViewerHost.activeGrid]. Returns [retainedGrid] only when a
 * Linden session is active or auto-reconnecting and the retained grid still exists in built-in
 * grids or [customGrids]; otherwise falls back to [Grid.byKey] for [selectedGridKey].
 */
fun resolveActiveGridState(
    retainedGrid: Grid?,
    lindenSessionActiveOrReconnecting: Boolean,
    selectedGridKey: String,
    customGrids: List<Grid>,
): Grid {
    if (retainedGrid != null && lindenSessionActiveOrReconnecting) {
        val retainedKey = retainedGrid.key.trim().lowercase(Locale.ROOT)
        val exists = Grid.ALL.any { it.key.trim().lowercase(Locale.ROOT) == retainedKey } ||
            customGrids.any { it.key.trim().lowercase(Locale.ROOT) == retainedKey }
        if (exists) return retainedGrid
    }
    return Grid.byKey(selectedGridKey, customGrids)
}

/**
 * Returns true when a cancelled or failed login attempt should stop [ViewerService]:
 * the session is still disconnected, auto-reconnect is not active, and no newer `loginJob`
 * has replaced the aborted login attempt.
 */
fun shouldStopForegroundServiceOnLoginAbort(
    connectionState: ConnectionState,
    autoReconnectActive: Boolean,
    replacedByNewerLogin: Boolean = false,
): Boolean = connectionState == ConnectionState.DISCONNECTED && !autoReconnectActive && !replacedByNewerLogin

/**
 * Reconciles [ViewerService] on foreground return when the session is [ConnectionState.CONNECTING],
 * [ConnectionState.RECONNECTING], or [ConnectionState.CONNECTED] (or when auto-reconnect or a
 * login request is active while [connectionState] is still [ConnectionState.DISCONNECTED]).
 * If [ViewerService] is not yet running, invokes [onStartService] before [onSync] so backgrounded
 * sessions recover foreground service protection immediately on foreground return.
 * Extracted as an internal top-level helper so pure-JVM tests can verify the exact gating.
 */
fun reconcileForegroundServiceOnForegroundReturn(
    connectionState: ConnectionState,
    serviceRunning: Boolean = ViewerService.isRunning && !ViewerService.stopPending,
    loginInProgress: Boolean = false,
    autoReconnectState: AutoReconnectState = AutoReconnectState.Idle,
    autoReconnectActive: Boolean = autoReconnectState.isActive,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
    onStartService: ((statusText: String) -> Unit)? = null,
    onSync: (statusText: String) -> Unit,
): Boolean {
    val effectiveState = resolveForegroundServiceConnectionState(
        connectionState = connectionState,
        loginInProgress = loginInProgress,
        autoReconnectState = autoReconnectState,
        autoReconnectActive = autoReconnectActive,
        companionState = companionState,
    )
    val statusText = when (effectiveState) {
        ConnectionState.CONNECTING -> "Connecting…"
        ConnectionState.RECONNECTING -> formatAutoReconnectStatusText(autoReconnectState) ?: "Reconnecting…"
        ConnectionState.CONNECTED -> "Connected"
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> return false
    }
    if (!serviceRunning) {
        onStartService?.invoke(statusText)
    }
    onSync(statusText)
    return true
}

/**
 * Resolves whether [ViewerService] should retain `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`,
 * preserving foreground-service continuity across transient background pauses and stream reconnects
 * while [mediaContinuityActive] remains true.
 */
fun resolveForegroundServiceMediaActive(
    mediaActive: Boolean,
    mediaContinuityActive: Boolean,
): Boolean = mediaActive || mediaContinuityActive

/**
 * Transitions [drawerOpen] from `true` to `false` and invokes [onClosed] only on that transition,
 * ensuring repeated close calls when the drawer is already closed do not mark newly arrived alerts read.
 */
fun closeNotificationDrawerIfOpen(
    drawerOpen: MutableStateFlow<Boolean>,
    onClosed: () -> Unit,
): Boolean {
    if (!drawerOpen.compareAndSet(expect = true, update = false)) return false
    onClosed()
    return true
}

/**
 * Determines whether retained credentials are sufficient for background auto-reconnect,
 * including hosted on-device [Grid.LOCAL] sessions authenticated via an active local secret.
 */
fun canAutoReconnectCredentials(
    grid: Grid?,
    name: String,
    secret: String,
    hasLocalSecret: Boolean,
): Boolean {
    if (grid == null || name.isBlank()) return false
    return secret.isNotEmpty() || (grid.key == Grid.LOCAL.key && hasLocalSecret)
}

/**
 * Waits up to [timeoutMs] for an in-flight auto-reconnect login attempt to reach
 * [ConnectionState.CONNECTED], require MFA, fail cleanly, or time out.
 *
 * If the attempt times out (or user intent is revoked before connection completes), invokes
 * [onTimeoutCleanup] to cancel the stalled login job, abort the session connection, and reset
 * `loginUi` to [LoginUi.Idle] so the next retry starts cleanly from [ConnectionState.DISCONNECTED].
 */
fun resolveCriticalReadFlag(
    isAutoReconnect: Boolean,
    criticalMessageSeenGridKey: String?,
    gridKey: String,
): Boolean = !isAutoReconnect && criticalMessageSeenGridKey == gridKey

fun shouldRecordCriticalMessageSeen(
    isAutoReconnect: Boolean,
    failureCode: String?,
): Boolean = !isAutoReconnect && failureCode == "critical_message"

fun isKickDisconnect(
    hostLastDisconnectWasKick: Boolean,
    sessionLastDisconnectWasKick: Boolean,
): Boolean = hostLastDisconnectWasKick || sessionLastDisconnectWasKick

suspend fun cleanupCancelledReconnectAttempt(
    attemptLoginJob: Job?,
    currentLoginJob: () -> Job?,
    clearLoginJobIfSame: (Job?) -> Unit,
    connectionState: () -> ConnectionState,
    cancelSessionConnection: suspend () -> Unit,
    resetLoginUi: () -> Unit,
): Boolean {
    attemptLoginJob?.cancel()
    val activeLoginJob = currentLoginJob()
    val replacedByNewerLogin = activeLoginJob != null && activeLoginJob !== attemptLoginJob
    if (replacedByNewerLogin || connectionState() == ConnectionState.CONNECTED) {
        return false
    }
    clearLoginJobIfSame(attemptLoginJob)
    cancelSessionConnection()
    resetLoginUi()
    return true
}

fun executeCancelAutoReconnect(
    wasAutoReconnectActive: Boolean,
    autoReconnectState: AutoReconnectState,
    connectionState: ConnectionState,
    clearUserWantsConnected: () -> Unit,
    cancelController: () -> Unit,
    resetExhausted: () -> Unit,
    cancelReconnectLogin: () -> Unit,
    refreshActiveGrid: () -> Unit,
    drainOutboundChat: () -> List<String>,
    clearContinuityState: () -> Unit,
    cancelConnectionAndStopService: () -> Unit,
    stopServiceAndSyncGrid: () -> Unit,
    failTrackedDirectReplies: (List<String>) -> Unit,
): Boolean {
    val wasAutoReconnectExhausted = autoReconnectState is AutoReconnectState.Exhausted
    if ((wasAutoReconnectActive || wasAutoReconnectExhausted) && connectionState != ConnectionState.CONNECTED) {
        clearUserWantsConnected()
        cancelController()
        resetExhausted()
        if (wasAutoReconnectActive) {
            cancelReconnectLogin()
        }
        refreshActiveGrid()
        val drainedIds = drainOutboundChat()
        clearContinuityState()
        if (connectionState != ConnectionState.DISCONNECTED) {
            cancelConnectionAndStopService()
        } else {
            stopServiceAndSyncGrid()
        }
        failTrackedDirectReplies(drainedIds)
        return true
    }
    cancelController()
    resetExhausted()
    return false
}

fun upsertSavedLookPreset(
    existing: List<SavedLookPreset>,
    name: String,
    settings: CinematicLookSettings,
    idFactory: () -> String = { UUID.randomUUID().toString().take(8) },
): List<SavedLookPreset>? {
    val clean = name.trim().take(SavedLookPreset.MAX_NAME_LENGTH)
    if (clean.isEmpty()) return null
    val newPreset = SavedLookPreset(
        id = idFactory(),
        name = clean,
        settings = settings.sanitized(),
    ).sanitized()
    return (existing.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset)
        .takeLast(SavedLookPreset.MAX_SAVED_LOOK_PRESETS)
}

fun removeSavedLookPreset(
    existing: List<SavedLookPreset>,
    id: String,
): List<SavedLookPreset> = existing.filterNot { it.id == id }

fun upsertUnifiedVisualPreset(
    existing: List<UnifiedVisualPreset>,
    name: String,
    sky: UnifiedSkySnapshot?,
    look: CinematicLookSettings?,
    quality: UnifiedQualitySnapshot?,
    camera: app.linkpoint.core.scene.CameraBookmark?,
    idFactory: () -> String = { UUID.randomUUID().toString().take(8) },
): Pair<List<UnifiedVisualPreset>, UnifiedVisualPreset>? {
    val cleanName = UnifiedVisualPreset.sanitizeName(name)
    if (cleanName.isEmpty()) return null
    if (sky == null && look == null && quality == null && camera == null) return null
    val existingId = existing.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.id
    val newPreset = UnifiedVisualPreset(
        id = existingId ?: idFactory(),
        name = cleanName,
        sky = sky,
        look = look,
        quality = quality,
        camera = camera,
    ).sanitized()
    val updated = (existing.filterNot { it.name.equals(cleanName, ignoreCase = true) } + newPreset)
        .takeLast(UnifiedVisualPreset.MAX_SAVED_PRESETS)
    return updated to newPreset
}

fun overwriteUnifiedVisualPreset(
    existing: List<UnifiedVisualPreset>,
    id: String,
    sky: UnifiedSkySnapshot?,
    look: CinematicLookSettings?,
    quality: UnifiedQualitySnapshot?,
    camera: app.linkpoint.core.scene.CameraBookmark?,
): Pair<List<UnifiedVisualPreset>, UnifiedVisualPreset>? {
    if (sky == null && look == null && quality == null && camera == null) return null
    val target = existing.firstOrNull { it.id == id } ?: return null
    val updatedPreset = target.copy(
        sky = sky,
        look = look,
        quality = quality,
        camera = camera,
    ).sanitized()
    val updatedList = existing.map { if (it.id == id) updatedPreset else it }
    return updatedList to updatedPreset
}

fun renameUnifiedVisualPreset(
    existing: List<UnifiedVisualPreset>,
    id: String,
    newName: String,
): List<UnifiedVisualPreset>? {
    val cleanName = UnifiedVisualPreset.sanitizeName(newName)
    if (cleanName.isEmpty()) return null
    if (existing.none { it.id == id }) return null
    if (existing.any { it.id != id && it.name.equals(cleanName, ignoreCase = true) }) return null
    return existing.map { preset ->
        if (preset.id == id) preset.copy(name = cleanName).sanitized() else preset
    }
}

fun removeUnifiedVisualPreset(
    existing: List<UnifiedVisualPreset>,
    id: String,
): List<UnifiedVisualPreset> = existing.filterNot { it.id == id }

/**
 * Returns whether a [ViewerNotice.Error] emitted by [ViewerSession] should be filed as a
 * non-fatal auto-bug report. Expected server-side rejections (such as an offline landmark
 * destination returning `TeleportFailed: no_host`) and transient handover circuit noise are
 * recorded as breadcrumbs instead of creating spurious GitHub auto-reports.
 */
fun shouldReportSessionErrorNotice(
    state: ConnectionState,
    notice: ViewerNotice.Error,
): Boolean = !shouldSuppressSessionErrorBugReport(notice, state) && !notice.expectedUserError

/**
 * Returns `true` when starting a login should immediately clear queued outbound chat and session
 * notifications because the target grid or resident differs from the previous session.
 * Same-grid, same-account auto-reconnect returns `false` so queued messages survive transient drops.
 */
fun shouldClearSessionStateOnLogin(
    isAutoReconnect: Boolean,
    previousGridKey: String?,
    targetGridKey: String?,
    previousResidentName: String?,
    targetResidentName: String?,
): Boolean {
    if (isAutoReconnect) return false
    val prevGrid = OutboundChatQueue.normalizeGridKey(previousGridKey)
    val nextGrid = OutboundChatQueue.normalizeGridKey(targetGridKey)
    if (prevGrid != null && nextGrid != null && prevGrid != nextGrid) {
        return true
    }
    val prevName = previousResidentName?.trim().orEmpty()
    val nextName = targetResidentName?.trim().orEmpty()
    return prevName.isNotEmpty() && nextName.isNotEmpty() && !prevName.equals(nextName, ignoreCase = true)
}

const val METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_FOREGROUND_POLL_INTERVAL_MS
const val METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_BACKGROUND_POLL_INTERVAL_MS

internal data class MeteredTrafficPollState(
    val isMetered: Boolean,
    val isSessionActive: Boolean,
    val isForeground: Boolean,
    val pollIntervalMs: Long?,
)

/** Result of executing a saved [app.linkpoint.viewer.world.HudTapMacro] against the active worn HUDs and RLVa guards. */
data class HudTapMacroExecutionResult(
    val succeeded: Boolean,
    val message: String,
    val isRlvaBlocked: Boolean = false,
)

/**
 * Resolves the texture/sculpt fetch capability URL from [caps], preferring `GetTexture` and
 * falling back to `ViewerAsset` (matching `ViewerSession.kt` and SL Viewer `lltexturefetch.cpp`).
 */
fun resolveTextureCapability(caps: Map<String, String>): String? = app.linkpoint.core.net.Caps.resolveTextureCapability(caps)
