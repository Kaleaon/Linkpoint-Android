package app.linkpoint.viewer

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service capability flags resolved in pure Kotlin and mapped to Android
 * [android.content.pm.ServiceInfo] constants behind API-level checks in [ViewerService].
 */
enum class ForegroundServiceCapability {
    REMOTE_MESSAGING,
    DATA_SYNC,
    MEDIA_PLAYBACK,
    MICROPHONE,
}

/**
 * Resolves the required foreground service capabilities for [sdkInt].
 *
 * On Android 14+ (API 34+), [ForegroundServiceCapability.REMOTE_MESSAGING] is used as the
 * primary type for persistent Second Life / OpenSimulator chat & session connections so the
 * service is not subject to Android 15's 6-hour `dataSync` cap. Older API 29-33 devices fall
 * back to [ForegroundServiceCapability.DATA_SYNC].
 */
fun resolveForegroundServiceCapabilities(
    sdkInt: Int,
    voiceActive: Boolean,
    mediaActive: Boolean,
    hasRecordAudioPermission: Boolean,
): Set<ForegroundServiceCapability> {
    val result = linkedSetOf<ForegroundServiceCapability>()
    if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        result += ForegroundServiceCapability.REMOTE_MESSAGING
    } else {
        result += ForegroundServiceCapability.DATA_SYNC
    }
    if (mediaActive) {
        result += ForegroundServiceCapability.MEDIA_PLAYBACK
    }
    if (voiceActive && hasRecordAudioPermission && sdkInt >= Build.VERSION_CODES.R) {
        result += ForegroundServiceCapability.MICROPHONE
    }
    return result
}

/**
 * Localized string templates for [ConnectionNotificationInfo], keeping pure JVM formatting
 * deterministic while allowing Android callers to load values from XML resources via
 * [LocalizedContextProvider].
 */
data class ConnectionNotificationStrings(
    val appName: String = "Linkpoint",
    val connectedFallbackTitle: String = "Linkpoint is connected",
    val titleConnectedGrid: (appName: String, gridName: String) -> String = { app, grid -> "$app · $grid" },
    val titleConnectingGrid: (appName: String, gridName: String) -> String = { app, grid -> "$app · Connecting to $grid" },
    val titleConnecting: (appName: String) -> String = { app -> "$app · Connecting" },
    val titleReconnectingGrid: (appName: String, gridName: String) -> String = { app, grid -> "$app · Reconnecting ($grid)" },
    val titleReconnecting: (appName: String) -> String = { app -> "$app · Reconnecting" },
    val titleDisconnecting: (appName: String) -> String = { app -> "$app · Disconnecting" },
    val statusRegion: (regionName: String) -> String = { region -> "Region: $region" },
    val statusConnected: String = "Connected",
    val statusConnectingRegion: (regionName: String) -> String = { region -> "Connecting to $region…" },
    val statusConnectingGrid: String = "Connecting to grid…",
    val statusReconnectingRegion: (regionName: String) -> String = { region -> "Reconnecting to $region…" },
    val statusReconnecting: String = "Reconnecting…",
    val statusDisconnecting: String = "Disconnecting…",
    val statusDisconnected: String = "Disconnected",
    val statusAudioMuted: String = "World audio muted",
    val statusVoiceActive: String = "Voice active",
    val statusMusicPlaying: String = "Music playing",
) {
    companion object {
        fun fromContext(context: Context): ConnectionNotificationStrings {
            val localized = LocalizedContextProvider.wrap(context)
            return ConnectionNotificationStrings(
                appName = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.APP_NAME)),
                connectedFallbackTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE)),
                titleConnectedGrid = { app, grid ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_CONNECTED_GRID), app, grid)
                },
                titleConnectingGrid = { app, grid ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_CONNECTING_GRID), app, grid)
                },
                titleConnecting = { app ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_CONNECTING), app)
                },
                titleReconnectingGrid = { app, grid ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_RECONNECTING_GRID), app, grid)
                },
                titleReconnecting = { app ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_RECONNECTING), app)
                },
                titleDisconnecting = { app ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE_DISCONNECTING), app)
                },
                statusRegion = { region ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_REGION), region)
                },
                statusConnected = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_CONNECTED)),
                statusConnectingRegion = { region ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_CONNECTING_REGION), region)
                },
                statusConnectingGrid = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_CONNECTING_GRID)),
                statusReconnectingRegion = { region ->
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_RECONNECTING_REGION), region)
                },
                statusReconnecting = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_RECONNECTING)),
                statusDisconnecting = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_DISCONNECTING)),
                statusDisconnected = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_DISCONNECTED)),
                statusAudioMuted = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_AUDIO_MUTED)),
                statusVoiceActive = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_VOICE_ACTIVE)),
                statusMusicPlaying = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_MUSIC_PLAYING)),
            )
        }
    }
}

/**
 * Lumiya `OnlineNotificationInfo`-inspired immutable model that formats the ongoing
 * foreground service notification title and status line from live grid/region state.
 */
data class ConnectionNotificationInfo(
    val connectionState: ConnectionState = ConnectionState.CONNECTED,
    val gridName: String? = null,
    val regionName: String? = null,
    val voiceActive: Boolean = false,
    val mediaActive: Boolean = false,
    val nowPlaying: String? = null,
    val statusOverride: String? = null,
    val masterMuted: Boolean = false,
    val hideLocation: Boolean = false,
) {
    fun formatTitle(
        appName: String = "Linkpoint",
        connectedFallbackTitle: String? = null,
        strings: ConnectionNotificationStrings = ConnectionNotificationStrings(
            appName = appName,
            connectedFallbackTitle = connectedFallbackTitle?.trim()?.takeIf { it.isNotBlank() }
                ?: "${appName.trim().ifBlank { "Linkpoint" }} is connected",
        ),
    ): String {
        val cleanApp = appName.trim().ifBlank { strings.appName.trim().ifBlank { "Linkpoint" } }
        val cleanGrid = gridName?.trim()?.takeIf { it.isNotBlank() }
        val fallbackConnected = connectedFallbackTitle?.trim()?.takeIf { it.isNotBlank() }
            ?: strings.connectedFallbackTitle
        return when (connectionState) {
            ConnectionState.CONNECTED -> if (cleanGrid != null) strings.titleConnectedGrid(cleanApp, cleanGrid) else fallbackConnected
            ConnectionState.CONNECTING -> if (cleanGrid != null) strings.titleConnectingGrid(cleanApp, cleanGrid) else strings.titleConnecting(cleanApp)
            ConnectionState.RECONNECTING -> if (cleanGrid != null) strings.titleReconnectingGrid(cleanApp, cleanGrid) else strings.titleReconnecting(cleanApp)
            ConnectionState.LOGGING_OUT -> strings.titleDisconnecting(cleanApp)
            ConnectionState.DISCONNECTED -> cleanApp
        }
    }

    fun formatTitle(strings: ConnectionNotificationStrings): String = formatTitle(
        appName = strings.appName,
        connectedFallbackTitle = strings.connectedFallbackTitle,
        strings = strings,
    )

    fun formatContentText(strings: ConnectionNotificationStrings = ConnectionNotificationStrings()): String {
        val cleanRegion = PrivacyShieldPolicy.redactLocation(
            rawLocation = regionName,
            hideLocation = hideLocation,
        )
        val cleanStatus = if (hideLocation) {
            null
        } else {
            statusOverride?.trim()?.takeIf { it.isNotBlank() }
        }
        val cleanNowPlaying = nowPlaying?.trim()?.takeIf { it.isNotBlank() }
        val primary = cleanStatus ?: when (connectionState) {
            ConnectionState.CONNECTED -> if (cleanRegion != null) strings.statusRegion(cleanRegion) else strings.statusConnected
            ConnectionState.CONNECTING -> if (cleanRegion != null) strings.statusConnectingRegion(cleanRegion) else strings.statusConnectingGrid
            ConnectionState.RECONNECTING -> if (cleanRegion != null) strings.statusReconnectingRegion(cleanRegion) else strings.statusReconnecting
            ConnectionState.LOGGING_OUT -> strings.statusDisconnecting
            ConnectionState.DISCONNECTED -> strings.statusDisconnected
        }
        val parts = buildList {
            add(primary)
            if (masterMuted) add(strings.statusAudioMuted)
            if (voiceActive) add(strings.statusVoiceActive)
            if (mediaActive && !masterMuted) add(cleanNowPlaying ?: strings.statusMusicPlaying)
        }
        return parts.joinToString(" • ")
    }
}

