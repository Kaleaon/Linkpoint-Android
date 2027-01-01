package app.linkpoint.viewer

import android.content.Intent
import android.media.AudioDeviceInfo
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.data.voiceHandheldSpeakerDefault
import app.linkpoint.viewer.data.voiceHardwarePttBinding
import app.linkpoint.viewer.data.voicePttEnabled
import app.linkpoint.viewer.data.voicePttToggleMode
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.voice.dispatchHardwarePttMediaButtonEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun ViewerHost.silenceIncomingCallRingtoneImpl() {
    val currentCallId = session.voice.incomingCall.value?.callId
    if (currentCallId != null) {
        silencedIncomingCallId.value = currentCallId
    }
    incomingCallRingtone.stop()
    dismissIncomingVoiceCallNotificationAsync(expectedCallId = currentCallId)
}

internal fun ViewerHost.acceptIncomingVoiceCallImpl(
    callId: String?,
    fromTelecomAnswer: Boolean = false,
) {
    val normalizedCallId = callId?.trim()?.takeIf { it.isNotEmpty() } ?: return
    val pending = session.voice.incomingCall.value
    if (pending == null) {
        incomingCallRingtone.stop()
        dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
        return
    }
    if (!matchesIncomingCallForAccept(normalizedCallId, pending.callId)) {
        return
    }
    incomingCallRingtone.stop()
    dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
    voiceTelecomCoordinator.onLocalCallAnswered(normalizedCallId)
    val allowForegroundPromotion = appInForeground.value
    if (fromTelecomAnswer && !allowForegroundPromotion) {
        backgroundTelecomPromotionPending = true
        backgroundTelecomPromotionAcceptCompleted = false
        backgroundTelecomPromotionLabel = pending.label
    }
    val promoteSyncJob = if (allowForegroundPromotion || fromTelecomAnswer) {
        syncVoiceAndMediaForegroundService(
            snapshot = currentVoiceServiceSyncSnapshot().copy(
                voiceState = VoiceSessionState.CONNECTING,
                activeCallLabel = pending.label,
            ),
            foregroundEligible = allowForegroundPromotion,
            allowBackgroundMicrophonePromotion = fromTelecomAnswer && !allowForegroundPromotion,
            startIfNotRunning = allowForegroundPromotion,
            clearIncomingCallRinging = true,
        )
    } else {
        null
    }
    scope.launch {
        promoteSyncJob?.join()
        val accepted = runCatching { session.acceptIncomingVoiceCall(normalizedCallId) }
            .getOrDefault(false)
        if (!accepted) {
            voiceTelecomCoordinator.onIncomingCallAcceptFailed(normalizedCallId)
            if (voiceTelecomCoordinator.isCallOnHold.value) {
                val _ = voiceTelecomCoordinator.requestResumeCall()
            }
        }
        if (backgroundTelecomPromotionPending) {
            val isVoiceLive = isLiveVoiceSession(
                voiceState = session.voice.state.value,
                voiceContinuityActive = session.voice.voiceContinuityActive.value,
            )
            if (!accepted && !isVoiceLive) {
                // The answered call never connected: drop the promotion hold
                // and demote the microphone type again.
                clearBackgroundTelecomPromotion()
                val _ = syncVoiceAndMediaForegroundService(
                    foregroundEligible = appInForeground.value,
                    startIfNotRunning = false,
                )
            } else {
                backgroundTelecomPromotionAcceptCompleted = true
            }
        }
    }
}

internal fun ViewerHost.rejectIncomingVoiceCallImpl(callId: String? = null) {
    val normalizedCallId = callId?.trim()?.takeIf { it.isNotEmpty() }
        ?: session.voice.incomingCall.value?.callId
    clearBackgroundTelecomPromotion()
    incomingCallRingtone.stop()
    dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
    voiceTelecomCoordinator.onIncomingCallRejectedLocally(callId)
    session.rejectIncomingVoiceCall(callId)
}

internal fun ViewerHost.toggleVoiceMuteImpl() {
    val current = session.voice.microphoneMuted.value
    session.voice.setMicrophoneMuted(!current)
}

