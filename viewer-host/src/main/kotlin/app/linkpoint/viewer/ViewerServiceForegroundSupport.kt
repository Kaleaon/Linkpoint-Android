package app.linkpoint.viewer

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.Prefs

/**
 * Pure snapshot of [ViewerService]'s foreground notification and service-type decision,
 * separated for deterministic JVM unit testing of Android 11+/14+ microphone FGS lifecycle.
 */
data class ViewerForegroundState(
    val foregroundServiceType: Int,
    val microphonePromoted: Boolean,
    val showVoiceCallActions: Boolean,
    val muteActionLabel: String?,
    val contentTitle: String,
    val contentText: String,
    val speakerActionLabel: String? = null,
)

/**
 * Clean-room runtime Wi-Fi lock controller that observes `keep_wifi_on` preference updates
 * while the foreground service is alive, acquiring or releasing the lock without logout.
 */
class WifiLockController(
    private val isKeepWifiOn: () -> Boolean,
    private val registerListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val unregisterListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val acquireLock: () -> WifiLockHandle?,
) {
    private var lock: WifiLockHandle? = null
    private var started = false

    // Strong reference required because Android SharedPreferences stores listeners weakly.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_KEEP_WIFI_ON || key == null) {
            sync()
        }
    }

    val isLockHeld: Boolean
        get() = lock?.isHeld == true

    fun start() {
        if (!started) {
            registerListener(prefListener)
            started = true
        }
        sync()
    }

    fun sync() {
        val want = isKeepWifiOn()
        if (want) {
            val handle = lock ?: acquireLock()?.also { lock = it }
            if (handle != null && !handle.isHeld) {
                val _ = runCatching { handle.acquire() }
            }
        } else {
            releaseLock()
        }
    }

    fun stop(releaseLock: Boolean = true) {
        if (started) {
            val _ = runCatching { unregisterListener(prefListener) }
            started = false
        }
        if (releaseLock) {
            releaseLock()
        } else {
            lock = null
        }
    }

    private fun releaseLock() {
        lock?.let { handle ->
            if (handle.isHeld) {
                val _ = runCatching { handle.release() }
            }
        }
        lock = null
    }
}

@SuppressLint("InlinedApi")
internal fun hasMicrophoneForegroundServiceTypeImpl(
    sdkInt: Int,
    isRunning: Boolean,
    currentFgsType: Int,
    voiceActive: Boolean,
    microphoneTimedOut: Boolean,
): Boolean {
    if (!isRunning || microphoneTimedOut) return false
    return if (sdkInt >= Build.VERSION_CODES.R) {
        (currentFgsType and ViewerService.FGS_TYPE_MICROPHONE) != 0
    } else {
        voiceActive
    }
}

internal fun hasActiveSessionImpl(intent: Intent?): Boolean {
    if (intent == null) return false
    if (intent.getBooleanExtra(ViewerService.EXTRA_ACTIVE_SESSION, false)) return true
    if (intent.getBooleanExtra(ViewerService.EXTRA_MEDIA_ONLY, false)) return true
    if (intent.getBooleanExtra(ViewerService.EXTRA_MEDIA_ACTIVE, false)) return true
    if (!intent.getStringExtra(ViewerService.EXTRA_STATUS).isNullOrBlank()) return true
    val stateName = intent.getStringExtra(ViewerService.EXTRA_STATE)
    if (!stateName.isNullOrBlank() && stateName != ConnectionState.DISCONNECTED.name) return true
    return false
}

@SuppressLint("InlinedApi")
internal fun computeBaseForegroundServiceTypeImpl(sdkInt: Int): Int = if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
} else {
    0
}

@SuppressLint("InlinedApi")
internal fun computeForegroundServiceTypeImpl(
    sdkInt: Int,
    voiceActive: Boolean,
    hasMicPerm: Boolean,
    mediaActive: Boolean,
    foregroundEligible: Boolean,
): Int {
    var fgsType = computeBaseForegroundServiceTypeImpl(sdkInt)
    if (mediaActive && foregroundEligible) {
        fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    }
    if (voiceActive && hasMicPerm && foregroundEligible && sdkInt >= Build.VERSION_CODES.R) {
        fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    }
    return fgsType
}

