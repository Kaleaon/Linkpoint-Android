package app.linkpoint.viewer

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.audio.ParcelMediaDisplayMetadata
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the process (and so the UDP circuit, instant messages, parcel music/media streams, and
 * optional WebRTC voice call) alive while the resident is logged in or automatically reconnecting.
 *
 * Uses `remoteMessaging` on API 34+ (and `0` on API 26–33) so long background sessions do not hit
 * Android 15's 6-hour `dataSync` timeout. Optionally promotes `mediaPlayback` while music/media is
 * playing and `microphone` only while a live voice session is active, `RECORD_AUDIO` is granted,
 * and the app is foreground-eligible.
 *
 * Returns `START_NOT_STICKY` so OS process death does not restart an orphaned service or hold a
 * Wi-Fi lock without an active session. Ongoing status and voice/media updates use
 * [NotificationManager.notify] in place when backgrounded instead of calling
 * `startForegroundService` from the background, switching to active-call controls (Mute/Unmute &
 * Hang Up) while voice is live. Explicit logout or the Disconnect notification action stops the
 * service cleanly.
 */
open class ViewerService : Service() {
    private var prefs: Prefs? = null
    private var wifiLockController: WifiLockController? = null
    var fallbackLockManager: PowerAndWifiLockManager? = null
    private var disconnectFallbackHandler: Handler? = null
    private var disconnectFallbackRunnable: Runnable? = null
    private var liveUpdateCleanupHandler: Handler? = null
    private var regionRestartExpiryRunnable: Runnable? = null
    private var eventCountdownExpiryRunnable: Runnable? = null

    @Volatile
    var currentFgsType: Int = 0

    @Volatile
    var timedOutFgsTypes: Int = 0

    @SuppressLint("InlinedApi")
    fun isMicrophoneTimedOut(sdkInt: Int = currentSdkInt()): Boolean = sdkInt >= Build.VERSION_CODES.R && (timedOutFgsTypes and FGS_TYPE_MICROPHONE) != 0

