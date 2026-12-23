package app.linkpoint.viewer

import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.voice.VoiceTelecomCoordinator
import java.util.UUID

internal enum class IncomingCallAlertMode {
    NONE,
    FOREGROUND_RINGTONE,
    FOREGROUND_VIP_DND_NOTIFICATION,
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
    val isVipCaller: Boolean = false,
    val systemDndActive: Boolean = false,
)

/**
 * Returns true only when [incoming] is a direct P2P voice call whose non-null [callerId]
 * belongs to [vipFriendIds]. Group voice calls are never treated as VIP breakthroughs.
 */
internal fun isVipIncomingVoiceCall(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    vipFriendIds: Set<UUID>,
): Boolean {
    if (incoming == null || incoming.isGroupCall) return false
    val callerId = incoming.callerId ?: return false
    return callerId in vipFriendIds
}

internal fun incomingCallAlertSnapshots(
    incomingCall: kotlinx.coroutines.flow.Flow<app.linkpoint.core.voice.IncomingVoiceCall?>,
    doNotDisturb: kotlinx.coroutines.flow.Flow<Boolean>,
    notifyIncomingVoiceCalls: kotlinx.coroutines.flow.Flow<Boolean>,
    appInForeground: kotlinx.coroutines.flow.Flow<Boolean>,
    silencedIncomingCallId: kotlinx.coroutines.flow.Flow<String?>,
    audioPolicyState: kotlinx.coroutines.flow.Flow<SystemAudioPolicyGate.PolicyState>,
    vipFriendIds: kotlinx.coroutines.flow.Flow<Set<UUID>> = kotlinx.coroutines.flow.flowOf(emptySet()),
    systemDndActive: kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false),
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
    return kotlinx.coroutines.flow.combine(
        base,
        audioPolicyState,
        vipFriendIds,
        systemDndActive,
    ) { snap, policyState, vips, osDnd ->
        snap.copy(
            audioPolicyState = policyState,
            isVipCaller = isVipIncomingVoiceCall(snap.incoming, vips),
            systemDndActive = osDnd,
        )
    }
}

/**
 * Returns true when an incoming voice call is ringing and either Do Not Disturb is off
 * or the caller is a starred VIP friend on a direct P2P call.
 */
internal fun shouldShowIncomingVoiceCallNotification(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
    isVipCaller: Boolean = false,
): Boolean = incoming != null && (!doNotDisturb || (isVipCaller && !incoming.isGroupCall))

/**
 * Returns true when a missed voice call may post an Android notification:
 * either Do Not Disturb is off or the caller is a starred VIP friend, missed voice call alerts
 * are enabled, and the app is backgrounded.
 */
internal fun shouldPostMissedVoiceCallNotification(
    doNotDisturb: Boolean,
    notifyMissedVoiceCalls: Boolean,
    appInForeground: Boolean,
    isVipCaller: Boolean = false,
): Boolean = (!doNotDisturb || isVipCaller) && notifyMissedVoiceCalls && !appInForeground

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
 * VIP caller status, the Incoming Voice Calls preference, foreground/background state, OS audio
 * policy readiness, and foreground Silence state.
 */
internal fun resolveIncomingCallAlertMode(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
    notifyIncomingVoiceCalls: Boolean,
    appInForeground: Boolean,
    silencedCallId: String?,
    audioPolicyWarm: Boolean = true,
    isVipCaller: Boolean = false,
    systemDndActive: Boolean = false,
    vipChannelCanBypassDnd: Boolean = false,
): IncomingCallAlertMode {
    if (
        !shouldShowIncomingVoiceCallNotification(
            incoming = incoming,
            doNotDisturb = doNotDisturb,
            isVipCaller = isVipCaller,
        ) ||
        !notifyIncomingVoiceCalls
    ) {
        return IncomingCallAlertMode.NONE
    }
    if (silencedCallId != null && silencedCallId == incoming?.callId) return IncomingCallAlertMode.NONE
    return if (appInForeground) {
        if (!audioPolicyWarm) {
            IncomingCallAlertMode.PENDING_POLICY_WARMUP
        } else if (isVipCaller && systemDndActive) {
            if (vipChannelCanBypassDnd) {
                IncomingCallAlertMode.FOREGROUND_VIP_DND_NOTIFICATION
            } else {
                IncomingCallAlertMode.NONE
            }
        } else {
            IncomingCallAlertMode.FOREGROUND_RINGTONE
        }
    } else {
        IncomingCallAlertMode.BACKGROUND_NOTIFICATION
    }
}

/**
 * Filters [incoming] before syncing with [VoiceTelecomCoordinator]: returns `null` when
 * Do Not Disturb is active (unless [isVipCaller] is true for a direct P2P call), Incoming Voice
 * Calls alerts are disabled, or [silencedCallId] matches [incoming.callId], so Android Telecom
 * does not ring or cancels an unanswered invite.
 */
internal fun resolveTelecomIncomingCall(
    incoming: app.linkpoint.core.voice.IncomingVoiceCall?,
    doNotDisturb: Boolean,
    notifyIncomingVoiceCalls: Boolean,
    silencedCallId: String?,
    isVipCaller: Boolean = false,
): app.linkpoint.core.voice.IncomingVoiceCall? {
    if (
        !shouldShowIncomingVoiceCallNotification(
            incoming = incoming,
            doNotDisturb = doNotDisturb,
            isVipCaller = isVipCaller,
        ) ||
        !notifyIncomingVoiceCalls
    ) {
        return null
    }
    if (silencedCallId != null && silencedCallId == incoming?.callId) return null
    return incoming
}