@SuppressLint("InlinedApi")
internal fun computeBackgroundDemotedForegroundServiceTypeImpl(
    sdkInt: Int,
    currentFgsType: Int,
    desiredFgsType: Int,
    baseFgsType: Int,
): Int? {
    val demotableMask = (if (sdkInt >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    val demotedType = (currentFgsType and desiredFgsType) or baseFgsType
    val dropsRestrictedType = ((currentFgsType and demotedType.inv()) and demotableMask) != 0
    val addsNewType = (demotedType and currentFgsType.inv()) != 0
    return if (dropsRestrictedType && !addsNewType) demotedType else null
}

@SuppressLint("InlinedApi")
internal fun computeBackgroundTelecomMicrophonePromotionTypeImpl(
    sdkInt: Int,
    currentFgsType: Int,
    desiredFgsType: Int,
    baseFgsType: Int,
): Int? {
    val micFlag = if (sdkInt >= Build.VERSION_CODES.R) ViewerService.FGS_TYPE_MICROPHONE else 0
    val promotedMic = desiredFgsType and micFlag
    val keptExisting = currentFgsType and desiredFgsType
    val targetType = keptExisting or baseFgsType or promotedMic
    val addsMic = (promotedMic and currentFgsType.inv()) != 0
    return if (addsMic) {
        targetType
    } else {
        computeBackgroundDemotedForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            currentFgsType = currentFgsType,
            desiredFgsType = desiredFgsType,
            baseFgsType = baseFgsType,
        )
    }
}

@SuppressLint("InlinedApi")
internal fun computeBackgroundNotificationMediaPromotionTypeImpl(
    sdkInt: Int,
    currentFgsType: Int,
    desiredFgsType: Int,
    baseFgsType: Int,
): Int? {
    val mediaFlag = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    val promotedMedia = desiredFgsType and mediaFlag
    val keptExisting = currentFgsType and desiredFgsType
    val targetType = keptExisting or baseFgsType or promotedMedia
    val addsMedia = (promotedMedia and currentFgsType.inv()) != 0
    return if (addsMedia) {
        targetType
    } else {
        computeBackgroundDemotedForegroundServiceTypeImpl(
            sdkInt = sdkInt,
            currentFgsType = currentFgsType,
            desiredFgsType = desiredFgsType,
            baseFgsType = baseFgsType,
        )
    }
}

internal fun applyForegroundServiceWithFallbackImpl(
    sdkInt: Int,
    requestedFgsType: Int,
    startForeground: (Int) -> Unit,
): Int = try {
    startForeground(requestedFgsType)
    requestedFgsType
} catch (e: RuntimeException) {
    if (e !is SecurityException && e !is IllegalStateException) {
        throw e
    }
    val micFlag = if (sdkInt >= Build.VERSION_CODES.R) {
        ViewerService.FGS_TYPE_MICROPHONE
    } else {
        0
    }
    if (micFlag != 0 && (requestedFgsType and micFlag) != 0) {
        val fallbackType = requestedFgsType and micFlag.inv()
        startForeground(fallbackType)
        fallbackType
    } else {
        throw e
    }
}

internal fun resolveForegroundServiceTypeImpl(
    sdkInt: Int,
    voiceActive: Boolean,
    mediaActive: Boolean,
    hasRecordAudioPermission: Boolean,
): Int = computeForegroundServiceTypeImpl(
    sdkInt = sdkInt,
    voiceActive = voiceActive,
    hasMicPerm = hasRecordAudioPermission,
    mediaActive = mediaActive,
    foregroundEligible = true,
)

internal fun computeForegroundStateImpl(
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
): ViewerForegroundState {
    val fgsType = resolveForegroundServiceTypeImpl(
        sdkInt = sdkInt,
        voiceActive = voiceActive,
        mediaActive = mediaActive,
        hasRecordAudioPermission = hasRecordAudioPermission,
    )
    val micPromoted = sdkInt >= Build.VERSION_CODES.R &&
        (fgsType and ViewerService.FGS_TYPE_MICROPHONE) != 0
    val cleanCompanionStatus = companionStatusText?.takeIf { it.isNotBlank() }
    val cleanDeckStatus = performanceDeckStatusText?.takeIf { it.isNotBlank() }
    if (voiceActive) {
        val title = voiceCallLabel?.takeIf { it.isNotBlank() } ?: defaultVoiceTitle
        val parts = buildList {
            add(if (voiceConnecting) connectingText else connectedText)
            if (!hasRecordAudioPermission) {
                add(listenOnlyText)
            } else if (voiceMuted) {
                add(mutedText)
            }
            if (mediaActive) add(nowPlaying ?: musicPlayingText)
            if (cleanDeckStatus != null) add(cleanDeckStatus)
            if (cleanCompanionStatus != null) add(cleanCompanionStatus)
        }
        return ViewerForegroundState(
            foregroundServiceType = fgsType,
            microphonePromoted = micPromoted,
            showVoiceCallActions = true,
            muteActionLabel = if (voiceMuted) unmuteActionLabel else muteActionLabel,
            contentTitle = title,
            contentText = parts.joinToString(" • "),
            speakerActionLabel = if (voiceSpeakerOn) earpieceActionLabel else speakerActionLabel,
        )
    }
    val statusParts = buildList {
        add(statusText ?: connectedText)
        if (mediaActive) add(nowPlaying ?: musicPlayingText)
        if (cleanDeckStatus != null) add(cleanDeckStatus)
        if (cleanCompanionStatus != null) add(cleanCompanionStatus)
    }
    return ViewerForegroundState(
        foregroundServiceType = fgsType,
        microphonePromoted = false,
        showVoiceCallActions = false,
        muteActionLabel = null,
        contentTitle = defaultServiceTitle,
        contentText = statusParts.joinToString(" • "),
        speakerActionLabel = null,
    )
}

internal fun ViewerService.applyForegroundNotificationImpl(
    notification: Notification,
    requestedFgsType: Int,
    baseFgsType: Int,
): Boolean {
    val sdkInt = currentSdkInt()
    val micFlag = if (sdkInt >= Build.VERSION_CODES.R) ViewerService.FGS_TYPE_MICROPHONE else 0
    val micStrippedType = if (micFlag != 0 && (requestedFgsType and micFlag) != 0) {
        requestedFgsType and micFlag.inv()
    } else {
        null
    }
    try {
        val appliedType = ViewerService.applyForegroundServiceWithFallback(
            sdkInt = sdkInt,
            requestedFgsType = requestedFgsType,
        ) { fgsType ->
            startForegroundCompat(notification, fgsType)
        }
        if (appliedType != requestedFgsType) {
            logWarning("startForeground rejected for type=$requestedFgsType; fell back to type=$appliedType")
        }
        currentFgsType = appliedType
        syncMicrophoneForegroundServiceState()
        return true
    } catch (e: SecurityException) {
        logWarning("startForeground rejected for type=$requestedFgsType; falling back", e)
    } catch (e: IllegalStateException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
            logWarning("startForeground not allowed from background for type=$requestedFgsType", e)
        } else {
            logWarning("startForeground failed with IllegalStateException for type=$requestedFgsType", e)
        }
    }

    if (requestedFgsType != baseFgsType && micStrippedType != baseFgsType) {
        try {
            startForegroundCompat(notification, baseFgsType)
            currentFgsType = baseFgsType
            syncMicrophoneForegroundServiceState()
            return true
        } catch (e: SecurityException) {
            logWarning("Base startForeground rejected for type=$baseFgsType; using notify fallback", e)
        } catch (e: IllegalStateException) {
            logWarning("Base startForeground failed for type=$baseFgsType; using notify fallback", e)
        }
    }

    postNotificationInPlace(notification)
    return false
}