    @SuppressLint("InlinedApi")
    fun isMediaPlaybackTimedOut(): Boolean = (timedOutFgsTypes and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0

    fun clearTimedOutFgsTypes() {
        timedOutFgsTypes = 0
        syncMicrophoneForegroundServiceState()
    }

    internal fun syncMicrophoneForegroundServiceState() {
        val sdkInt = currentSdkInt()
        _microphoneForegroundServiceActive.value = hasMicrophoneForegroundServiceType(
            sdkInt = sdkInt,
            isRunning = isRunning,
            currentFgsType = currentFgsType,
            voiceActive = lastVoiceActive,
            microphoneTimedOut = isMicrophoneTimedOut(sdkInt),
        )
    }

    internal val incomingCallFgsLock = Any()

    @Volatile
    var incomingCallRinging: Boolean = false

    @Volatile
    internal var deferredVoiceForegroundEligible: Boolean = false

    @Volatile
    internal var deferredVoiceBackgroundMicPromotion: Boolean = false

    @Volatile
    var mediaOnlyMode: Boolean = false

    @Volatile
    var lastConnectionState: ConnectionState = ConnectionState.CONNECTED

    @Volatile
    var lastGridName: String? = null

    @Volatile
    var lastRegionName: String? = null

    @Volatile
    var lastStatusText: String = DEFAULT_STATUS

    @Volatile
    var lastVoiceActive: Boolean = false

    @Volatile
    var lastVoiceConnecting: Boolean = false

    @Volatile
    var lastVoiceMuted: Boolean = false

    @Volatile
    var lastVoiceSpeakerOn: Boolean = false

    @Volatile
    var lastVoiceCallLabel: String? = null

    @Volatile
    var lastMediaActive: Boolean = false

    @Volatile
    var lastNowPlaying: String? = null

    @Volatile
    var lastMasterMuted: Boolean = false

    @Volatile
    var lastSpokenReadoutActive: Boolean = false

    @Volatile
    var lastSpokenReadoutMuted: Boolean = false

    @Volatile
    var lastOnlineFriendsCount: Int = 0

    @Volatile
    var lastUnreadImCount: Int = 0

    @Volatile
    var lastPresenceStatus: PresenceStatus = PresenceStatus.ONLINE

    @Volatile
    var lastCompanionCount: Int = 0

    @Volatile
    var lastLiveSetNotificationState: LiveSetNotificationState? = null

    @Volatile
    var lastPrivacyPolicy: NotificationPrivacyPolicy = NotificationPrivacyPolicy.UNRESTRICTED

    open fun resolveEffectivePrivacyPolicy(
        explicit: NotificationPrivacyPolicy? = null,
    ): NotificationPrivacyPolicy = explicit
        ?: resolveHost()?.currentNotificationPrivacyPolicy()
        ?: lastPrivacyPolicy

    @Volatile
    var lastTeleportState: TeleportLiveUpdateState? = null

    @Volatile
    var lastRegionRestartState: RegionRestartLiveUpdateState? = null

    @Volatile
    var lastBackgroundTaskState: BackgroundTaskLiveUpdateState? = null

    @Volatile
    var lastTeleportRallyState: TeleportRallyLiveUpdateState? = null

    @Volatile
    var lastEventCountdownState: EventCountdownLiveUpdateState? = null

    inner class LocalBinder : Binder() {
        fun getService(): ViewerService = this@ViewerService

        fun resolveViewerHost(): ViewerHost? = resolveHost()
    }

    private val localBinder = LocalBinder()
    private var exactAlarmPermissionReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder = localBinder

    override fun onCreate() {
        super.onCreate()
        ensureWifiLockController().start()
        registerExactAlarmPermissionReceiver()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the task away must not log the resident out:
        // the started foreground service keeps the session and notifications alive.
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        logWarning("onTimeout(startId=$startId, fgsType=$fgsType, currentFgsType=$currentFgsType)")
        if (!isRunning) {
            requestStopSelf(startId)
            return
        }
        val sdkInt = currentSdkInt()
        val baseType = computeBaseForegroundServiceType(sdkInt)
        // Compute remaining active types without ever re-adding a timed-out base type.
        val remainingType = currentFgsType and fgsType.inv()
        val baseTimedOut = baseType != 0 && (fgsType and baseType) != 0
        if (fgsType == 0 || baseTimedOut || remainingType == 0) {
            stopRunningServiceForTimeout(startId, timedOutFgsTypes = fgsType)
            return
        }
        val micTimedOut = sdkInt >= Build.VERSION_CODES.R && (fgsType and FGS_TYPE_MICROPHONE) != 0
        val mediaTimedOut = (fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0
        timedOutFgsTypes = timedOutFgsTypes or fgsType
        if (micTimedOut) {
            lastVoiceActive = false
            lastVoiceConnecting = false
            lastVoiceCallLabel = null
        }
        if (mediaTimedOut) {
            lastMediaActive = false
            lastNowPlaying = null
        }
        val wasIncomingCallRinging = synchronized(incomingCallFgsLock) {
            val ringing = incomingCallRinging
            incomingCallRinging = false
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
            ringing
        }
        val notification = buildNotification(
            context = this,
            statusText = lastStatusText,
            voiceActive = lastVoiceActive,
            mediaActive = lastMediaActive,
            nowPlaying = lastNowPlaying,
        )
        val promoted = applyForegroundNotification(
            notification = notification,
            requestedFgsType = remainingType,
            baseFgsType = baseType,
        )
        if (wasIncomingCallRinging) {
            cancelIncomingCallNotification()
        }
        if (!promoted) {
            stopRunningServiceForTimeout(startId, timedOutFgsTypes = fgsType)
            return
        }
        if (mediaTimedOut) {
            cancelMediaNotification()
            releaseMediaSession()
        }
        syncWifiLock()
        publishCurrentPresenceSnapshot()
        val _ = runCatching {
            invokeHostForegroundServiceTimeout(
                timedOutFgsTypes = fgsType,
                serviceStopped = false,
            )
        }.onFailure { e ->
            logWarning("Host timeout callback failed for type=$fgsType", e)
        }
    }

    private fun stopRunningServiceForTimeout(
        startId: Int,
        timedOutFgsTypes: Int = 0,
    ) {
        cancelDisconnectFallback()
        synchronized(incomingCallFgsLock) {
            incomingCallRinging = false
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
        }
        cancelIncomingCallNotification()
        cancelMediaNotification()
        releaseMediaSession()
        lastVoiceActive = false
        lastVoiceConnecting = false
        lastVoiceCallLabel = null
        lastMediaActive = false
        lastNowPlaying = null
        mediaOnlyMode = false
        this.timedOutFgsTypes = 0
        if (activeInstance === this || activeInstance == null) {
            isRunning = false
            clearStopPending()
            if (activeInstance === this) {
                activeInstance = null
            }
        }
        currentFgsType = 0
        syncMicrophoneForegroundServiceState()
        clearCachedLiveUpdateStates()
        val _ = runCatching {
            invokeHostForegroundServiceTimeout(
                timedOutFgsTypes = timedOutFgsTypes,
                serviceStopped = true,
            )
        }.onFailure { e ->
            logWarning("Host full-stop timeout callback failed for type=$timedOutFgsTypes", e)
        }
        stopForegroundCompat(STOP_FOREGROUND_REMOVE)
        requestStopSelf(startId)
    }

    override fun onDestroy() {
        val keepHostSessionState = isHostSessionActiveOrReconnecting()
        unregisterExactAlarmPermissionReceiver()
        cancelDisconnectFallback()
        synchronized(incomingCallFgsLock) {
            incomingCallRinging = false
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
        }
        cancelIncomingCallNotification()
        cancelMediaNotification()
        releaseMediaSession()
        wifiLockController?.stop(releaseLock = !keepHostSessionState)
        wifiLockController = null
        prefs = null
        mediaOnlyMode = false
        timedOutFgsTypes = 0
        if (activeInstance === this || activeInstance == null) {
            isRunning = false
            clearStopPending()
            if (activeInstance === this) {
                activeInstance = null
            }
        }
        currentFgsType = 0
        syncMicrophoneForegroundServiceState()
        clearCachedLiveUpdateStates()
        if (!keepHostSessionState) {
            cancelBackgroundKeepaliveAlarm()
            publishOfflinePresence()
            releaseLocks()
        } else {
            fallbackLockManager?.releaseAll()
        }
        fallbackLockManager = null
        super.onDestroy()
    }

    open fun cancelBackgroundKeepaliveAlarm() {
        val host = resolveHost()
        if (host != null) {
            host.cancelBackgroundKeepalive()
        } else {
            BackgroundKeepaliveScheduler.cancelPendingAlarm(this)
        }
    }

    private fun registerExactAlarmPermissionReceiver() {
        if (exactAlarmPermissionReceiver != null) return
        if (currentSdkInt() < Build.VERSION_CODES.S || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
                    resolveHost()?.syncBackgroundKeepalive()
                }
            }
        }
        val registered = runCatching {
            val _ = ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        if (registered) {
            exactAlarmPermissionReceiver = receiver
        }
    }

    private fun unregisterExactAlarmPermissionReceiver() {
        val receiver = exactAlarmPermissionReceiver ?: return
        exactAlarmPermissionReceiver = null
        val _ = runCatching { unregisterReceiver(receiver) }
    }

    fun isSessionActive(): Boolean = (
        lastConnectionState != ConnectionState.DISCONNECTED &&
            lastConnectionState != ConnectionState.LOGGING_OUT
        ) || lastCompanionCount > 0

    private fun isAgentPaused(): Boolean = resolveHost()?.isEffectiveAgentPaused() == true

    private fun isVoiceContinuityActive(): Boolean = resolveHost()?.session?.voice?.voiceContinuityActive?.value == true ||
        lastVoiceActive ||
        lastVoiceConnecting

    private fun isReconnectActive(): Boolean = resolveHost()?.isReconnectOrLoginActive() ?: (
        lastConnectionState == ConnectionState.CONNECTING ||
            lastConnectionState == ConnectionState.RECONNECTING
        )

    private fun ensureWifiLockController(): WifiLockController {
        wifiLockController?.let { return it }
        val store = prefs ?: Prefs(this).also { prefs = it }
        return WifiLockController(
            isKeepWifiOn = {
                isSessionActive() && (
                    isVoiceContinuityActive() ||
                        (store.keepWifiOn && (!isAgentPaused() || isReconnectActive()))
                    )
            },
            registerListener = { store.registerOnSharedPreferenceChangeListener(it) },
            unregisterListener = { store.unregisterOnSharedPreferenceChangeListener(it) },
            acquireLock = {
                object : WifiLockHandle {
                    override val isHeld: Boolean
                        get() = resolveLockManager()?.isWifiLockHeld == true

                    override fun acquire() {
                        resolveLockManager()?.syncWifiLock(
                            keepWifiOn = store.keepWifiOn,
                            sessionActive = isSessionActive(),
                            agentPaused = isAgentPaused(),
                            voiceContinuityActive = isVoiceContinuityActive(),
                            reconnectActive = isReconnectActive(),
                        )
                    }

                    override fun release() {
                        resolveLockManager()?.syncWifiLock(
                            keepWifiOn = false,
                            sessionActive = isSessionActive(),
                            agentPaused = isAgentPaused(),
                            voiceContinuityActive = false,
                            reconnectActive = false,
                        )
                    }
                }
            },
        ).also { wifiLockController = it }
    }

    internal fun resolveHost(): ViewerHost? = application?.let { ViewerHostBridge.hostOrNull(it) }

    open fun resolveHostEffectiveConnectionState(): ConnectionState? = resolveHost()?.effectiveConnectionState()

    open fun isHostSessionActiveOrReconnecting(): Boolean = resolveHost()?.isAnySessionActiveOrReconnecting() == true

    private fun resolveLockManager(): PowerAndWifiLockManager? {
        resolveHost()?.let { return it.powerAndWifiLocks }
        return fallbackLockManager ?: runCatching { PowerAndWifiLockManager.create(this) }
            .getOrNull()
            ?.also { fallbackLockManager = it }
    }

    open fun currentSdkInt(): Int = Build.VERSION.SDK_INT

    open fun hasRecordAudioPermission(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    open fun canPostPromotedNotifications(): Boolean = LiveUpdateNotificationSupport.canPostPromotedNotifications(this, currentSdkInt())

    open fun currentTimeMillis(): Long = System.currentTimeMillis()

    open fun scheduleLiveUpdateCleanup(delayMs: Long, action: Runnable): Runnable {
        val handler = liveUpdateCleanupHandler ?: Handler(Looper.getMainLooper()).also {
            liveUpdateCleanupHandler = it
        }
        val _ = handler.postDelayed(action, delayMs.coerceAtLeast(1L))
        return action
    }

    open fun cancelLiveUpdateCleanup(runnable: Runnable?) {
        if (runnable != null) {
            liveUpdateCleanupHandler?.removeCallbacks(runnable)
        }
    }

    fun clearCachedLiveUpdateStates() {
        cancelLiveUpdateCleanup(regionRestartExpiryRunnable)
        regionRestartExpiryRunnable = null
        cancelLiveUpdateCleanup(eventCountdownExpiryRunnable)
        eventCountdownExpiryRunnable = null
        lastTeleportState = null
        lastRegionRestartState = null
        lastBackgroundTaskState = null
        lastTeleportRallyState = null
        lastEventCountdownState = null
    }

    internal fun scheduleRegionRestartExpiry(restartState: RegionRestartLiveUpdateState?) {
        cancelLiveUpdateCleanup(regionRestartExpiryRunnable)
        regionRestartExpiryRunnable = null
        if (restartState == null) return
        val delayMs = (restartState.restartAtMs - currentTimeMillis()).coerceAtLeast(1L)
        val capturedTargetMs = restartState.restartAtMs
        regionRestartExpiryRunnable = scheduleLiveUpdateCleanup(
            delayMs = delayMs,
            action = Runnable {
                val current = lastRegionRestartState ?: return@Runnable
                if (current.restartAtMs != capturedTargetMs) return@Runnable
                lastRegionRestartState = null
                regionRestartExpiryRunnable = null
                if (!isRunning || incomingCallRinging) return@Runnable
                val notification = buildNotification(
                    context = this,
                    statusText = lastStatusText,
                    voiceActive = lastVoiceActive,
                    mediaActive = lastMediaActive,
                    nowPlaying = lastNowPlaying,
                )
                postNotificationInPlace(notification)
            },
        )
    }

    internal fun scheduleEventCountdownExpiry(eventState: EventCountdownLiveUpdateState?) {
        cancelLiveUpdateCleanup(eventCountdownExpiryRunnable)
        eventCountdownExpiryRunnable = null
        if (eventState == null) return
        val delayMs = (eventState.startTimeUtcMs - currentTimeMillis()).coerceAtLeast(1L)
        val capturedReminderId = eventState.reminderId
        val capturedTargetMs = eventState.startTimeUtcMs
        eventCountdownExpiryRunnable = scheduleLiveUpdateCleanup(
            delayMs = delayMs,
            action = Runnable {
                val current = lastEventCountdownState ?: return@Runnable
                if (current.reminderId != capturedReminderId || current.startTimeUtcMs != capturedTargetMs) {
                    return@Runnable
                }
                lastEventCountdownState = null
                eventCountdownExpiryRunnable = null
                if (!isRunning || incomingCallRinging) return@Runnable
                val notification = buildNotification(
                    context = this,
                    statusText = lastStatusText,
                    voiceActive = lastVoiceActive,
                    mediaActive = lastMediaActive,
                    nowPlaying = lastNowPlaying,
                )
                postNotificationInPlace(notification)
            },
        )
    }

    open fun startForegroundCompat(notification: Notification, fgsType: Int) {
        startForegroundCompat(NOTIFICATION_ID, notification, fgsType)
    }

    open fun startForegroundCompat(
        notificationId: Int,
        notification: Notification,
        fgsType: Int,
    ) {
        ServiceCompat.startForeground(this, notificationId, notification, fgsType)
    }

    open fun stopForegroundCompat(flags: Int) {
        val _ = runCatching { stopForeground(flags) }
    }

    open fun postNotificationInPlace(notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        val _ = runCatching { nm?.notify(NOTIFICATION_ID, notification) }
    }

    open fun cancelIncomingCallNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val _ = runCatching { nm?.cancel(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL) }
    }

    open fun requestStopSelf() {
        stopSelf()
    }

    open fun requestStopSelf(startId: Int) {
        stopSelf(startId)
    }

    open fun hasLiveHost(): Boolean = resolveHost() != null

    open fun hasActiveCompanionSessions(): Boolean = resolveHost()?.companionSessionManager?.let { it.hasActiveCompanionSessions() || it.hasActiveAutoReconnect() } ?: (lastCompanionCount > 0)

    open fun hasActiveMediaStream(): Boolean = resolveHost()?.parcelAudio?.state?.value?.isAnyStreamActive == true

    open fun invokeHostLogout() {
        resolveHost()?.disconnectAllSessions()
    }

    open fun invokeHostForegroundServiceTimeout(
        timedOutFgsTypes: Int,
        serviceStopped: Boolean,
    ) {
        resolveHost()?.onForegroundServiceTimeout(
            timedOutFgsTypes = timedOutFgsTypes,
            serviceStopped = serviceStopped,
        )
    }

    open fun releaseLocks() {
        (resolveHost()?.powerAndWifiLocks ?: fallbackLockManager)?.releaseAll()
    }

    open fun releaseMediaSession() {
        resolveHost()?.parcelAudio?.releaseMediaSession()
    }

    open fun cancelMediaNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val _ = runCatching { nm?.cancel(MEDIA_NOTIFICATION_ID) }
    }

