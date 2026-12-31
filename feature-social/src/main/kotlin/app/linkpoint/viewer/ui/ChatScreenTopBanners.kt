package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import kotlinx.coroutines.CoroutineScope

/**
 * Reading-measure-aligned top status and incoming voice call banners for [ChatScreen].
 */
@Composable
fun ChatScreenTopBanners(
    host: ViewerHost,
    isConnected: Boolean,
    scope: CoroutineScope,
    chatContext: Context,
) {
    val incomingVoiceCall by host.session.incomingVoiceCall.collectAsStateWithLifecycle()
    val isIncomingCallRinging by host.isIncomingCallRinging.collectAsStateWithLifecycle()
    val callActionState by host.voiceActionCoordinator.callState.collectAsStateWithLifecycle()
    val busyCallingLabel = stringResource(ViewerResourceBridge.stringResByName("voice_action_busy_calling", "Connecting voice call…"))
    val acceptCallFailedMsg = stringResource(ViewerResourceBridge.stringResByName("voice_call_accept_failed", "Could not accept the voice call. Please try again."))
    val declineCallFailedMsg = stringResource(ViewerResourceBridge.stringResByName("voice_call_decline_failed", "Could not decline the voice call. Please try again."))
    fun acceptPendingIncomingCall() {
        val pendingCall = incomingVoiceCall ?: return
        val _ = host.voiceActionCoordinator.tryLaunch(
            scope = scope,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = busyCallingLabel,
            scopeKey = "incoming",
            formatFailure = { formatVoiceFailure(chatContext, it, acceptCallFailedMsg, isCallAction = true) },
        ) {
            host.session.acceptVoiceCallResult(pendingCall)
        }
    }
    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
        onGranted = { acceptPendingIncomingCall() },
        onDenied = {
            host.session.voice.setMicrophoneMuted(true)
            acceptPendingIncomingCall()
        },
    )
    if (!isConnected) {
        ResponsiveReadingChromeContainer {
            SimulatorReconnectingBanner(
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                testTag = "chat_reconnecting_banner",
            )
        }
    }
    val pendingCall = incomingVoiceCall
    if (pendingCall != null) {
        ResponsiveReadingChromeContainer {
            IncomingVoiceCallBanner(
                call = pendingCall,
                onAccept = {
                    host.incomingCallRingtone.stop()
                    micPermRequester.request()
                },
                onDecline = {
                    host.incomingCallRingtone.stop()
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.CALL_SIGNALING,
                        runningLabel = busyCallingLabel,
                        scopeKey = "incoming",
                        formatFailure = { formatVoiceFailure(chatContext, it, declineCallFailedMsg, isCallAction = true) },
                    ) {
                        host.session.declineVoiceCallResult(pendingCall)
                    }
                },
                isRinging = isIncomingCallRinging,
                onSilence = {
                    host.silenceIncomingCallRingtone()
                },
                busy = callActionState.isBusy,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            )
        }
    }
    ResponsiveReadingChromeContainer {
        LinkpointInlineStatusBanner(
            feedback = callActionState.feedbackForScope("incoming"),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            onDismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "incoming") },
            testTag = "chat_incoming_voice_call_feedback_banner",
        )
    }
}