@SuppressLint("InlinedApi")
internal fun ViewerService.applyMediaOnlyForegroundNotificationImpl(
    notification: Notification,
): Boolean {
    val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
    return try {
        startForegroundCompat(ViewerService.MEDIA_NOTIFICATION_ID, notification, fgsType)
        currentFgsType = fgsType
        syncMicrophoneForegroundServiceState()
        true
    } catch (e: SecurityException) {
        logWarning("Media-only startForeground rejected for type=$fgsType", e)
        false
    } catch (e: IllegalStateException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
            logWarning("Media-only startForeground not allowed from background for type=$fgsType", e)
        } else {
            logWarning("Media-only startForeground failed with IllegalStateException for type=$fgsType", e)
        }
        false
    }
}

internal fun ViewerService.stopColdOrRunningServiceImpl(
    startId: Int?,
    ensureForegroundIfCold: Boolean = true,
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
    if (!ViewerService.isRunning && ensureForegroundIfCold) {
        val baseType = ViewerService.computeBaseForegroundServiceType(currentSdkInt())
        val notification = buildNotification(
            context = this,
            statusText = lastStatusText,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
        )
        val _ = runCatching { startForegroundCompat(notification, baseType) }
            .onFailure { e ->
                logWarning("Minimal startForeground before stop failed for type=$baseType", e)
            }
    }
    timedOutFgsTypes = 0
    mediaOnlyMode = false
    if (ViewerService.activeInstance === this || ViewerService.activeInstance == null) {
        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        if (ViewerService.activeInstance === this) {
            ViewerService.activeInstance = null
        }
    }
    currentFgsType = 0
    syncMicrophoneForegroundServiceState()
    clearCachedLiveUpdateStates()
    stopForegroundCompat(Service.STOP_FOREGROUND_REMOVE)
    if (startId != null) {
        requestStopSelf(startId)
    } else {
        requestStopSelf()
    }
}