internal fun ViewerHost.selectVoiceAudioRouteImpl(
    deviceType: Int,
    endpointId: String? = null,
): Boolean {
    val applied = voiceEngine.selectAudioRoute(deviceType, endpointId)
    if (applied && (deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || deviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) {
        val preferSpeaker = deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        prefs.voiceHandheldSpeakerDefault = preferSpeaker
        voiceEngine.setDefaultHandheldSpeaker(preferSpeaker)
    }
    return applied
}

internal fun ViewerHost.toggleVoiceSpeakerphoneImpl(): Boolean {
    val applied = voiceEngine.toggleSpeakerphone()
    val activeType = voiceEngine.audioRoutingState.value.activeRoute?.deviceType
    if (applied && (activeType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || activeType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) {
        val preferSpeaker = activeType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        prefs.voiceHandheldSpeakerDefault = preferSpeaker
        voiceEngine.setDefaultHandheldSpeaker(preferSpeaker)
    }
    return applied
}

internal fun ViewerHost.refreshVoiceAudioRoutesImpl() {
    voiceEngine.refreshAudioRoutes()
}

internal fun ViewerHost.recenterHeadTrackingImpl() {
    headTrackingHub.recenter()
}

internal fun ViewerHost.hangUpVoiceCallImpl() {
    clearBackgroundTelecomPromotion()
    voiceTelecomCoordinator.onLocalHangUp()
    scope.launch {
        val _ = runCatching { session.leaveVoice() }
    }
}

internal fun ViewerHost.openVoiceCallUiImpl() {
    requestAppNavigation(tab = "WORLD", worldTool = "VOICE_MIXER")
}

internal fun ViewerHost.openRegionRestartEvacuationUiImpl() {
    requestAppNavigation(tab = "WORLD")
    openNotificationDrawer()
}

internal suspend fun ViewerHost.handleIncomingVoiceCallTimedOutImpl(call: app.linkpoint.core.voice.IncomingVoiceCall) {
    voiceTelecomCoordinator.onIncomingCallTimedOut(call.callId)
    val _ = session.recordMissedVoiceCall(call)
    val isVipCaller = isVipIncomingVoiceCall(call, vipFriendIds.value)
    val shouldPostMissed = shouldPostMissedVoiceCallNotification(
        doNotDisturb = session.doNotDisturb.value,
        notifyMissedVoiceCalls = notifyMissedVoiceCalls.value,
        appInForeground = appInForeground.value,
        isVipCaller = isVipCaller,
    )
    withContext(Dispatchers.IO) {
        VoiceCallNotifications.dismissIncomingCall(app)
        if (shouldPostMissed) {
            val _ = VoiceCallNotifications.showMissedCall(
                context = app,
                call = call,
                isVipCaller = isVipCaller,
                hideNames = currentNotificationPrivacyPolicy().hideNames,
            )
        }
    }
}

internal fun ViewerHost.dismissIncomingVoiceCallNotificationAsyncImpl(expectedCallId: String? = null) {
    val _ = scope.launch(notificationIoDispatcher) {
        VoiceCallNotifications.dismissIncomingCall(
            context = app,
            expectedCallId = expectedCallId,
        )
    }
}

internal fun ViewerHost.callBackMissedVoiceCallImpl(
    sessionId: UUID,
    label: String,
    isGroupCall: Boolean,
    targetAgentId: UUID? = null,
    notificationId: String? = null,
) {
    notificationId?.let { session.markNotificationRead(it) }
    val _ = scope.launch(notificationIoDispatcher) {
        VoiceCallNotifications.dismissMissedCall(app, sessionId.toString())
    }
    openVoiceCallUi()
    scope.launch {
        val _ = runCatching {
            session.startVoiceCall(
                sessionId = sessionId,
                label = label,
                isGroupCall = isGroupCall,
                targetAgentId = targetAgentId,
            )
        }
    }
}

internal fun ViewerHost.setVoicePttEnabledImpl(enabled: Boolean) {
    prefs.voicePttEnabled = enabled
    session.voice.setPttEnabled(enabled)
}

internal fun ViewerHost.setVoicePttToggleModeImpl(toggle: Boolean) {
    prefs.voicePttToggleMode = toggle
    session.voice.setPttToggleMode(toggle)
}

internal fun ViewerHost.isSpatialHeadsetHookPttActiveImpl(): Boolean = session.voice.isSpatialChannel.value &&
    session.voice.pttEnabled.value &&
    voiceHardwarePttBinding.value == HardwarePttBinding.HEADSET_HOOK

internal fun ViewerHost.releaseHardwarePttHoldImpl(clearToggleDownTracking: Boolean = false) {
    val voice = session.voice
    val isHoldModeActive = voice.pttEnabled.value &&
        !voice.pttToggleMode.value &&
        voice.pttActive.value
    val _ = hardwarePttKeyRouter.releaseHold(
        isHoldModePttActive = isHoldModeActive,
        clearToggleDownTracking = clearToggleDownTracking,
        onSetUserPttState = voice::setUserPttState,
    )
}

internal fun ViewerHost.dispatchBackgroundHeadsetPttMediaButtonImpl(mediaButtonIntent: Intent?): Boolean = dispatchHardwarePttMediaButtonEvent(
    mediaButtonIntent = mediaButtonIntent,
    router = hardwarePttKeyRouter,
    binding = voiceHardwarePttBinding.value,
    voice = session.voice,
    context = app,
    hapticsEnabled = hapticFeedbackEnabled.value,
    performUiAudio = ::playUiInteractionSound,
)

internal fun ViewerHost.setVoiceHardwarePttBindingImpl(binding: HardwarePttBinding) {
    if (voiceHardwarePttBinding.value != binding) {
        releaseHardwarePttHold(clearToggleDownTracking = true)
    }
    prefs.voiceHardwarePttBinding = binding
    voiceHardwarePttBinding.value = binding
}