/**
 * Tracks visible UI Activity count and floating bubble windows so the application-scoped session
 * layer can accurately observe full-viewer foreground/background transitions (controlling
 * `AgentPause` and 3D viewport teardown) separately from UI-audio surface visibility.
 */
class SessionLifecycleTracker(
    initialVisibleCount: Int = 0,
    private val onTransition: ((inForeground: Boolean) -> Unit)? = null,
    private val onUiAudioSurfaceTransition: ((active: Boolean) -> Unit)? = null,
) {
    private val lock = Any()
    private val activeBubbleWindowTokens = HashSet<Any>()
    private val _visibleActivityCount = MutableStateFlow(initialVisibleCount.coerceAtLeast(0))
    val visibleActivityCount: StateFlow<Int> = _visibleActivityCount.asStateFlow()

    private val _visibleBubbleCount = MutableStateFlow(0)
    val visibleBubbleCount: StateFlow<Int> = _visibleBubbleCount.asStateFlow()

    private val _inPictureInPicture = MutableStateFlow(false)
    val inPictureInPicture: StateFlow<Boolean> = _inPictureInPicture.asStateFlow()

    private val _appInForeground = MutableStateFlow(initialVisibleCount > 0)
    val appInForeground: StateFlow<Boolean> = _appInForeground.asStateFlow()

    private val _uiAudioSurfaceActive = MutableStateFlow(initialVisibleCount > 0)
    val uiAudioSurfaceActive: StateFlow<Boolean> = _uiAudioSurfaceActive.asStateFlow()

    fun onActivityStarted() {
        val (foregroundTransition, uiAudioTransition) = synchronized(lock) {
            val prevForeground = _appInForeground.value
            val prevUiAudioActive = _uiAudioSurfaceActive.value
            val next = _visibleActivityCount.value + 1
            _visibleActivityCount.value = next
            val nextForeground = next > 0 || _inPictureInPicture.value
            val nextUiAudioActive = nextForeground || activeBubbleWindowTokens.isNotEmpty()
            val fgChanged = if (nextForeground != prevForeground) {
                _appInForeground.value = nextForeground
                nextForeground
            } else {
                null
            }
            val audioChanged = if (nextUiAudioActive != prevUiAudioActive) {
                _uiAudioSurfaceActive.value = nextUiAudioActive
                nextUiAudioActive
            } else {
                null
            }
            fgChanged to audioChanged
        }
        if (foregroundTransition != null) {
            onTransition?.invoke(foregroundTransition)
        }
        if (uiAudioTransition != null) {
            onUiAudioSurfaceTransition?.invoke(uiAudioTransition)
        }
    }

    fun onActivityStopped() {
        val (foregroundTransition, uiAudioTransition) = synchronized(lock) {
            val prevForeground = _appInForeground.value
            val prevUiAudioActive = _uiAudioSurfaceActive.value
            val next = (_visibleActivityCount.value - 1).coerceAtLeast(0)
            _visibleActivityCount.value = next
            val nextForeground = next > 0 || _inPictureInPicture.value
            val nextUiAudioActive = nextForeground || activeBubbleWindowTokens.isNotEmpty()
            val fgChanged = if (nextForeground != prevForeground) {
                _appInForeground.value = nextForeground
                nextForeground
            } else {
                null
            }
            val audioChanged = if (nextUiAudioActive != prevUiAudioActive) {
                _uiAudioSurfaceActive.value = nextUiAudioActive
                nextUiAudioActive
            } else {
                null
            }
            fgChanged to audioChanged
        }
        if (foregroundTransition != null) {
            onTransition?.invoke(foregroundTransition)
        }
        if (uiAudioTransition != null) {
            onUiAudioSurfaceTransition?.invoke(uiAudioTransition)
        }
    }

    /**
     * Marks a floating bubble window instance ([token]) as started so UI interaction cues and
     * open-bubble chimes remain active without promoting the full 3D viewer into [appInForeground].
     */
    fun onBubbleWindowStarted(token: Any) {
        val uiAudioTransition = synchronized(lock) {
            if (!activeBubbleWindowTokens.add(token)) return@synchronized null
            _visibleBubbleCount.value = activeBubbleWindowTokens.size
            val prevUiAudioActive = _uiAudioSurfaceActive.value
            val nextUiAudioActive = _appInForeground.value || activeBubbleWindowTokens.isNotEmpty()
            if (nextUiAudioActive != prevUiAudioActive) {
                _uiAudioSurfaceActive.value = nextUiAudioActive
                nextUiAudioActive
            } else {
                null
            }
        }
        if (uiAudioTransition != null) {
            onUiAudioSurfaceTransition?.invoke(uiAudioTransition)
        }
    }

    /**
     * Unregisters a floating bubble window instance ([token]) on stop. Transitions
     * [uiAudioSurfaceActive] to `false` only when no other bubble windows or full-viewer
     * activities remain active.
     */
    fun onBubbleWindowStopped(token: Any) {
        val uiAudioTransition = synchronized(lock) {
            if (!activeBubbleWindowTokens.remove(token)) return@synchronized null
            _visibleBubbleCount.value = activeBubbleWindowTokens.size
            val prevUiAudioActive = _uiAudioSurfaceActive.value
            val nextUiAudioActive = _appInForeground.value || activeBubbleWindowTokens.isNotEmpty()
            if (nextUiAudioActive != prevUiAudioActive) {
                _uiAudioSurfaceActive.value = nextUiAudioActive
                nextUiAudioActive
            } else {
                null
            }
        }
        if (uiAudioTransition != null) {
            onUiAudioSurfaceTransition?.invoke(uiAudioTransition)
        }
    }

    /**
     * Keeps the session in foreground (skipping `AgentPause`) while a Picture-in-Picture
     * 3D viewport window is visible, and resumes normal background throttling once PiP closes
     * and no UI Activity remains started.
     */
    fun setPictureInPicture(inPip: Boolean) {
        val (foregroundTransition, uiAudioTransition) = synchronized(lock) {
            val prevForeground = _appInForeground.value
            val prevUiAudioActive = _uiAudioSurfaceActive.value
            _inPictureInPicture.value = inPip
            val nextForeground = _visibleActivityCount.value > 0 || inPip
            val nextUiAudioActive = nextForeground || activeBubbleWindowTokens.isNotEmpty()
            val fgChanged = if (nextForeground != prevForeground) {
                _appInForeground.value = nextForeground
                nextForeground
            } else {
                null
            }
            val audioChanged = if (nextUiAudioActive != prevUiAudioActive) {
                _uiAudioSurfaceActive.value = nextUiAudioActive
                nextUiAudioActive
            } else {
                null
            }
            fgChanged to audioChanged
        }
        if (foregroundTransition != null) {
            onTransition?.invoke(foregroundTransition)
        }
        if (uiAudioTransition != null) {
            onUiAudioSurfaceTransition?.invoke(uiAudioTransition)
        }
    }

    companion object {
        /**
         * Determines whether the foreground service and active session resources should be torn
         * down. Sessions stay alive across backgrounding, active handshakes, reconnects, and
         * scheduled auto-reconnect windows; teardown occurs only on explicit user disconnect or
         * unrecoverable disconnect when auto-reconnect will not run.
         */
        fun shouldStopService(
            state: ConnectionState,
            willAutoReconnect: Boolean,
            explicitDisconnect: Boolean,
        ): Boolean {
            if (explicitDisconnect) return true
            return state == ConnectionState.DISCONNECTED && !willAutoReconnect
        }
    }
}