internal fun ViewerService.updateVoiceAndMediaInInstanceImpl(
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
    val sdkInt = currentSdkInt()
    var shouldPublishPresence = false
    synchronized(incomingCallFgsLock) {
        if (foregroundEligible) {
            timedOutFgsTypes = 0
        }
        val micBlocked = !foregroundEligible && isMicrophoneTimedOut(sdkInt)
        val mediaBlocked = !foregroundEligible && isMediaPlaybackTimedOut()
        val effectiveVoiceActive = if (micBlocked) false else voiceActive
        val effectiveVoiceConnecting = if (micBlocked) false else voiceConnecting
        val effectiveVoiceCallLabel = if (micBlocked) null else voiceCallLabel
        val effectiveMediaActive = if (mediaBlocked) false else mediaActive
        val effectiveNowPlaying = if (mediaBlocked) null else nowPlaying

        lastStatusText = statusText
        lastVoiceActive = effectiveVoiceActive
        lastVoiceConnecting = effectiveVoiceConnecting
        lastVoiceMuted = voiceMuted
        lastVoiceSpeakerOn = voiceSpeakerOn
        lastVoiceCallLabel = effectiveVoiceCallLabel
        lastMediaActive = effectiveMediaActive
        lastNowPlaying = effectiveNowPlaying
        if (masterMuted != null) {
            lastMasterMuted = masterMuted
        }
        if (privacyPolicy != null) {
            lastPrivacyPolicy = privacyPolicy
        }

        val clearedIncomingCallRinging = if (incomingCallRinging) {
            if (clearIncomingCallRinging) {
                incomingCallRinging = false
                deferredVoiceForegroundEligible = false
                deferredVoiceBackgroundMicPromotion = false
                true
            } else {
                if (effectiveVoiceActive) {
                    if (foregroundEligible) {
                        deferredVoiceForegroundEligible = true
                    }
                    if (allowBackgroundMicrophonePromotion) {
                        deferredVoiceBackgroundMicPromotion = true
                    }
                } else {
                    deferredVoiceForegroundEligible = false
                    deferredVoiceBackgroundMicPromotion = false
                }
                shouldPublishPresence = true
                return@synchronized
            }
        } else {
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
            false
        }

        if (mediaOnlyMode && !isSessionActive()) {
            if (effectiveMediaActive) {
                if (currentFgsType != ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK &&
                    (foregroundEligible || allowBackgroundMediaPromotion)
                ) {
                    val mediaNotification = buildMediaOnlyNotification(
                        context = this,
                        nowPlaying = effectiveNowPlaying,
                    )
                    val _ = applyMediaOnlyForegroundNotification(mediaNotification)
                }
                cancelSessionNotification()
            }
            shouldPublishPresence = true
            return@synchronized
        }

        val notification = buildNotification(
            context = this,
            statusText = statusText,
            voiceActive = effectiveVoiceActive,
            mediaActive = effectiveMediaActive,
            nowPlaying = effectiveNowPlaying,
        )

        val baseType = ViewerService.computeBaseForegroundServiceType(sdkInt)
        val desiredType = ViewerService.computeForegroundServiceType(
            sdkInt = sdkInt,
            voiceActive = effectiveVoiceActive,
            hasMicPerm = hasRecordAudioPermission(),
            mediaActive = effectiveMediaActive,
            foregroundEligible = true,
        ) and timedOutFgsTypes.inv()

        if (!foregroundEligible) {
            val targetType = when {
                allowBackgroundMicrophonePromotion && allowBackgroundMediaPromotion -> {
                    val micFlag = if (sdkInt >= Build.VERSION_CODES.R) ViewerService.FGS_TYPE_MICROPHONE else 0
                    val mediaFlag = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    val promoted = desiredType and (micFlag or mediaFlag)
                    val keptExisting = currentFgsType and desiredType
                    val candidate = keptExisting or baseType or promoted
                    val addsAllowed = (promoted and currentFgsType.inv()) != 0
                    if (addsAllowed) {
                        candidate
                    } else {
                        ViewerService.computeBackgroundDemotedForegroundServiceType(
                            sdkInt = sdkInt,
                            currentFgsType = currentFgsType,
                            desiredFgsType = desiredType,
                            baseFgsType = baseType,
                        )
                    }
                }

                allowBackgroundMicrophonePromotion -> {
                    ViewerService.computeBackgroundTelecomMicrophonePromotionType(
                        sdkInt = sdkInt,
                        currentFgsType = currentFgsType,
                        desiredFgsType = desiredType,
                        baseFgsType = baseType,
                    )
                }

                allowBackgroundMediaPromotion -> {
                    ViewerService.computeBackgroundNotificationMediaPromotionType(
                        sdkInt = sdkInt,
                        currentFgsType = currentFgsType,
                        desiredFgsType = desiredType,
                        baseFgsType = baseType,
                    )
                }

                else -> {
                    ViewerService.computeBackgroundDemotedForegroundServiceType(
                        sdkInt = sdkInt,
                        currentFgsType = currentFgsType,
                        desiredFgsType = desiredType,
                        baseFgsType = baseType,
                    )
                }
            }
            if (targetType != null) {
                val _ = applyForegroundNotification(
                    notification = notification,
                    requestedFgsType = targetType,
                    baseFgsType = baseType,
                )
            } else if (clearedIncomingCallRinging) {
                val _ = restoreSessionForegroundNotification(notification)
            } else {
                postNotificationInPlace(notification)
            }
            return@synchronized
        }

        val _ = applyForegroundNotification(
            notification = notification,
            requestedFgsType = desiredType,
            baseFgsType = baseType,
        )
        shouldPublishPresence = true
    }
    syncWifiLock()
    if (shouldPublishPresence) {
        publishCurrentPresenceSnapshot()
    }
}

