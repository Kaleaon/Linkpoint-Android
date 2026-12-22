package app.linkpoint.viewer

import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.voice.VoiceTelecomCoordinator

internal enum class IncomingCallAlertMode {
    NONE,
    FOREGROUND_RINGTONE,
    PENDING_POLICY_WARMUP,
    BACKGROUND_NOTIFICATION,
}

internal data class IncomingCallAlertSnapshot(
    val incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    val doNotDisturb: Boolean,
    val notifyIncomingVoiceCalls: Boolean,
    val appInForeground: Boolean,
    val silencedCallId: String?,
    val audioPolicyState: SystemAudioPolicyGate.PolicyState = SystemAudioPolicyGate.PolicyState(
        isCacheWarm = true,
        revision = 0L,
    ),
)

internal fun incomingCallAlertSnapshots(
    incomingCall: kotlinx.coroutines.flow.Flow<app.linkpoint.core.voice.IncomingVoiceCall?>,
    doNotDisturb: kotlinx.coroutines.flow.Flow<Boolean>,
    notifyIncomingVoiceCalls: kotlinx.coroutines.flow.Flow<Boolean>,
    appInForeground: kotlinx.coroutines.flow.Flow<Boolean>,
    silencedIncomingCallId: kotlinx.coroutines.flow.Flow<String?>,
    audioPolicyState: kotlinx.coroutines.flow.Flow<SystemAudioPolicyGate.PolicyState>,
): kotlinx.coroutines.flow.Flow<IncomingCallAlertSnapshot> {
    val base = kotlinx.coroutines.flow.combine(
        incomingCall,
        doNotDisturb,
        notifyIncomingVoiceCalls,
        appInForeground,
        silencedIncomingCallId,
    ) { incoming, dnd, notifyCalls, inForeground, silencedId ->
        IncomingCallAlertSnapshot(
            incoming = incoming,
            doNotDisturb = dnd,
            notifyIncomingVoiceCalls = notifyCalls,
            appInForeground = inForeground,
            silencedCallId = silencedId,
        )
    }
    return kotlinx.coroutines.flow.combine(base, audioPolicyState) { snap, policyState ->
        snap.copy(audioPolicyState = policyState)
    }
}

/** Returns true only when an incoming voice call is ringing and Do Not Disturb is off. */
internal fun shouldShowIncomingVoiceCallNotification(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
): Boolean = incoming != null && !doNotDisturb

/**
 * Returns true when a missed voice call may post an Android notification:
 * Do Not Disturb is off, missed voice call alerts are enabled, and the app is backgrounded.
 */
internal fun shouldPostMissedVoiceCallNotification(
    doNotDisturb: Boolean,
    notifyMissedVoiceCalls: Boolean,
    appInForeground: Boolean,
): Boolean = !doNotDisturb && notifyMissedVoiceCalls && !appInForeground

/** Returns true only when [requestedCallId] is non-blank and matches the pending incoming [pendingCallId]. */
internal fun matchesIncomingCallForAccept(
    requestedCallId: String?,
    pendingCallId: String?,
): Boolean {
    val normalizedRequested = requestedCallId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val normalizedPending = pendingCallId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    return normalizedRequested == normalizedPending
}

/**
 * Resolves how an incoming WebRTC voice call should alert the user based on in-app Do Not Disturb,
 * the Incoming Voice Calls preference, foreground/background state, OS audio policy readiness, and
 * foreground Silence state.
 */
internal fun resolveIncomingCallAlertMode(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
    notifyIncomingVoiceCalls: Boolean,
    appInForeground: Boolean,
    silencedCallId: String?,
    audioPolicyWarm: Boolean = true,
): IncomingCallAlertMode {
    if (!shouldShowIncomingVoiceCallNotification(incoming, doNotDisturb) || !notifyIncomingVoiceCalls) {
        return IncomingCallAlertMode.NONE
    }
    if (silencedCallId != null && silencedCallId == incoming?.callId) return IncomingCallAlertMode.NONE
    return if (appInForeground) {
        if (audioPolicyWarm) {
            IncomingCallAlertMode.FOREGROUND_RINGTONE
        } else {
            IncomingCallAlertMode.PENDING_POLICY_WARMUP
        }
    } else {
        IncomingCallAlertMode.BACKGROUND_NOTIFICATION
    }
}

/**
 * Filters [incoming] before syncing with [VoiceTelecomCoordinator]: returns `null` when
 * Do Not Disturb is active, Incoming Voice Calls alerts are disabled, or [silencedCallId]
 * matches [incoming.callId], so Android Telecom does not ring or cancels an unanswered invite.
 */
internal fun resolveTelecomIncomingCall(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
    notifyIncomingVoiceCalls: Boolean,
    silencedCallId: String?,
): app.linkpoint.core.voice.IncomingVoiceCall? {
    if (!shouldShowIncomingVoiceCallNotification(incoming, doNotDisturb) || !notifyIncomingVoiceCalls) {
        return null
    }
    if (silencedCallId != null && silencedCallId == incoming?.callId) return null
    return incoming
}