    open fun cancelSessionNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val _ = runCatching { nm?.cancel(NOTIFICATION_ID) }
    }

    open fun repostMediaNotificationAfterSessionPromotion() {
        clearMediaNotificationSyncCache()
        val host = resolveHost() ?: return
        val mediaState = host.parcelAudio.mediaNotificationState.value
        syncMediaNotification(
            context = this,
            mediaSession = if (mediaState.active) mediaState.mediaSession else null,
            metadata = mediaState.metadata,
            isPlaying = mediaState.isPlaying,
            masterMuted = host.audioSettings.value.masterMuted,
            backgroundMuted = host.parcelAudio.state.value.backgroundMuted,
            sleepTimerRemainingText = formatSleepTimerNotificationText(host.sleepTimer.state.value),
        )
    }

    open fun buildMediaOnlyNotification(
        context: Context,
        nowPlaying: String?,
    ): Notification = buildMediaOnlyNotificationImpl(
        context = context,
        nowPlaying = nowPlaying,
    )

    fun applyMediaOnlyForegroundNotification(notification: Notification): Boolean = applyMediaOnlyForegroundNotificationImpl(notification)

    open fun invokeMediaPlayPause() {
        resolveHost()?.handleNotificationMediaPlayPause()
    }

    open fun invokeMediaStop() {
        resolveHost()?.parcelAudio?.stopFromMediaControls()
    }

    open fun invokeMediaSleepTimerExtend() {
        val _ = resolveHost()?.extendSleepTimer()
    }

    open fun invokeSpokenReadoutSkip() {
        resolveHost()?.spokenReadout?.skipCurrent()
    }

    open fun invokeSpokenReadoutToggleMute(): Boolean = resolveHost()?.spokenReadout?.toggleMuted() ?: !lastSpokenReadoutMuted

    open fun publishOfflinePresence() {
        val _ = SessionPresenceStore.publish(this, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
    }

    open fun scheduleDisconnectFallback(delayMs: Long, action: Runnable) {
        cancelDisconnectFallback()
        val handler = disconnectFallbackHandler ?: Handler(Looper.getMainLooper()).also {
            disconnectFallbackHandler = it
        }
        disconnectFallbackRunnable = action
        val _ = handler.postDelayed(action, delayMs)
    }

    open fun cancelDisconnectFallback() {
        disconnectFallbackRunnable?.let { pending ->
            disconnectFallbackHandler?.removeCallbacks(pending)
        }
        disconnectFallbackRunnable = null
    }

    open fun logWarning(message: String, error: Throwable? = null) {
        val _ = runCatching {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }
    }

    open fun syncWifiLock() {
        ensureWifiLockController().sync()
    }

    open fun buildNotification(
        context: Context,
        statusText: String,
        voiceActive: Boolean,
        mediaActive: Boolean,
        nowPlaying: String?,
    ): Notification = createSessionNotification(
        context = context,
        statusText = statusText,
        voiceActive = voiceActive,
        mediaActive = mediaActive,
        nowPlaying = nowPlaying,
        connectionState = lastConnectionState,
        gridName = lastGridName,
        regionName = lastRegionName,
        masterMuted = lastMasterMuted,
        spokenReadoutActive = lastSpokenReadoutActive,
        spokenReadoutMuted = lastSpokenReadoutMuted,
        voiceConnecting = lastVoiceConnecting,
        voiceMuted = lastVoiceMuted,
        voiceSpeakerOn = lastVoiceSpeakerOn,
        voiceCallLabel = lastVoiceCallLabel,
        hasRecordAudioPermission = hasRecordAudioPermission(),
        sdkInt = currentSdkInt(),
        teleportState = lastTeleportState,
        regionRestartState = lastRegionRestartState,
        backgroundTaskState = lastBackgroundTaskState,
        eventCountdownState = lastEventCountdownState,
        teleportRallyState = lastTeleportRallyState,
        companionCount = lastCompanionCount,
        liveSetNotificationState = lastLiveSetNotificationState,
        nowMs = currentTimeMillis(),
        canPostPromoted = canPostPromotedNotifications(),
        privacyPolicy = resolveEffectivePrivacyPolicy(),
    )

    fun applyForegroundNotification(
        notification: Notification,
        requestedFgsType: Int,
        baseFgsType: Int,
    ): Boolean = applyForegroundNotificationImpl(
        notification = notification,
        requestedFgsType = requestedFgsType,
        baseFgsType = baseFgsType,
    )

    private fun activeForegroundServiceType(): Int = if (currentFgsType != 0) {
        currentFgsType
    } else {
        computeBaseForegroundServiceType(currentSdkInt())
    }

    internal fun restoreSessionForegroundNotification(notification: Notification): Boolean {
        val fgsType = activeForegroundServiceType()
        return try {
            startForegroundCompat(NOTIFICATION_ID, notification, fgsType)
            true
        } catch (e: SecurityException) {
            logWarning("Failed to restore session foreground notification for type=$fgsType", e)
            postNotificationInPlace(notification)
            false
        } catch (e: IllegalStateException) {
            logWarning("Failed to restore session foreground notification for type=$fgsType", e)
            postNotificationInPlace(notification)
            false
        }
    }

    fun showIncomingCallInInstance(notification: Notification): Boolean = synchronized(incomingCallFgsLock) {
        if (!isRunning) return false
        val fgsType = activeForegroundServiceType()
        try {
            startForegroundCompat(
                VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL,
                notification,
                fgsType,
            )
            incomingCallRinging = true
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
            true
        } catch (e: SecurityException) {
            logWarning("Incoming call startForeground rejected for type=$fgsType", e)
            false
        } catch (e: IllegalStateException) {
            logWarning("Incoming call startForeground failed with IllegalStateException for type=$fgsType", e)
            false
        } catch (e: IllegalArgumentException) {
            logWarning("Incoming call startForeground rejected with IllegalArgumentException for type=$fgsType", e)
            false
        }
    }

    fun dismissIncomingCallInInstance(): Boolean {
        val restored = synchronized(incomingCallFgsLock) {
            if (!incomingCallRinging) return false
            incomingCallRinging = false
            val deferredForeground = deferredVoiceForegroundEligible
            val deferredBackgroundMic = deferredVoiceBackgroundMicPromotion
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
            if (!isRunning) {
                false
            } else {
                val notification = buildNotification(
                    context = this,
                    statusText = lastStatusText,
                    voiceActive = lastVoiceActive,
                    mediaActive = lastMediaActive,
                    nowPlaying = lastNowPlaying,
                )
                if (lastVoiceActive && (deferredForeground || deferredBackgroundMic)) {
                    val sdkInt = currentSdkInt()
                    val baseType = computeBaseForegroundServiceType(sdkInt)
                    val desiredType = computeForegroundServiceType(
                        sdkInt = sdkInt,
                        voiceActive = true,
                        hasMicPerm = hasRecordAudioPermission(),
                        mediaActive = lastMediaActive,
                        foregroundEligible = true,
                    ) and timedOutFgsTypes.inv()
                    val targetType = if (deferredForeground) {
                        desiredType
                    } else {
                        computeBackgroundTelecomMicrophonePromotionType(
                            sdkInt = sdkInt,
                            currentFgsType = currentFgsType,
                            desiredFgsType = desiredType,
                            baseFgsType = baseType,
                        )
                    }
                    if (targetType != null) {
                        applyForegroundNotification(
                            notification = notification,
                            requestedFgsType = targetType,
                            baseFgsType = baseType,
                        )
                    } else {
                        restoreSessionForegroundNotification(notification)
                    }
                } else {
                    restoreSessionForegroundNotification(notification)
                }
            }
        }
        cancelIncomingCallNotification()
        return restored
    }

    internal fun stopColdOrRunningService(
        startId: Int?,
        ensureForegroundIfCold: Boolean = true,
    ) {
        stopColdOrRunningServiceImpl(
            startId = startId,
            ensureForegroundIfCold = ensureForegroundIfCold,
        )
    }

    fun updateVoiceAndMediaInInstance(
        statusText: String,
        voiceActive: Boolean,
        mediaActive: Boolean,
        nowPlaying: String?,
        foregroundEligible: Boolean,
        allowBackgroundMicrophonePromotion: Boolean = false,
        allowBackgroundMediaPromotion: Boolean = false,
        clearIncomingCallRinging: Boolean = false,
        masterMuted: Boolean? = null,
        voiceConnecting: Boolean = false,
        voiceMuted: Boolean = false,
        voiceSpeakerOn: Boolean = false,
        voiceCallLabel: String? = null,
        privacyPolicy: NotificationPrivacyPolicy? = null,
    ) {
        updateVoiceAndMediaInInstanceImpl(
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            foregroundEligible = foregroundEligible,
            allowBackgroundMicrophonePromotion = allowBackgroundMicrophonePromotion,
            allowBackgroundMediaPromotion = allowBackgroundMediaPromotion,
            clearIncomingCallRinging = clearIncomingCallRinging,
            masterMuted = masterMuted,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceSpeakerOn = voiceSpeakerOn,
            voiceCallLabel = voiceCallLabel,
            privacyPolicy = privacyPolicy,
        )
    }

    open fun publishCurrentPresenceSnapshot(forceImmediate: Boolean = false) {
        val effectivePrivacyPolicy = resolveEffectivePrivacyPolicy()
        val snapshot = if (isRunning && lastConnectionState == ConnectionState.CONNECTED) {
            SessionPresenceSnapshot(
                connected = true,
                regionName = PrivacyShieldPolicy.redactLocation(
                    rawLocation = lastRegionName,
                    hideLocation = effectivePrivacyPolicy.hideLocation,
                ),
                onlineFriendsCount = lastOnlineFriendsCount,
                unreadImCount = lastUnreadImCount,
                voiceActive = lastVoiceActive,
                voiceMuted = lastVoiceMuted,
                presenceStatus = lastPresenceStatus,
            )
        } else {
            SessionPresenceSnapshot.OFFLINE
        }
        val _ = SessionPresenceStore.publish(this, snapshot, forceImmediate = forceImmediate)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = handleStartCommand(intent, startId)

    companion object {
        const val NOTIFICATION_ID = 1
        const val MEDIA_NOTIFICATION_ID = 4
        const val ACTION_TOGGLE_MASTER_MUTE = "app.linkpoint.viewer.action.TOGGLE_MASTER_MUTE"
        const val ACTION_DISCONNECT = "app.linkpoint.viewer.action.DISCONNECT"
        const val ACTION_MEDIA_PLAY_PAUSE = "app.linkpoint.viewer.action.MEDIA_PLAY_PAUSE"
        const val ACTION_MEDIA_STOP = "app.linkpoint.viewer.action.MEDIA_STOP"
        const val ACTION_MEDIA_SLEEP_TIMER_EXTEND = "app.linkpoint.viewer.action.MEDIA_SLEEP_TIMER_EXTEND"
        const val ACTION_SPOKEN_READOUT_SKIP = "app.linkpoint.viewer.action.SPOKEN_READOUT_SKIP"
        const val ACTION_SPOKEN_READOUT_TOGGLE_MUTE = "app.linkpoint.viewer.action.SPOKEN_READOUT_TOGGLE_MUTE"
        const val ACTION_OPEN_REGION_RESTART_EVACUATION = "app.linkpoint.viewer.action.OPEN_REGION_RESTART_EVACUATION"
        const val EXTRA_OPEN_REGION_RESTART_EVACUATION = "open_region_restart_evacuation"
        const val EXTRA_ACTIVE_SESSION = "active_session"
        const val EXTRA_MEDIA_ONLY = "media_only"
        const val EXTRA_STATE = "connection_state"
        const val EXTRA_GRID_NAME = "grid_name"
        const val EXTRA_REGION_NAME = "region_name"
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_VOICE_CONNECTING = "voice_connecting"
        const val EXTRA_VOICE_MUTED = "voice_muted"
        const val EXTRA_VOICE_SPEAKER_ON = "voice_speaker_on"
        const val EXTRA_VOICE_CALL_LABEL = "voice_call_label"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        const val EXTRA_FOREGROUND_ELIGIBLE = "foreground_eligible"
        const val EXTRA_MASTER_MUTED = "master_muted"
        const val EXTRA_SPOKEN_READOUT_ACTIVE = "spoken_readout_active"
        const val EXTRA_SPOKEN_READOUT_MUTED = "spoken_readout_muted"
        const val EXTRA_COMPANION_COUNT = "companion_count"
        const val EXTRA_HIDE_NAMES = "privacy_hide_names"
        const val EXTRA_HIDE_LOCATION = "privacy_hide_location"
        const val DEFAULT_STATUS = "Connected"
        const val DISCONNECTING_STATUS = "Disconnecting…"
        const val DISCONNECT_FALLBACK_TIMEOUT_MS = 5_000L
        internal const val REQUEST_CODE_TOGGLE_MUTE = 1001
        internal const val REQUEST_CODE_MEDIA_PLAY_PAUSE = 1002
        internal const val REQUEST_CODE_MEDIA_STOP = 1003
        internal const val REQUEST_CODE_SPOKEN_READOUT_SKIP = 1004
        internal const val REQUEST_CODE_SPOKEN_READOUT_TOGGLE_MUTE = 1005
        internal const val REQUEST_CODE_EVACUATE = 1006
        internal const val REQUEST_CODE_MEDIA_SLEEP_TIMER_EXTEND = 1007
        internal const val CHANNEL = "connection"
        const val LIVE_UPDATES_CHANNEL = "live_updates"
        const val MEDIA_CHANNEL = "parcel_media"
        private const val TAG = "ViewerService"
        internal const val REQ_RETURN = 10
        internal const val REQ_DISCONNECT = 11

        @SuppressLint("InlinedApi")
        internal const val FGS_TYPE_MICROPHONE = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        @SuppressLint("InlinedApi")
        internal const val FGS_TYPE_MEDIA_PLAYBACK = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var stopPending: Boolean = false

        @Volatile
        var activeInstance: ViewerService? = null

        private val _microphoneForegroundServiceActive = MutableStateFlow(false)

        /**
         * `true` while [ViewerService] is running with [ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE]
         * (or active voice foreground service on API 29) and microphone FGS has not timed out.
         */
        val microphoneForegroundServiceActive: StateFlow<Boolean> =
            _microphoneForegroundServiceActive.asStateFlow()

        @SuppressLint("InlinedApi")
        fun hasMicrophoneForegroundServiceType(
            sdkInt: Int,
            isRunning: Boolean,
            currentFgsType: Int,
            voiceActive: Boolean,
            microphoneTimedOut: Boolean,
        ): Boolean = hasMicrophoneForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            isRunning = isRunning,
            currentFgsType = currentFgsType,
            voiceActive = voiceActive,
            microphoneTimedOut = microphoneTimedOut,
        )

        fun markStopPending() {
            stopPending = true
        }

        fun clearStopPending() {
            stopPending = false
        }

        fun clearTimedOutTypes() {
            activeInstance?.clearTimedOutFgsTypes()
        }

        fun hasActiveSession(intent: Intent?): Boolean = hasActiveSessionImpl(intent)

        @SuppressLint("InlinedApi")
        fun computeBaseForegroundServiceType(sdkInt: Int): Int = computeBaseForegroundServiceTypeImpl(sdkInt)

        @SuppressLint("InlinedApi")
        fun computeForegroundServiceType(
            sdkInt: Int,
            voiceActive: Boolean,
            hasMicPerm: Boolean,
            mediaActive: Boolean,
            foregroundEligible: Boolean,
        ): Int = computeForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            voiceActive = voiceActive,
            hasMicPerm = hasMicPerm,
            mediaActive = mediaActive,
            foregroundEligible = foregroundEligible,
        )

        /**
         * Returns the demoted foreground service type mask when a backgrounded update drops
         * `microphone` or `mediaPlayback` from [currentFgsType] without adding any new type,
         * or `null` when the notification should be posted in place without calling `startForeground`.
         */
        @SuppressLint("InlinedApi")
        fun computeBackgroundDemotedForegroundServiceType(
            sdkInt: Int,
            currentFgsType: Int,
            desiredFgsType: Int,
            baseFgsType: Int,
        ): Int? = computeBackgroundDemotedForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            currentFgsType = currentFgsType,
            desiredFgsType = desiredFgsType,
            baseFgsType = baseFgsType,
        )

        /**
         * Returns the target foreground service type mask for a background Telecom `onAnswer`
         * promotion. Preserves already-active types that remain desired and drops any
         * no-longer-desired types, while allowing only [ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE]
         * to be newly added when present in [desiredFgsType]. Never adds
         * [ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK] without foreground eligibility.
         */
        @SuppressLint("InlinedApi")
        fun computeBackgroundTelecomMicrophonePromotionType(
            sdkInt: Int,
            currentFgsType: Int,
            desiredFgsType: Int,
            baseFgsType: Int,
        ): Int? = computeBackgroundTelecomMicrophonePromotionTypeImpl(
            sdkInt = sdkInt,
            currentFgsType = currentFgsType,
            desiredFgsType = desiredFgsType,
            baseFgsType = baseFgsType,
        )

        /**
         * Returns the target foreground service type mask for a background notification-triggered
         * media Play/Pause promotion. Preserves already-active types that remain desired and drops
         * any no-longer-desired types, while allowing only
         * [ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK] to be newly added when present in
         * [desiredFgsType]. Never adds [ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE] without
         * foreground eligibility or Telecom exemption.
         */
        @SuppressLint("InlinedApi")
        fun computeBackgroundNotificationMediaPromotionType(
            sdkInt: Int,
            currentFgsType: Int,
            desiredFgsType: Int,
            baseFgsType: Int,
        ): Int? = computeBackgroundNotificationMediaPromotionTypeImpl(
            sdkInt = sdkInt,
            currentFgsType = currentFgsType,
            desiredFgsType = desiredFgsType,
            baseFgsType = baseFgsType,
        )

        fun applyForegroundServiceWithFallback(
            sdkInt: Int,
            requestedFgsType: Int,
            startForeground: (Int) -> Unit,
        ): Int = applyForegroundServiceWithFallbackImpl(
            sdkInt = sdkInt,
            requestedFgsType = requestedFgsType,
            startForeground = startForeground,
        )

        fun resolveForegroundServiceType(
            sdkInt: Int,
            voiceActive: Boolean,
            mediaActive: Boolean,
            hasRecordAudioPermission: Boolean,
        ): Int = resolveForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            hasRecordAudioPermission = hasRecordAudioPermission,
        )

        fun computeForegroundState(
            sdkInt: Int,
            voiceActive: Boolean,
            voiceConnecting: Boolean,
            voiceMuted: Boolean,
            voiceCallLabel: String?,
            mediaActive: Boolean,
            nowPlaying: String?,
            statusText: String?,
            hasRecordAudioPermission: Boolean,
            defaultServiceTitle: String = "Linkpoint is connected",
            defaultVoiceTitle: String = "Voice call active",
            connectingText: String = "Connecting…",
            connectedText: String = "Connected",
            mutedText: String = "Muted",
            listenOnlyText: String = "Listen-only",
            muteActionLabel: String = "Mute",
            unmuteActionLabel: String = "Unmute",
            musicPlayingText: String = "Music playing",
            voiceSpeakerOn: Boolean = false,
            speakerActionLabel: String = "Speaker",
            earpieceActionLabel: String = "Earpiece",
            companionStatusText: String? = null,
            performanceDeckStatusText: String? = null,
        ): ViewerForegroundState = computeForegroundStateImpl(
            sdkInt = sdkInt,
            voiceActive = voiceActive,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceCallLabel = voiceCallLabel,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            statusText = statusText,
            hasRecordAudioPermission = hasRecordAudioPermission,
            defaultServiceTitle = defaultServiceTitle,
            defaultVoiceTitle = defaultVoiceTitle,
            connectingText = connectingText,
            connectedText = connectedText,
            mutedText = mutedText,
            listenOnlyText = listenOnlyText,
            muteActionLabel = muteActionLabel,
            unmuteActionLabel = unmuteActionLabel,
            musicPlayingText = musicPlayingText,
            voiceSpeakerOn = voiceSpeakerOn,
            speakerActionLabel = speakerActionLabel,
            earpieceActionLabel = earpieceActionLabel,
            companionStatusText = companionStatusText,
            performanceDeckStatusText = performanceDeckStatusText,
        )

        fun formatNotificationContentText(
            statusText: String?,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
            defaultStatusText: String = DEFAULT_STATUS,
            voiceActiveText: String = "Voice active",
            musicPlayingText: String = "Music playing",
            companionStatusText: String? = null,
        ): String = formatNotificationContentTextImpl(
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            defaultStatusText = defaultStatusText,
            voiceActiveText = voiceActiveText,
            musicPlayingText = musicPlayingText,
            companionStatusText = companionStatusText,
        )

        fun ensureNotificationChannel(context: Context) {
            ensureNotificationChannelImpl(context)
        }

        fun ensureMediaNotificationChannel(context: Context) {
            ensureMediaNotificationChannelImpl(context)
        }

        fun invalidateNotificationChannelCache() {
            invalidateNotificationChannelCacheImpl()
        }

        fun clearMediaNotificationSyncCache() {
            clearMediaNotificationSyncCacheImpl()
        }

        @OptIn(UnstableApi::class)
        fun createMediaNotification(
            context: Context,
            mediaSession: MediaSession,
            metadata: ParcelMediaDisplayMetadata,
            isPlaying: Boolean,
            sleepTimerRemainingText: String? = null,
        ): Notification = createMediaNotificationImpl(
            context = context,
            mediaSession = mediaSession,
            metadata = metadata,
            isPlaying = isPlaying,
            sleepTimerRemainingText = sleepTimerRemainingText,
        )

        /**
         * Publishes or dismisses the dedicated parcel audio `MediaStyle` notification while
         * leaving the main [ViewerService] session notification ([NOTIFICATION_ID]) intact.
         */
        fun syncMediaNotification(
            context: Context,
            mediaSession: MediaSession?,
            metadata: ParcelMediaDisplayMetadata?,
            isPlaying: Boolean,
            masterMuted: Boolean,
            backgroundMuted: Boolean = false,
            sleepTimerRemainingText: String? = null,
        ) {
            syncMediaNotificationImpl(
                context = context,
                mediaSession = mediaSession,
                metadata = metadata,
                isPlaying = isPlaying,
                masterMuted = masterMuted,
                backgroundMuted = backgroundMuted,
                sleepTimerRemainingText = sleepTimerRemainingText,
            )
        }

        fun refreshActiveNotification(context: Context) {
            if (!isRunning) return
            val _ = updateNotification(context = context)
        }

        fun createSessionNotification(
            context: Context,
            statusText: String?,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
            connectionState: ConnectionState = ConnectionState.CONNECTED,
            gridName: String? = null,
            regionName: String? = null,
            masterMuted: Boolean = false,
            spokenReadoutActive: Boolean = false,
            spokenReadoutMuted: Boolean = false,
            voiceConnecting: Boolean = false,
            voiceMuted: Boolean = false,
            voiceSpeakerOn: Boolean = false,
            voiceCallLabel: String? = null,
            hasRecordAudioPermission: Boolean = true,
            sdkInt: Int = Build.VERSION.SDK_INT,
            teleportState: TeleportLiveUpdateState? = null,
            regionRestartState: RegionRestartLiveUpdateState? = null,
            backgroundTaskState: BackgroundTaskLiveUpdateState? = null,
            eventCountdownState: EventCountdownLiveUpdateState? = null,
            nowMs: Long = System.currentTimeMillis(),
            canPostPromoted: Boolean = LiveUpdateNotificationSupport.canPostPromotedNotifications(context, sdkInt),
            teleportRallyState: TeleportRallyLiveUpdateState? = null,
            companionCount: Int = 0,
            liveSetNotificationState: LiveSetNotificationState? = null,
            privacyPolicy: NotificationPrivacyPolicy = NotificationPrivacyPolicy.UNRESTRICTED,
        ): Notification = createSessionNotificationImpl(
            context = context,
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            connectionState = connectionState,
            gridName = gridName,
            regionName = regionName,
            masterMuted = masterMuted,
            spokenReadoutActive = spokenReadoutActive,
            spokenReadoutMuted = spokenReadoutMuted,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceSpeakerOn = voiceSpeakerOn,
            voiceCallLabel = voiceCallLabel,
            hasRecordAudioPermission = hasRecordAudioPermission,
            sdkInt = sdkInt,
            teleportState = teleportState,
            regionRestartState = regionRestartState,
            backgroundTaskState = backgroundTaskState,
            eventCountdownState = eventCountdownState,
            nowMs = nowMs,
            canPostPromoted = canPostPromoted,
            teleportRallyState = teleportRallyState,
            companionCount = companionCount,
            liveSetNotificationState = liveSetNotificationState,
            privacyPolicy = privacyPolicy,
        )

        /**
         * Updates the ongoing foreground service notification in place using
         * [NotificationManager.notify], avoiding `startForegroundService` calls from the background.
         * Returns `true` if the service is active and the update was dispatched.
         */
        fun updateNotification(
            context: Context,
            statusText: String? = null,
            voiceActive: Boolean? = null,
            mediaActive: Boolean? = null,
            nowPlaying: String? = null,
            connectionState: ConnectionState? = null,
            gridName: String? = null,
            regionName: String? = null,
            masterMuted: Boolean? = null,
            voiceConnecting: Boolean? = null,
            voiceMuted: Boolean? = null,
            voiceSpeakerOn: Boolean? = null,
            voiceCallLabel: String? = null,
            clearStatusText: Boolean = false,
            clearNowPlaying: Boolean = false,
            clearVoiceCallLabel: Boolean = false,
            companionCount: Int? = null,
            liveSetNotificationState: LiveSetNotificationState? = null,
            clearLiveSetNotificationState: Boolean = false,
            privacyPolicy: NotificationPrivacyPolicy? = null,
            foregroundEligible: Boolean = true,
        ): Boolean = updateNotificationImpl(
            context = context,
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            connectionState = connectionState,
            gridName = gridName,
            regionName = regionName,
            masterMuted = masterMuted,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceSpeakerOn = voiceSpeakerOn,
            voiceCallLabel = voiceCallLabel,
            clearStatusText = clearStatusText,
            clearNowPlaying = clearNowPlaying,
            clearVoiceCallLabel = clearVoiceCallLabel,
            companionCount = companionCount,
            liveSetNotificationState = liveSetNotificationState,
            clearLiveSetNotificationState = clearLiveSetNotificationState,
            privacyPolicy = privacyPolicy,
            foregroundEligible = foregroundEligible,
        )

        /**
         * Synchronizes commute spoken readout notification actions (Skip / Mute Readout) with the
         * running [ViewerService] notification in place.
         */
        fun syncSpokenReadout(
            context: Context,
            active: Boolean,
            muted: Boolean,
        ): Boolean = syncSpokenReadoutImpl(
            context = context,
            active = active,
            muted = muted,
        )

        /**
         * Synchronizes cross-region teleport progress with the running [ViewerService] notification
         * so Android 16+ devices surface a Live Update progress chip during teleports and collapse
         * cleanly to the standard ongoing notification when the teleport completes or cancels.
         */
        fun syncTeleportState(
            context: Context,
            teleportSession: TeleportSessionState?,
        ): Boolean = syncTeleportStateImpl(
            context = context,
            teleportSession = teleportSession,
        )

        /**
         * Synchronizes active simulator region restart countdown state with the running
         * [ViewerService] notification in place without calling `startForegroundService`.
         */
        fun syncRegionRestartState(
            context: Context,
            restartState: RegionRestartState?,
        ): Boolean = syncRegionRestartStateImpl(
            context = context,
            restartState = restartState,
        )

        /**
         * Synchronizes active group teleport rally arrival progress with the running
         * [ViewerService] notification in place without calling `startForegroundService`.
         */
        fun syncTeleportRallyState(
            context: Context,
            rallyState: TeleportRallyLiveUpdateState?,
        ): Boolean = syncTeleportRallyStateImpl(
            context = context,
            rallyState = rallyState,
        )

        /**
         * Synchronizes background box unpack or asset upload progress with the running
         * [ViewerService] notification in place without calling `startForegroundService`.
         */
        fun syncBackgroundTaskProgress(
            context: Context,
            taskState: BackgroundTaskLiveUpdateState?,
        ): Boolean = syncBackgroundTaskProgressImpl(
            context = context,
            taskState = taskState,
        )

        /**
         * Synchronizes a fired RSVP event reminder countdown with the running [ViewerService]
         * notification in place without calling `startForegroundService`.
         */
        fun syncEventReminderCountdown(
            context: Context,
            reminder: ScheduledEventReminder?,
        ): Boolean = syncEventReminderCountdownImpl(
            context = context,
            reminder = reminder,
        )

        /**
         * Synchronizes voice and parcel media state with the running [ViewerService].
         * When [foregroundEligible] is `true`, safely promotes/demotes foreground service types on
         * the active service instance; when backgrounded, demotes any no-longer-needed microphone
         * or media playback types on the active instance and otherwise updates the notification in
         * place via [NotificationManager.notify] without calling `startForegroundService`.
         */
        fun syncMediaAndVoice(
            context: Context,
            statusText: String? = null,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
            foregroundEligible: Boolean,
            allowBackgroundMicrophonePromotion: Boolean = false,
            allowBackgroundMediaPromotion: Boolean = false,
            clearIncomingCallRinging: Boolean = false,
            masterMuted: Boolean? = null,
            voiceConnecting: Boolean = false,
            voiceMuted: Boolean = false,
            voiceSpeakerOn: Boolean = false,
            voiceCallLabel: String? = null,
            privacyPolicy: NotificationPrivacyPolicy? = null,
        ): Boolean = syncMediaAndVoiceImpl(
            context = context,
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            foregroundEligible = foregroundEligible,
            allowBackgroundMicrophonePromotion = allowBackgroundMicrophonePromotion,
            allowBackgroundMediaPromotion = allowBackgroundMediaPromotion,
            clearIncomingCallRinging = clearIncomingCallRinging,
            masterMuted = masterMuted,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceSpeakerOn = voiceSpeakerOn,
            voiceCallLabel = voiceCallLabel,
            privacyPolicy = privacyPolicy,
        )

        /**
         * Presents an incoming voice call `CallStyle` notification as the active foreground
         * service notification on [VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL] using
         * [currentFgsType] (never adding new restricted background FGS types). Returns `true`
         * when hosted by the running service, or `false` if the service is unavailable or rejects
         * `startForeground`.
         */
        fun showIncomingCallNotification(notification: Notification): Boolean = showIncomingCallNotificationImpl(notification)

        /**
         * Dismisses a hosted incoming call notification and restores the regular session
         * foreground notification on [NOTIFICATION_ID]. Returns `true` when the service restored
         * [NOTIFICATION_ID].
         */
        fun dismissIncomingCallNotification(): Boolean = dismissIncomingCallNotificationImpl()

        /**
         * Publishes a compact, throttled [SessionPresenceSnapshot] into [SessionPresenceStore]
         * from the active [ViewerService] state (or [SessionPresenceSnapshot.OFFLINE] when disconnected).
         */
        fun publishPresenceSnapshot(
            context: Context,
            connectionState: ConnectionState,
            regionName: String?,
            onlineFriendsCount: Int,
            unreadImCount: Int,
            voiceActive: Boolean,
            voiceMuted: Boolean,
            presenceStatus: PresenceStatus,
            forceImmediate: Boolean = false,
            privacyPolicy: NotificationPrivacyPolicy? = null,
        ): Boolean = publishPresenceSnapshotImpl(
            context = context,
            connectionState = connectionState,
            regionName = regionName,
            onlineFriendsCount = onlineFriendsCount,
            unreadImCount = unreadImCount,
            voiceActive = voiceActive,
            voiceMuted = voiceMuted,
            presenceStatus = presenceStatus,
            forceImmediate = forceImmediate,
            privacyPolicy = privacyPolicy,
        )
    }
}