/** Minimal abstraction over Android [WifiManager.WifiLock] for JVM unit testing. */
interface WifiLockHandle {
    val isHeld: Boolean
    fun acquire()
    fun release()
}

/** Minimal abstraction over Android [PowerManager.WakeLock] for JVM unit testing. */
interface WakeLockHandle {
    val isHeld: Boolean
    fun acquire(timeoutMs: Long)
    fun release()
}

/**
 * Coordinates Android `WifiLock` (bound to `keep_wifi_on` and active session state) and a
 * safely bounded-timeout `PowerManager.PARTIAL_WAKE_LOCK` scoped to reconnect windows and
 * critical background handshakes.
 */
class PowerAndWifiLockManager(
    private val wifiLockFactory: () -> WifiLockHandle?,
    private val wakeLockFactory: () -> WakeLockHandle?,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val lock = Any()
    private var wifiLock: WifiLockHandle? = null
    private var wakeLock: WakeLockHandle? = null
    private var wakeLockDeadlineMs: Long = Long.MIN_VALUE
    private val activeWakeReasons = linkedMapOf<String, Int>()

    val isWifiLockHeld: Boolean
        get() = synchronized(lock) { wifiLock?.isHeld == true }

    internal var onWifiLockStateChanged: ((Boolean) -> Unit)? = null

    val isWakeLockHeld: Boolean
        get() = synchronized(lock) { wakeLock?.isHeld == true }

    val activeWakeLockReasons: Set<String>
        get() = synchronized(lock) { activeWakeReasons.keys.toSet() }

    fun isWakeLockReasonHeld(reason: String): Boolean {
        val cleanReason = reason.trim().ifBlank { "handshake" }
        return synchronized(lock) {
            activeWakeReasons.containsKey(cleanReason) && wakeLock?.isHeld == true
        }
    }

    /**
     * Acquires the Wi-Fi lock iff [sessionActive] is true and either [voiceContinuityActive] is
     * active or [keepWifiOn] is enabled while the session is not idle-paused (`!agentPaused`) or
     * actively logging in / reconnecting ([reconnectActive]); otherwise releases it immediately.
     */
    fun syncWifiLock(
        keepWifiOn: Boolean,
        sessionActive: Boolean,
        agentPaused: Boolean = false,
        voiceContinuityActive: Boolean = false,
        reconnectActive: Boolean = false,
    ) {
        val heldNow = synchronized(lock) {
            val want = sessionActive && (voiceContinuityActive || (keepWifiOn && (!agentPaused || reconnectActive)))
            if (want) {
                val handle = wifiLock ?: runCatching { wifiLockFactory() }.getOrNull()?.also { wifiLock = it }
                if (handle != null && !handle.isHeld) {
                    val _ = runCatching { handle.acquire() }
                }
            } else {
                releaseWifiLockLocked()
            }
            wifiLock?.isHeld == true
        }
        onWifiLockStateChanged?.invoke(heldNow)
    }

    /**
     * Acquires a bounded-timeout `PARTIAL_WAKE_LOCK` for [reason] (e.g. reconnect window or
     * background login handshake). Timeout is clamped to [MIN_WAKE_LOCK_TIMEOUT_MS]..[MAX_WAKE_LOCK_TIMEOUT_MS]
     * so the wake lock can never be held indefinitely. Overlapping acquires for the same [reason]
     * are reference-counted so releasing one caller does not drop the wake lock while another
     * caller for the same [reason] is still active, and a shorter overlapping acquire will not
     * truncate a longer active wake lock deadline.
     *
     * @return `true` if a reference for [reason] was recorded and must later be released via
     *   [releaseHandshakeWakeLock], or `false` if the wake lock could not be acquired.
     */
    fun acquireHandshakeWakeLock(
        reason: String,
        timeoutMs: Long = DEFAULT_WAKE_LOCK_TIMEOUT_MS,
    ): Boolean {
        val cleanReason = reason.trim().ifBlank { "handshake" }
        val boundedTimeoutMs = timeoutMs.coerceIn(MIN_WAKE_LOCK_TIMEOUT_MS, MAX_WAKE_LOCK_TIMEOUT_MS)
        return synchronized(lock) {
            val handle = wakeLock ?: runCatching { wakeLockFactory() }.getOrNull()?.also { wakeLock = it }
            if (handle == null) return@synchronized false
            val candidateDeadlineMs = clockMs() + boundedTimeoutMs
            var acquired = false
            if (!handle.isHeld || candidateDeadlineMs > wakeLockDeadlineMs) {
                acquired = runCatching { handle.acquire(boundedTimeoutMs) }.isSuccess
                if (acquired) {
                    wakeLockDeadlineMs = candidateDeadlineMs
                }
            }
            if (acquired || handle.isHeld) {
                activeWakeReasons[cleanReason] = (activeWakeReasons[cleanReason] ?: 0) + 1
                true
            } else {
                false
            }
        }
    }

    /** Releases one reference for [reason]; releases the underlying wake lock when no reasons remain. */
    fun releaseHandshakeWakeLock(reason: String) {
        val cleanReason = reason.trim().ifBlank { "handshake" }
        synchronized(lock) {
            val count = activeWakeReasons[cleanReason] ?: return
            if (count <= 1) {
                activeWakeReasons.remove(cleanReason)
            } else {
                activeWakeReasons[cleanReason] = count - 1
            }
            if (activeWakeReasons.isEmpty()) {
                releaseWakeLockLocked()
            }
        }
    }

    /**
     * Removes all tracked references for [reason] atomically; releases the underlying wake lock
     * when no reasons remain.
     */
    fun clearWakeLockReason(reason: String) {
        val cleanReason = reason.trim().ifBlank { "handshake" }
        synchronized(lock) {
            if (activeWakeReasons.remove(cleanReason) != null && activeWakeReasons.isEmpty()) {
                releaseWakeLockLocked()
            }
        }
    }

    /** Runs [block] while holding a bounded-timeout wake lock for [reason], releasing in `finally` if acquired. */
    suspend inline fun <T> withWakeLock(
        reason: String,
        timeoutMs: Long = DEFAULT_WAKE_LOCK_TIMEOUT_MS,
        block: () -> T,
    ): T {
        val acquired = acquireHandshakeWakeLock(reason, timeoutMs)
        return try {
            block()
        } finally {
            if (acquired) {
                releaseHandshakeWakeLock(reason)
            }
        }
    }

    /** Unconditionally releases both Wi-Fi and partial wake locks. */
    fun releaseAll() {
        synchronized(lock) {
            activeWakeReasons.clear()
            releaseWakeLockLocked()
            releaseWifiLockLocked()
        }
    }

    private fun releaseWifiLockLocked() {
        wifiLock?.let { handle ->
            if (handle.isHeld) {
                val _ = runCatching { handle.release() }
            }
        }
        wifiLock = null
    }

    private fun releaseWakeLockLocked() {
        wakeLock?.let { handle ->
            if (handle.isHeld) {
                val _ = runCatching { handle.release() }
            }
        }
        wakeLock = null
        wakeLockDeadlineMs = Long.MIN_VALUE
    }

    companion object {
        const val MIN_WAKE_LOCK_TIMEOUT_MS = 5_000L
        const val DEFAULT_WAKE_LOCK_TIMEOUT_MS = 60_000L
        const val MAX_WAKE_LOCK_TIMEOUT_MS = 120_000L

        private const val WIFI_LOCK_TAG = "Linkpoint:GridWifiLock"
        private const val WAKE_LOCK_TAG = "Linkpoint:ReconnectWakeLock"

        fun create(context: Context): PowerAndWifiLockManager {
            val appCtx = context.applicationContext
            return PowerAndWifiLockManager(
                wifiLockFactory = {
                    val wm = appCtx.getSystemService(WifiManager::class.java) ?: return@PowerAndWifiLockManager null
                    val nativeLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WIFI_LOCK_TAG).apply {
                        setReferenceCounted(false)
                    }
                    object : WifiLockHandle {
                        override val isHeld: Boolean get() = nativeLock.isHeld
                        override fun acquire() = nativeLock.acquire()
                        override fun release() = nativeLock.release()
                    }
                },
                wakeLockFactory = {
                    val pm = appCtx.getSystemService(PowerManager::class.java) ?: return@PowerAndWifiLockManager null
                    val nativeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                        setReferenceCounted(false)
                    }
                    object : WakeLockHandle {
                        override val isHeld: Boolean get() = nativeLock.isHeld
                        override fun acquire(timeoutMs: Long) = nativeLock.acquire(timeoutMs)
                        override fun release() = nativeLock.release()
                    }
                },
                clockMs = SystemClock::elapsedRealtime,
            )
        }
    }
}