internal fun ViewerService.handleStartCommand(intent: Intent?, startId: Int): Int {
    if (intent?.action == ViewerService.ACTION_MEDIA_PLAY_PAUSE) {
        if (!ViewerService.isRunning && !hasLiveHost()) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        invokeMediaPlayPause()
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_MEDIA_STOP) {
        if (!ViewerService.isRunning && !hasLiveHost()) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        invokeMediaStop()
        cancelMediaNotification()
        ViewerService.clearMediaNotificationSyncCache()
        if (mediaOnlyMode && !isSessionActive()) {
            stopColdOrRunningService(startId, ensureForegroundIfCold = false)
        }
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND) {
        if (!ViewerService.isRunning && !hasLiveHost()) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        invokeMediaSleepTimerExtend()
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_SPOKEN_READOUT_SKIP) {
        if (!ViewerService.isRunning && !hasLiveHost()) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        invokeSpokenReadoutSkip()
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_SPOKEN_READOUT_TOGGLE_MUTE) {
        if (!ViewerService.isRunning && !hasLiveHost()) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        lastSpokenReadoutMuted = invokeSpokenReadoutToggleMute()
        if (ViewerService.isRunning && !incomingCallRinging) {
            val notification = buildNotification(
                context = this,
                statusText = lastStatusText,
                voiceActive = lastVoiceActive,
                mediaActive = lastMediaActive,
                nowPlaying = lastNowPlaying,
            )
            postNotificationInPlace(notification)
        }
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_DISCONNECT) {
        val wasIncomingCallRinging = synchronized(incomingCallFgsLock) {
            val ringing = incomingCallRinging
            incomingCallRinging = false
            deferredVoiceForegroundEligible = false
            deferredVoiceBackgroundMicPromotion = false
            ringing
        }
        val keepActiveMedia = hasLiveHost() && hasActiveMediaStream() && !isMediaPlaybackTimedOut()
        if (!keepActiveMedia) {
            cancelMediaNotification()
            releaseMediaSession()
        }
        if (!hasLiveHost()) {
            publishOfflinePresence()
            releaseLocks()
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        lastConnectionState = ConnectionState.LOGGING_OUT
        lastStatusText = ViewerService.DISCONNECTING_STATUS
        lastVoiceActive = false
        lastVoiceConnecting = false
        if (keepActiveMedia) {
            lastMediaActive = true
        } else {
            lastMediaActive = false
            lastNowPlaying = null
        }
        clearCachedLiveUpdateStates()
        val notification = buildNotification(
            context = this,
            statusText = ViewerService.DISCONNECTING_STATUS,
            voiceActive = false,
            mediaActive = lastMediaActive,
            nowPlaying = lastNowPlaying,
        )
        if (ViewerService.isRunning) {
            if (wasIncomingCallRinging) {
                val _ = restoreSessionForegroundNotification(notification)
                cancelIncomingCallNotification()
            } else {
                postNotificationInPlace(notification)
            }
        } else {
            val baseType = ViewerService.computeBaseForegroundServiceType(currentSdkInt())
            val promoted = applyForegroundNotification(
                notification = notification,
                requestedFgsType = baseType,
                baseFgsType = baseType,
            )
            if (promoted) {
                ViewerService.isRunning = true
                ViewerService.activeInstance = this
                syncMicrophoneForegroundServiceState()
            }
            if (wasIncomingCallRinging) {
                cancelIncomingCallNotification()
            }
        }
        scheduleDisconnectFallback(ViewerService.DISCONNECT_FALLBACK_TIMEOUT_MS) {
            if (hasActiveMediaStream() && !isMediaPlaybackTimedOut()) {
                val mediaNotification = buildMediaOnlyNotification(
                    context = this,
                    nowPlaying = lastNowPlaying,
                )
                if (applyMediaOnlyForegroundNotification(mediaNotification)) {
                    logWarning("Disconnect fallback timer fired after ${ViewerService.DISCONNECT_FALLBACK_TIMEOUT_MS}ms; transitioning to media-only mode")
                    cancelDisconnectFallback()
                    lastConnectionState = ConnectionState.DISCONNECTED
                    lastCompanionCount = 0
                    lastVoiceActive = false
                    lastVoiceConnecting = false
                    lastVoiceCallLabel = null
                    lastMediaActive = true
                    mediaOnlyMode = true
                    ViewerService.isRunning = true
                    ViewerService.clearStopPending()
                    ViewerService.activeInstance = this
                    clearCachedLiveUpdateStates()
                    cancelSessionNotification()
                    syncWifiLock()
                    publishOfflinePresence()
                    releaseLocks()
                    return@scheduleDisconnectFallback
                }
            }
            logWarning("Disconnect fallback timer fired after ${ViewerService.DISCONNECT_FALLBACK_TIMEOUT_MS}ms; stopping service")
            if (hasActiveMediaStream()) {
                invokeMediaStop()
            }
            lastMediaActive = false
            lastNowPlaying = null
            cancelSessionNotification()
            publishOfflinePresence()
            releaseLocks()
            stopColdOrRunningService(startId, ensureForegroundIfCold = false)
        }
        invokeHostLogout()
        return Service.START_NOT_STICKY
    }

    if (intent?.action == ViewerService.ACTION_TOGGLE_MASTER_MUTE) {
        val host = resolveHost()
        val hostEffectiveState = resolveHostEffectiveConnectionState()
        val sessionActive = ViewerService.isRunning || (
            hostEffectiveState?.let {
                it != ConnectionState.DISCONNECTED && it != ConnectionState.LOGGING_OUT
            } == true
            )
        if (!sessionActive) {
            stopColdOrRunningService(startId)
            return Service.START_NOT_STICKY
        }
        host?.toggleMasterMute()
        lastMasterMuted = host?.audioSettings?.value?.masterMuted ?: !lastMasterMuted
        lastConnectionState = resolveActionToggleMuteConnectionState(
            hostEffectiveState = hostEffectiveState,
            currentState = lastConnectionState,
        )
        host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }?.let { lastRegionName = it }
        val notification = buildNotification(
            context = this,
            statusText = lastStatusText,
            voiceActive = lastVoiceActive,
            mediaActive = lastMediaActive,
            nowPlaying = lastNowPlaying,
        )
        if (ViewerService.isRunning) {
            if (!incomingCallRinging) {
                postNotificationInPlace(notification)
            }
        } else {
            val baseType = ViewerService.computeBaseForegroundServiceType(currentSdkInt())
            val promoted = applyForegroundNotification(
                notification = notification,
                requestedFgsType = baseType,
                baseFgsType = baseType,
            )
            if (promoted) {
                ViewerService.isRunning = true
                ViewerService.clearStopPending()
                ViewerService.activeInstance = this
                syncMicrophoneForegroundServiceState()
                syncWifiLock()
            } else {
                stopColdOrRunningService(startId, ensureForegroundIfCold = false)
            }
        }
        return Service.START_NOT_STICKY
    }

    if (!ViewerService.hasActiveSession(intent)) {
        stopColdOrRunningService(startId)
        return Service.START_NOT_STICKY
    }

    cancelDisconnectFallback()
    val safeIntent = intent!!
    val host = resolveHost()
    val stateName = safeIntent.getStringExtra(ViewerService.EXTRA_STATE)
    val connectionState = resolveServiceStartConnectionState(
        explicitStateName = stateName,
        hostEffectiveState = resolveHostEffectiveConnectionState(),
        fallbackState = if (ViewerService.isRunning) lastConnectionState else ConnectionState.CONNECTED,
    )
    val gridName = safeIntent.getStringExtra(ViewerService.EXTRA_GRID_NAME)?.takeIf { it.isNotBlank() }
    val regionName = safeIntent.getStringExtra(ViewerService.EXTRA_REGION_NAME)?.takeIf { it.isNotBlank() }
        ?: host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }
    val voiceActive = safeIntent.getBooleanExtra(ViewerService.EXTRA_VOICE_ACTIVE, false)
    val voiceConnecting = safeIntent.getBooleanExtra(ViewerService.EXTRA_VOICE_CONNECTING, false)
    val voiceMuted = safeIntent.getBooleanExtra(ViewerService.EXTRA_VOICE_MUTED, false)
    val voiceSpeakerOn = safeIntent.getBooleanExtra(ViewerService.EXTRA_VOICE_SPEAKER_ON, false)
    val voiceCallLabel = safeIntent.getStringExtra(ViewerService.EXTRA_VOICE_CALL_LABEL)?.takeIf { it.isNotBlank() }
    val mediaActive = safeIntent.getBooleanExtra(ViewerService.EXTRA_MEDIA_ACTIVE, false)
    val nowPlaying = safeIntent.getStringExtra(ViewerService.EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
    val statusText = safeIntent.getStringExtra(ViewerService.EXTRA_STATUS)?.takeIf { it.isNotBlank() }
        ?: ViewerService.DEFAULT_STATUS
    val foregroundEligible = safeIntent.getBooleanExtra(ViewerService.EXTRA_FOREGROUND_ELIGIBLE, false)
    val sdkInt = currentSdkInt()
    if (foregroundEligible) {
        timedOutFgsTypes = 0
    }
    val micBlocked = !foregroundEligible && isMicrophoneTimedOut(sdkInt)
    val mediaBlocked = !foregroundEligible && isMediaPlaybackTimedOut()
    val effectiveVoiceActive = if (micBlocked) false else voiceActive
    val effectiveVoiceConnecting = if (micBlocked) false else voiceConnecting
    val effectiveVoiceCallLabel = if (micBlocked) null else voiceCallLabel
    val effectiveMediaActive = if (mediaBlocked) false else mediaActive
    val effectiveNowPlaying = if (mediaBlocked) null else nowPlaying
    val masterMuted = if (safeIntent.hasExtra(ViewerService.EXTRA_MASTER_MUTED)) {
        safeIntent.getBooleanExtra(ViewerService.EXTRA_MASTER_MUTED, false)
    } else {
        host?.audioSettings?.value?.masterMuted ?: lastMasterMuted
    }
    val spokenReadoutActive = if (safeIntent.hasExtra(ViewerService.EXTRA_SPOKEN_READOUT_ACTIVE)) {
        safeIntent.getBooleanExtra(ViewerService.EXTRA_SPOKEN_READOUT_ACTIVE, false)
    } else {
        host?.audioSettings?.value?.spokenReadoutEnabled ?: lastSpokenReadoutActive
    }
    val spokenReadoutMuted = if (safeIntent.hasExtra(ViewerService.EXTRA_SPOKEN_READOUT_MUTED)) {
        safeIntent.getBooleanExtra(ViewerService.EXTRA_SPOKEN_READOUT_MUTED, false)
    } else {
        host?.spokenReadout?.state?.value?.isMuted ?: lastSpokenReadoutMuted
    }
    val companionCount = if (safeIntent.hasExtra(ViewerService.EXTRA_COMPANION_COUNT)) {
        safeIntent.getIntExtra(ViewerService.EXTRA_COMPANION_COUNT, 0).coerceAtLeast(0)
    } else {
        host?.companionSessionManager?.activeSessionCount() ?: lastCompanionCount
    }
    val liveSetNotificationState = safeIntent.readLiveSetNotificationExtrasOr {
        host?.performanceDeckNotificationState() ?: lastLiveSetNotificationState
    }
    val privacyPolicy = if (safeIntent.hasExtra(ViewerService.EXTRA_HIDE_NAMES) || safeIntent.hasExtra(ViewerService.EXTRA_HIDE_LOCATION)) {
        NotificationPrivacyPolicy(
            hideNames = safeIntent.getBooleanExtra(ViewerService.EXTRA_HIDE_NAMES, false),
            hideLocation = safeIntent.getBooleanExtra(ViewerService.EXTRA_HIDE_LOCATION, false),
        )
    } else {
        host?.currentNotificationPrivacyPolicy() ?: lastPrivacyPolicy
    }

    lastConnectionState = connectionState
    lastGridName = gridName
    lastRegionName = regionName
    lastStatusText = statusText
    lastVoiceActive = effectiveVoiceActive
    lastVoiceConnecting = effectiveVoiceConnecting
    lastVoiceMuted = voiceMuted
    lastVoiceSpeakerOn = voiceSpeakerOn
    lastVoiceCallLabel = effectiveVoiceCallLabel
    lastMediaActive = effectiveMediaActive
    lastNowPlaying = effectiveNowPlaying
    lastMasterMuted = masterMuted
    lastSpokenReadoutActive = spokenReadoutActive
    lastSpokenReadoutMuted = spokenReadoutMuted
    lastCompanionCount = companionCount
    lastLiveSetNotificationState = liveSetNotificationState
    lastPrivacyPolicy = privacyPolicy
    host?.let { h ->
        lastOnlineFriendsCount = h.session.friends.value.count { it.online == true }
        lastUnreadImCount = h.session.chatUnreadState.value.messagesTotal
        lastPresenceStatus = h.session.presenceConfig.value.status
    }

    if (ViewerService.isRunning && incomingCallRinging) {
        ViewerService.clearStopPending()
        syncWifiLock()
        publishCurrentPresenceSnapshot(forceImmediate = true)
        return Service.START_NOT_STICKY
    }

    val explicitMediaOnly = safeIntent.getBooleanExtra(ViewerService.EXTRA_MEDIA_ONLY, false)
    val sessionActiveForStart = (
        connectionState != ConnectionState.DISCONNECTED &&
            connectionState != ConnectionState.LOGGING_OUT
        ) || companionCount > 0
    val isMediaOnlyStart = !sessionActiveForStart && (explicitMediaOnly || effectiveMediaActive)
    if (isMediaOnlyStart) {
        if (!effectiveMediaActive) {
            stopColdOrRunningService(startId, ensureForegroundIfCold = !ViewerService.isRunning)
            return Service.START_NOT_STICKY
        }
        val wasMediaOnly = mediaOnlyMode
        lastVoiceActive = false
        lastVoiceConnecting = false
        lastVoiceCallLabel = null
        clearCachedLiveUpdateStates()
        val mediaNotification = buildMediaOnlyNotification(
            context = this,
            nowPlaying = effectiveNowPlaying,
        )
        val promoted = applyMediaOnlyForegroundNotification(mediaNotification)
        if (promoted || (ViewerService.isRunning && wasMediaOnly)) {
            mediaOnlyMode = true
            if (promoted) {
                cancelSessionNotification()
            }
            ViewerService.isRunning = true
            ViewerService.clearStopPending()
            ViewerService.activeInstance = this
            syncMicrophoneForegroundServiceState()
            syncWifiLock()
            publishCurrentPresenceSnapshot(forceImmediate = true)
        } else {
            mediaOnlyMode = false
            lastMediaActive = false
            lastNowPlaying = null
            invokeMediaStop()
            cancelSessionNotification()
            publishOfflinePresence()
            releaseLocks()
            stopColdOrRunningService(startId, ensureForegroundIfCold = false)
        }
        return Service.START_NOT_STICKY
    }

    val wasMediaOnly = mediaOnlyMode
    val notification = buildNotification(
        context = this,
        statusText = statusText,
        voiceActive = effectiveVoiceActive,
        mediaActive = effectiveMediaActive,
        nowPlaying = effectiveNowPlaying,
    )

    val baseType = ViewerService.computeBaseForegroundServiceType(sdkInt)
    val fgsType = ViewerService.computeForegroundServiceType(
        sdkInt = sdkInt,
        voiceActive = effectiveVoiceActive,
        hasMicPerm = hasRecordAudioPermission(),
        mediaActive = effectiveMediaActive,
        foregroundEligible = foregroundEligible,
    ) and timedOutFgsTypes.inv()

    val promoted = applyForegroundNotification(
        notification = notification,
        requestedFgsType = fgsType,
        baseFgsType = baseType,
    )
    if (promoted || ViewerService.isRunning) {
        if (promoted) {
            mediaOnlyMode = false
        }
        if (promoted && wasMediaOnly && effectiveMediaActive) {
            repostMediaNotificationAfterSessionPromotion()
        }
        ViewerService.isRunning = true
        ViewerService.clearStopPending()
        ViewerService.activeInstance = this
        syncMicrophoneForegroundServiceState()
        syncWifiLock()
        publishCurrentPresenceSnapshot(forceImmediate = true)
    } else {
        mediaOnlyMode = false
        stopColdOrRunningService(startId, ensureForegroundIfCold = false)
    }
    return Service.START_NOT_STICKY
}