const val SESSION_RECONNECTING_WAKE_LOCK_REASON = "session_reconnecting"
const val BACKGROUND_PAUSE_WAKE_LOCK_REASON = "background_pause_transition"
const val BACKGROUND_PAUSE_WAKE_LOCK_TIMEOUT_MS = 15_000L
const val BACKGROUND_PAUSE_TRANSITION_DELAY_MS = 10_000L
const val DOZE_EXIT_WAKE_LOCK_REASON = "doze_exit_probe"
const val DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS = 15_000L

/**
 * Coordinates Doze-exit / maintenance-window recovery:
 * 1. Immediately wakes any stalled [app.linkpoint.core.net.AutoReconnectController] backoff delay.
 * 2. When a session is `CONNECTED` or `RECONNECTING` and online, evicts idle HTTP connections,
 *    runs a coalesced circuit liveness probe, and triggers voice handover and parcel audio
 *    reconnect under a bounded [PowerAndWifiLockManager.withWakeLock] timeout. When offline,
 *    skips wake-lock acquisition and probing so [app.linkpoint.viewer.net.NetworkHandoverCoordinator]
 *    can recover the circuit once connectivity validates.
 */
class DozeExitRecoveryCoordinator(
    private val scope: CoroutineScope,
    private val connectionStateProvider: () -> ConnectionState,
    private val wakeAutoReconnect: () -> Unit,
    private val withWakeLock: suspend (reason: String, timeoutMs: Long, block: suspend () -> Unit) -> Unit,
    private val probeSession: suspend () -> Unit,
    private val onDozeExitBreadcrumb: (ConnectionState) -> Unit = {},
    private val isOnlineProvider: () -> Boolean = { true },
    private val isOfflineAudioActiveProvider: () -> Boolean = { false },
    private val onEvictHttpConnections: () -> Unit = {},
    private val onVoiceHandover: () -> Unit = {},
    private val onParcelAudioReconnect: suspend () -> Unit = {},
    private val onFlushPendingDigests: suspend () -> Unit = {},
) {
    private val probeLock = Any()
    private var activeProbeJob: kotlinx.coroutines.Job? = null

    fun onDozeExited() {
        val state = connectionStateProvider()
        onDozeExitBreadcrumb(state)
        wakeAutoReconnect()
        val sessionActive = state == ConnectionState.CONNECTED || state == ConnectionState.RECONNECTING
        val offlineAudioActive = !sessionActive &&
            (state == ConnectionState.DISCONNECTED || state == ConnectionState.LOGGING_OUT) &&
            isOfflineAudioActiveProvider()
        if (!sessionActive && !offlineAudioActive) return
        if (!isOnlineProvider()) return
        synchronized(probeLock) {
            if (activeProbeJob?.isActive == true) return
            activeProbeJob = scope.launch {
                val _ = runCatching {
                    withWakeLock(DOZE_EXIT_WAKE_LOCK_REASON, DOZE_EXIT_WAKE_LOCK_TIMEOUT_MS) {
                        onEvictHttpConnections()
                        if (sessionActive) {
                            probeSession()
                            if (isOnlineProvider()) {
                                onVoiceHandover()
                                onParcelAudioReconnect()
                            }
                            try {
                                onFlushPendingDigests()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                // Isolate digest flush errors so Doze-exit recovery remains resilient.
                            }
                        } else if (isOnlineProvider()) {
                            onParcelAudioReconnect()
                        }
                    }
                }
            }
        }
    }
}