/**
 * Resolves the [ConnectionState] to retain on [ViewerService] during `ACTION_TOGGLE_MASTER_MUTE`
 * (and presence snapshot sync) so an active service never overwrites a resolved `RECONNECTING` or
 * `CONNECTING` state with raw [ConnectionState.DISCONNECTED].
 */
fun resolveActionToggleMuteConnectionState(
    hostEffectiveState: ConnectionState?,
    currentState: ConnectionState,
): ConnectionState = when (hostEffectiveState) {
    null, ConnectionState.DISCONNECTED -> currentState
    else -> hostEffectiveState
}

/**
 * Resolves the [ConnectionState] for [ViewerService.onStartCommand] from `EXTRA_STATE`, falling
 * back to [hostEffectiveState] (when active/non-disconnected) and finally [fallbackState] so
 * intents without `EXTRA_STATE` preserve resolved `RECONNECTING`/`CONNECTING` states instead of
 * falling back to raw [ConnectionState.DISCONNECTED].
 */
fun resolveServiceStartConnectionState(
    explicitStateName: String?,
    hostEffectiveState: ConnectionState?,
    fallbackState: ConnectionState = ConnectionState.CONNECTED,
): ConnectionState {
    val explicit = explicitStateName?.let { raw ->
        ConnectionState.entries.firstOrNull { it.name == raw }
    }
    if (explicit != null) return explicit
    if (hostEffectiveState != null && hostEffectiveState != ConnectionState.DISCONNECTED) {
        return hostEffectiveState
    }
    return fallbackState
}