/**
 * Keeps the `"session_reconnecting"` wake lock balanced across [ConnectionState] and connectivity
 * transitions: acquires once upon entering [ConnectionState.RECONNECTING] while [isOnline] is
 * `true`, and releases immediately when [isOnline] becomes `false` or on any transition to
 * [ConnectionState.CONNECTED], [ConnectionState.DISCONNECTED], [ConnectionState.LOGGING_OUT], or
 * [ConnectionState.CONNECTING].
 */
fun syncReconnectWakeLockForState(
    state: ConnectionState,
    isOnline: Boolean,
    currentlyHeld: Boolean,
    locks: PowerAndWifiLockManager,
): Boolean = when {
    state == ConnectionState.RECONNECTING && isOnline -> {
        if (!currentlyHeld) {
            locks.clearWakeLockReason(SESSION_RECONNECTING_WAKE_LOCK_REASON)
            locks.acquireHandshakeWakeLock(SESSION_RECONNECTING_WAKE_LOCK_REASON)
        }
        locks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON)
    }

    else -> {
        if (currentlyHeld || SESSION_RECONNECTING_WAKE_LOCK_REASON in locks.activeWakeLockReasons) {
            locks.clearWakeLockReason(SESSION_RECONNECTING_WAKE_LOCK_REASON)
        }
        false
    }
}

/**
 * Keeps the `"background_pause_transition"` wake lock balanced while a connected, online,
 * backgrounded session is waiting for the 10-second `AgentPause` transition to complete:
 * acquires once with a bounded [BACKGROUND_PAUSE_WAKE_LOCK_TIMEOUT_MS] timeout when
 * `state == CONNECTED && !inForeground && !agentPaused && isOnline`, and releases immediately
 * when any condition clears (foreground return, pause completion, offline, or disconnect).
 */
fun syncBackgroundPauseWakeLockForState(
    state: ConnectionState,
    inForeground: Boolean,
    agentPaused: Boolean,
    isOnline: Boolean,
    currentlyHeld: Boolean,
    locks: PowerAndWifiLockManager,
): Boolean = when {
    state == ConnectionState.CONNECTED && !inForeground && !agentPaused && isOnline -> {
        if (!currentlyHeld) {
            locks.clearWakeLockReason(BACKGROUND_PAUSE_WAKE_LOCK_REASON)
            locks.acquireHandshakeWakeLock(
                reason = BACKGROUND_PAUSE_WAKE_LOCK_REASON,
                timeoutMs = BACKGROUND_PAUSE_WAKE_LOCK_TIMEOUT_MS,
            )
        }
        locks.isWakeLockReasonHeld(BACKGROUND_PAUSE_WAKE_LOCK_REASON)
    }

    else -> {
        if (currentlyHeld || BACKGROUND_PAUSE_WAKE_LOCK_REASON in locks.activeWakeLockReasons) {
            locks.clearWakeLockReason(BACKGROUND_PAUSE_WAKE_LOCK_REASON)
        }
        false
    }
}

/**
 * Propagates [appInForeground] changes from [ViewerHost] into [ViewerSession.setForeground].
 * Extracted as an internal top-level helper so pure-JVM tests can verify the exact wiring.
 */
fun bindForegroundLifecycle(
    scope: CoroutineScope,
    appInForeground: StateFlow<Boolean>,
    session: ViewerSession,
): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
    appInForeground.collect { inForeground ->
        session.setForeground(inForeground)
    }
}

/**
 * Returns true when [ViewerHost.login] may eagerly sync [ViewerService] at login start:
 * either the app is in the foreground (safe to call `startForegroundService` on Android 12+)
 * or [ViewerService] is already running (safe to update in place during background auto-reconnect).
 */
fun shouldSyncForegroundServiceAtLoginStart(
    appInForeground: Boolean,
    serviceRunning: Boolean,
): Boolean = appInForeground || serviceRunning

/**
 * Pure teardown decision for [ViewerHost.onForegroundServiceTimeout], extracted so JVM unit tests
 * can verify partial microphone/media timeouts and full-service stop handling deterministically.
 */
data class ForegroundServiceTimeoutActions(
    val stopVoice: Boolean,
    val stopMedia: Boolean,
    val markServiceTimedOut: Boolean,
)

@SuppressLint("InlinedApi")
fun resolveForegroundServiceTimeoutActions(
    timedOutFgsTypes: Int,
    serviceStopped: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): ForegroundServiceTimeoutActions {
    if (serviceStopped) {
        return ForegroundServiceTimeoutActions(
            stopVoice = true,
            stopMedia = true,
            markServiceTimedOut = true,
        )
    }
    val micTimedOut = sdkInt >= Build.VERSION_CODES.R &&
        (timedOutFgsTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0
    val mediaTimedOut = (timedOutFgsTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0
    return ForegroundServiceTimeoutActions(
        stopVoice = micTimedOut,
        stopMedia = mediaTimedOut,
        markServiceTimedOut = false,
    )
}

/**
 * Returns true when [ViewerHost.syncForegroundService] may invoke `app.startForegroundService`:
 * only when [ViewerService] is not already running and the app is [foregroundEligible].
 * Prevents background `ForegroundServiceStartNotAllowedException` restart loops after an OS timeout.
 */
fun shouldStartForegroundServiceInSync(
    serviceRunning: Boolean,
    foregroundEligible: Boolean,
    allowMediaOnlyBackgroundStart: Boolean = false,
): Boolean = !serviceRunning && (foregroundEligible || allowMediaOnlyBackgroundStart)

/**
 * Returns `true` when [ViewerService] and its shared background resources
 * (`backgroundKeepaliveScheduler`, `connectivityObserver`, and `powerAndWifiLocks`) must be
 * retained because any primary or companion session is active, logging in, auto-reconnecting,
 * or offline parcel/custom media playback is active.
 */
fun shouldRetainSessionForegroundService(
    primaryConnectionState: ConnectionState,
    primaryLoginInProgress: Boolean = false,
    primaryAutoReconnectActive: Boolean = false,
    hasActiveCompanionSessions: Boolean = false,
    hasCompanionAutoReconnect: Boolean = false,
    mediaActive: Boolean = false,
    mediaForegroundPromotionAllowed: Boolean = true,
): Boolean = primaryConnectionState != ConnectionState.DISCONNECTED ||
    primaryLoginInProgress ||
    primaryAutoReconnectActive ||
    hasActiveCompanionSessions ||
    hasCompanionAutoReconnect ||
    (mediaActive && mediaForegroundPromotionAllowed)

const val BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON = "background_keepalive"
const val BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS = PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS
const val BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS = 3_500L
const val BACKGROUND_RECONNECT_RESCHEDULE_FLOOR_MS = 5_000L

/**
 * Platform abstraction over [AlarmManager] one-shot `ELAPSED_REALTIME_WAKEUP` alarms so
 * [BackgroundKeepaliveScheduler] can be unit-tested deterministically on the JVM.
 */
interface BackgroundKeepaliveAlarmBackend {
    fun canScheduleExactAlarms(sdkInt: Int): Boolean
    fun setExactAndAllowWhileIdle(triggerAtElapsedMs: Long)
    fun setAndAllowWhileIdle(triggerAtElapsedMs: Long)
    fun cancel()
}

/**
 * Production [BackgroundKeepaliveAlarmBackend] backed by Android's [AlarmManager] using
 * `ELAPSED_REALTIME_WAKEUP` and a non-exported [BackgroundKeepaliveReceiver] `PendingIntent`.
 */
class AndroidBackgroundKeepaliveAlarmBackend(
    context: Context,
) : BackgroundKeepaliveAlarmBackend {
    private val appContext: Context = context.applicationContext ?: context

    private fun buildPendingIntent(flags: Int): PendingIntent? {
        val intent = Intent(appContext, BackgroundKeepaliveReceiver::class.java).apply {
            action = BackgroundKeepaliveReceiver.ACTION_BACKGROUND_KEEPALIVE
        }
        return runCatching {
            PendingIntent.getBroadcast(
                appContext,
                REQUEST_CODE_BACKGROUND_KEEPALIVE,
                intent,
                flags,
            )
        }.getOrNull()
    }

    override fun canScheduleExactAlarms(sdkInt: Int): Boolean {
        if (sdkInt < Build.VERSION_CODES.S || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true
        }
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    override fun setExactAndAllowWhileIdle(triggerAtElapsedMs: Long) {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsedMs, pi)
    }

    override fun setAndAllowWhileIdle(triggerAtElapsedMs: Long) {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsedMs, pi)
    }

    override fun cancel() {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        val _ = runCatching { alarmManager.cancel(pi) }
        val _ = runCatching { pi.cancel() }
    }

    companion object {
        private const val REQUEST_CODE_BACKGROUND_KEEPALIVE = 41_902
    }
}

/**
 * Live exact-alarm capability and armed scheduling mode reported by [BackgroundKeepaliveScheduler].
 */
data class BackgroundKeepaliveExactAlarmState(
    val canScheduleExactAlarms: Boolean = true,
    val isArmed: Boolean = false,
    val armedWithExactAlarm: Boolean = false,
) {
    /** True when a keepalive or reconnect alarm is armed using the inexact Doze-throttled fallback. */
    val isDegradedToInexact: Boolean
        get() = isArmed && !armedWithExactAlarm
}

/**
 * Schedules one-shot `AlarmManager.ELAPSED_REALTIME_WAKEUP` heartbeats while a session is
 * background-paused and online, and deadline-matched wakeup alarms while a backgrounded
 * session is waiting in [AutoReconnectState.Scheduled], so UDP `AgentUpdate` /
 * `StartPingCheck`, watchdog liveness checks, `EventQueue` retry backoffs, and
 * `AutoReconnectController` backoffs keep running across Android screen-off CPU sleep
 * without holding a continuous `PARTIAL_WAKE_LOCK`.
 */
class BackgroundKeepaliveScheduler(
    private val scope: CoroutineScope,
    private val alarmBackend: BackgroundKeepaliveAlarmBackend,
    private val connectionStateProvider: () -> ConnectionState,
    private val isAgentPausedProvider: () -> Boolean,
    private val isOnlineProvider: () -> Boolean,
    private val autoReconnectStateProvider: () -> AutoReconnectState = { AutoReconnectState.Idle },
    private val isInForegroundProvider: () -> Boolean = { false },
    private val withWakeLock: suspend (reason: String, timeoutMs: Long, block: suspend () -> Unit) -> Unit,
    private val onHeartbeat: suspend () -> Unit,
    private val wakeAutoReconnect: suspend () -> Unit,
    private val onPauseTransitionDue: suspend () -> Unit = {},
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val intervalMs: Long = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
    private val pauseTransitionDelayMs: Long = BACKGROUND_PAUSE_TRANSITION_DELAY_MS,
    private val workTimeoutMs: Long = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
    private val reconnectRescheduleFloorMs: Long = BACKGROUND_RECONNECT_RESCHEDULE_FLOOR_MS,
) {
    private enum class ScheduleMode {
        PAUSE_TRANSITION,
        KEEPALIVE,
        RECONNECT_BACKOFF,
    }

    private data class ScheduleTarget(
        val mode: ScheduleMode,
        val delayMs: Long,
        val exact: Boolean,
        val triggerAtElapsedMs: Long,
    )

    private val lock = Any()
    private var armed = false
    private var armedTarget: ScheduleTarget? = null
    private var pendingPauseDeadlineElapsedMs: Long? = null
    private var pendingKeepaliveDeadlineElapsedMs: Long? = null
    private var anchoredNullDeadlineReconnectKey: AutoReconnectState.Scheduled? = null
    private var anchoredNullDeadlineReconnectElapsedMs: Long? = null
    private var postTriggerReconnectFloorKey: AutoReconnectState.Scheduled? = null
    private var postTriggerReconnectFloorElapsedMs: Long? = null

    @Volatile private var stopped = false
    private var activeHeartbeatJob: Job? = null

    private val _exactAlarmState = MutableStateFlow(
        BackgroundKeepaliveExactAlarmState(
            canScheduleExactAlarms = canScheduleExactLocked(),
            isArmed = false,
            armedWithExactAlarm = false,
        ),
    )

    /** Live exact-alarm capability and armed scheduling mode. */
    val exactAlarmState: StateFlow<BackgroundKeepaliveExactAlarmState> = _exactAlarmState.asStateFlow()

    val isArmed: Boolean
        get() = synchronized(lock) { armed }

    private fun canScheduleExactLocked(): Boolean {
        val sdkInt = sdkIntProvider()
        return sdkInt < Build.VERSION_CODES.S || alarmBackend.canScheduleExactAlarms(sdkInt)
    }

    private fun publishExactAlarmStateLocked(canScheduleExact: Boolean) {
        _exactAlarmState.value = BackgroundKeepaliveExactAlarmState(
            canScheduleExactAlarms = canScheduleExact,
            isArmed = armed,
            armedWithExactAlarm = armed && armedTarget?.exact == true,
        )
    }

    private fun clearAnchoredDeadlinesLocked() {
        pendingPauseDeadlineElapsedMs = null
        pendingKeepaliveDeadlineElapsedMs = null
        anchoredNullDeadlineReconnectKey = null
        anchoredNullDeadlineReconnectElapsedMs = null
        postTriggerReconnectFloorKey = null
        postTriggerReconnectFloorElapsedMs = null
    }

    private fun resolveScheduleTarget(
        state: ConnectionState,
        agentPaused: Boolean,
        online: Boolean,
        autoReconnectState: AutoReconnectState,
        inForeground: Boolean,
        exact: Boolean,
        nowMs: Long = elapsedRealtimeMs(),
        applyReconnectRescheduleFloor: Boolean = false,
    ): ScheduleTarget? {
        if (stopped || !online || inForeground || state == ConnectionState.LOGGING_OUT) {
            clearAnchoredDeadlinesLocked()
            return null
        }

        val pauseCandidate: ScheduleTarget? = if (state == ConnectionState.CONNECTED && !agentPaused) {
            val delayMs = pauseTransitionDelayMs.coerceAtLeast(0L)
            val deadline = pendingPauseDeadlineElapsedMs ?: (nowMs + delayMs).also {
                pendingPauseDeadlineElapsedMs = it
            }
            ScheduleTarget(
                mode = ScheduleMode.PAUSE_TRANSITION,
                delayMs = delayMs,
                exact = exact,
                triggerAtElapsedMs = deadline,
            )
        } else {
            pendingPauseDeadlineElapsedMs = null
            null
        }

        val keepaliveCandidate: ScheduleTarget? = if (
            state == ConnectionState.RECONNECTING ||
            (state == ConnectionState.CONNECTED && agentPaused)
        ) {
            val delayMs = intervalMs.coerceAtLeast(0L)
            val deadline = pendingKeepaliveDeadlineElapsedMs ?: (nowMs + delayMs).also {
                pendingKeepaliveDeadlineElapsedMs = it
            }
            ScheduleTarget(
                mode = ScheduleMode.KEEPALIVE,
                delayMs = delayMs,
                exact = exact,
                triggerAtElapsedMs = deadline,
            )
        } else {
            pendingKeepaliveDeadlineElapsedMs = null
            null
        }

        val reconnectCandidate: ScheduleTarget? = if (autoReconnectState is AutoReconnectState.Scheduled) {
            val delayMs = autoReconnectState.delayMs.coerceAtLeast(0L)
            val explicitDeadline = autoReconnectState.scheduledDeadlineElapsedMs
            val rawDeadline = if (explicitDeadline != null) {
                anchoredNullDeadlineReconnectKey = null
                anchoredNullDeadlineReconnectElapsedMs = null
                explicitDeadline
            } else {
                val existing = anchoredNullDeadlineReconnectElapsedMs
                if (anchoredNullDeadlineReconnectKey == autoReconnectState && existing != null) {
                    existing
                } else {
                    (nowMs + delayMs).also {
                        anchoredNullDeadlineReconnectKey = autoReconnectState
                        anchoredNullDeadlineReconnectElapsedMs = it
                    }
                }
            }
            val deadline = if (rawDeadline <= nowMs) {
                if (applyReconnectRescheduleFloor) {
                    val floored = nowMs + reconnectRescheduleFloorMs.coerceAtLeast(1L)
                    postTriggerReconnectFloorKey = autoReconnectState
                    postTriggerReconnectFloorElapsedMs = floored
                    floored
                } else {
                    val activeFloor = postTriggerReconnectFloorElapsedMs
                    if (
                        postTriggerReconnectFloorKey == autoReconnectState &&
                        activeFloor != null &&
                        activeFloor > nowMs
                    ) {
                        activeFloor
                    } else {
                        postTriggerReconnectFloorKey = null
                        postTriggerReconnectFloorElapsedMs = null
                        rawDeadline
                    }
                }
            } else {
                postTriggerReconnectFloorKey = null
                postTriggerReconnectFloorElapsedMs = null
                rawDeadline
            }
            ScheduleTarget(
                mode = ScheduleMode.RECONNECT_BACKOFF,
                delayMs = delayMs,
                exact = exact,
                triggerAtElapsedMs = deadline,
            )
        } else {
            anchoredNullDeadlineReconnectKey = null
            anchoredNullDeadlineReconnectElapsedMs = null
            postTriggerReconnectFloorKey = null
            postTriggerReconnectFloorElapsedMs = null
            null
        }

        var earliest: ScheduleTarget? = null
        for (candidate in listOfNotNull(pauseCandidate, keepaliveCandidate, reconnectCandidate)) {
            if (earliest == null || candidate.triggerAtElapsedMs < earliest.triggerAtElapsedMs) {
                earliest = candidate
            }
        }
        return earliest
    }

    fun isEligible(
        state: ConnectionState = connectionStateProvider(),
        agentPaused: Boolean = isAgentPausedProvider(),
        online: Boolean = isOnlineProvider(),
        autoReconnectState: AutoReconnectState = autoReconnectStateProvider(),
        inForeground: Boolean = isInForegroundProvider(),
    ): Boolean {
        if (stopped || !online || inForeground || state == ConnectionState.LOGGING_OUT) {
            return false
        }
        return autoReconnectState is AutoReconnectState.Scheduled ||
            (state == ConnectionState.CONNECTED && !agentPaused) ||
            state == ConnectionState.RECONNECTING ||
            (state == ConnectionState.CONNECTED && agentPaused)
    }

    /**
     * Synchronizes the pending alarm with the current session, pause, foreground, reconnect,
     * connectivity, and exact-alarm permission state. Arms or reschedules a one-shot alarm when
     * eligible and either unarmed or the active mode / target deadline / exactness changed; cancels
     * immediately otherwise.
     */
    fun sync(
        state: ConnectionState = connectionStateProvider(),
        agentPaused: Boolean = isAgentPausedProvider(),
        online: Boolean = isOnlineProvider(),
        autoReconnectState: AutoReconnectState = autoReconnectStateProvider(),
        inForeground: Boolean = isInForegroundProvider(),
    ) {
        synchronized(lock) {
            val nowMs = elapsedRealtimeMs()
            val canScheduleExact = canScheduleExactLocked()
            val target = resolveScheduleTarget(
                state = state,
                agentPaused = agentPaused,
                online = online,
                autoReconnectState = autoReconnectState,
                inForeground = inForeground,
                exact = canScheduleExact,
                nowMs = nowMs,
            )
            if (target != null) {
                if (activeHeartbeatJob?.isActive != true && (!armed || armedTarget != target)) {
                    val scheduledExact = scheduleOneShotLocked(target, nowMs = nowMs)
                    publishExactAlarmStateLocked(canScheduleExact = scheduledExact)
                } else {
                    publishExactAlarmStateLocked(canScheduleExact = canScheduleExact)
                }
            } else {
                cancelLocked(canScheduleExact = canScheduleExact)
            }
        }
    }

    /**
     * Handles an incoming wakeup alarm: coalesces overlapping triggers, runs [onPauseTransitionDue]
     * whenever a connected, online, backgrounded, unpaused session has reached its pause deadline,
     * runs suspending [onHeartbeat] (when not `DISCONNECTED` or `LOGGING_OUT`) and
     * [wakeAutoReconnect] under a bounded 5,000ms `"background_keepalive"` wake lock capped by an
     * inner [workTimeoutMs] budget so woken network loops flush before the wake lock releases,
     * then reconciles scheduling and invokes [onComplete] exactly once.
     */
    fun onAlarmTriggered(onComplete: () -> Unit = {}) {
        val completeOnce = AtomicBoolean(false)
        val finish = {
            if (completeOnce.compareAndSet(false, true)) {
                onComplete()
            }
        }
        val jobToStart: Job? = synchronized(lock) {
            armed = false
            armedTarget = null
            val nowMs = elapsedRealtimeMs()
            val initialState = connectionStateProvider()
            val initialAgentPaused = isAgentPausedProvider()
            val initialOnline = isOnlineProvider()
            val initialAutoReconnectState = autoReconnectStateProvider()
            val initialInForeground = isInForegroundProvider()
            val pauseDeadlineBeforeTrigger = pendingPauseDeadlineElapsedMs
            val pauseDue = !stopped &&
                initialOnline &&
                !initialInForeground &&
                initialState == ConnectionState.CONNECTED &&
                !initialAgentPaused &&
                pauseDeadlineBeforeTrigger != null &&
                nowMs >= pauseDeadlineBeforeTrigger
            val canScheduleExact = canScheduleExactLocked()
            val initialTarget = resolveScheduleTarget(
                state = initialState,
                agentPaused = initialAgentPaused,
                online = initialOnline,
                autoReconnectState = initialAutoReconnectState,
                inForeground = initialInForeground,
                exact = canScheduleExact,
                nowMs = nowMs,
            )
            if (stopped || initialTarget == null) {
                cancelLocked(canScheduleExact = canScheduleExact)
                null
            } else if (activeHeartbeatJob?.isActive == true) {
                // Coalesce overlapping alarm deliveries so duplicate heartbeats cannot stack.
                publishExactAlarmStateLocked(canScheduleExact = canScheduleExact)
                null
            } else {
                publishExactAlarmStateLocked(canScheduleExact = canScheduleExact)
                lateinit var launched: Job
                launched = scope.launch(start = CoroutineStart.LAZY) {
                    var heartbeatRan = false
                    try {
                        withWakeLock(
                            BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON,
                            BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS,
                        ) {
                            val budgetMs = workTimeoutMs.coerceIn(1L, BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS - 1L)
                            val currentState = connectionStateProvider()
                            val _ = withTimeoutOrNull(budgetMs) {
                                if (pauseDue) {
                                    onPauseTransitionDue()
                                }
                                coroutineScope {
                                    if (currentState != ConnectionState.DISCONNECTED && currentState != ConnectionState.LOGGING_OUT) {
                                        heartbeatRan = true
                                        val _ = launch { onHeartbeat() }
                                    }
                                    val _ = launch { wakeAutoReconnect() }
                                }
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Never crash the process on a heartbeat error; withWakeLock releases
                        // the wake lock in its finally block and scheduling reconciles below.
                    } finally {
                        synchronized(lock) {
                            if (activeHeartbeatJob === launched) {
                                activeHeartbeatJob = null
                            }
                            val finalNowMs = elapsedRealtimeMs()
                            if (pauseDue) {
                                pendingPauseDeadlineElapsedMs = null
                            }
                            if (heartbeatRan) {
                                pendingKeepaliveDeadlineElapsedMs = null
                            }
                            val anchoredNullDeadline = anchoredNullDeadlineReconnectElapsedMs
                            if (anchoredNullDeadline != null && finalNowMs >= anchoredNullDeadline) {
                                anchoredNullDeadlineReconnectKey = null
                                anchoredNullDeadlineReconnectElapsedMs = null
                            }
                            val nextCanScheduleExact = canScheduleExactLocked()
                            val nextTarget = resolveScheduleTarget(
                                state = connectionStateProvider(),
                                agentPaused = isAgentPausedProvider(),
                                online = isOnlineProvider(),
                                autoReconnectState = autoReconnectStateProvider(),
                                inForeground = isInForegroundProvider(),
                                exact = nextCanScheduleExact,
                                nowMs = finalNowMs,
                                applyReconnectRescheduleFloor = true,
                            )
                            if (nextTarget != null) {
                                val scheduledExact = scheduleOneShotLocked(nextTarget, nowMs = finalNowMs)
                                publishExactAlarmStateLocked(canScheduleExact = scheduledExact)
                            } else {
                                cancelLocked(canScheduleExact = nextCanScheduleExact)
                            }
                        }
                        finish()
                    }
                }
                activeHeartbeatJob = launched
                launched
            }
        }
        if (jobToStart == null) {
            finish()
        } else {
            val _ = jobToStart.start()
        }
    }

    /** Cancels any pending alarm while allowing future eligible transitions to arm again. */
    fun cancel() {
        synchronized(lock) {
            cancelLocked(canScheduleExact = canScheduleExactLocked())
        }
    }

    /** Permanently stops scheduling, cancels any in-flight heartbeat job, and cancels pending alarms. */
    fun stop() {
        val jobToCancel: Job?
        synchronized(lock) {
            stopped = true
            jobToCancel = activeHeartbeatJob
            activeHeartbeatJob = null
            cancelLocked(canScheduleExact = canScheduleExactLocked())
        }
        jobToCancel?.cancel()
    }

    private fun scheduleOneShotLocked(target: ScheduleTarget, nowMs: Long = elapsedRealtimeMs()): Boolean {
        val triggerAtMs = target.triggerAtElapsedMs.coerceAtLeast(nowMs)
        if (target.exact) {
            try {
                alarmBackend.setExactAndAllowWhileIdle(triggerAtMs)
                armed = true
                armedTarget = target
                return true
            } catch (_: SecurityException) {
                // Fall back cleanly if exact alarm permission was revoked concurrently.
            }
        }
        alarmBackend.setAndAllowWhileIdle(triggerAtMs)
        armed = true
        armedTarget = target.copy(exact = false)
        return false
    }

    private fun cancelLocked(canScheduleExact: Boolean = canScheduleExactLocked()) {
        armed = false
        armedTarget = null
        clearAnchoredDeadlinesLocked()
        alarmBackend.cancel()
        publishExactAlarmStateLocked(canScheduleExact = canScheduleExact)
    }

    companion object {
        /** Cancels any pending keepalive alarm even when [ViewerHost] is unavailable. */
        fun cancelPendingAlarm(context: Context) {
            AndroidBackgroundKeepaliveAlarmBackend(context).cancel()
        }
    }
}

/**
 * Non-exported [BroadcastReceiver] woken by [BackgroundKeepaliveScheduler]'s one-shot
 * `AlarmManager.ELAPSED_REALTIME_WAKEUP` alarms.
 */
class BackgroundKeepaliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_BACKGROUND_KEEPALIVE) return
        val appContext = context.applicationContext ?: context
        val host = ViewerHostBridge.hostOrNull(appContext)
        if (host == null) {
            BackgroundKeepaliveScheduler.cancelPendingAlarm(appContext)
            return
        }
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val finished = AtomicBoolean(false)
        val finishPendingResult = {
            if (finished.compareAndSet(false, true)) {
                val _ = runCatching { pendingResult?.finish() }
            }
        }
        try {
            host.onBackgroundKeepaliveAlarmTriggered(onComplete = finishPendingResult)
        } catch (_: Throwable) {
            finishPendingResult()
        }
    }

    companion object {
        const val ACTION_BACKGROUND_KEEPALIVE = "app.linkpoint.viewer.action.BACKGROUND_KEEPALIVE"
    }
}
