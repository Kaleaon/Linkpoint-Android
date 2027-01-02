package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceAvailability
import app.linkpoint.core.voice.VoiceEvent
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun resolveVoicePttHoldButtonBorder(
    look: ResolvedLook,
    borderColor: Color,
    pttActive: Boolean,
): BorderStroke? = if (
    !pttActive ||
    shouldSuppressTonalSurfaceBorder(look = look, useDefaultBorder = true, border = null)
) {
    null
} else {
    look.borderStroke(
        color = borderColor,
        width = look.emphasisBorderWidth(),
    )
}

private const val VOICE_CONTROLS_ACTION_ACCEPT_INCOMING = "accept_incoming_call"
private const val VOICE_CONTROLS_ACTION_SWITCH_SPATIAL = "switch_to_spatial"
private const val VOICE_CONTROLS_ACTION_SWITCH_ACTIVE_CALL = "switch_to_active_call"
private const val VOICE_CONTROLS_ACTION_REJOIN_MIC = "rejoin_with_microphone"

@Composable
private fun VoiceChannelSwitcherSection(
    state: VoiceSessionState,
    isConnected: Boolean,
    isSpatialChannel: Boolean,
    activeCallLabel: String?,
    activeMultiagentCall: app.linkpoint.core.voice.ActiveVoiceCall?,
    busy: Boolean,
    onSwitchToSpatial: () -> Unit,
    onSwitchToActiveCall: () -> Unit,
    onLeaveVoice: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING || activeMultiagentCall != null) {
        val selectedVoiceChannel: String? = when {
            state == VoiceSessionState.CONNECTED && isSpatialChannel -> "spatial"
            state == VoiceSessionState.CONNECTED && !isSpatialChannel -> "call"
            else -> null
        }
        val channelOptions = buildList {
            add(
                ThemedSegmentedOption<String?>(
                    value = "spatial",
                    label = stringResource(R.string.social_voice_channel_nearby_spatial),
                    icon = LinkpointIcons.Comms.VoiceSpeaking,
                    enabled = isConnected && !busy,
                    testTag = "voice_channel_spatial_chip",
                ),
            )
            if (activeMultiagentCall != null) {
                add(
                    ThemedSegmentedOption<String?>(
                        value = "call",
                        label = activeCallLabel?.takeIf { !isSpatialChannel } ?: activeMultiagentCall.label,
                        icon = LinkpointIcons.Comms.VoiceCall,
                        enabled = isConnected && !busy,
                        testTag = "voice_channel_call_chip",
                    ),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.listSpacing),
        ) {
            ThemedSegmentedSelector(
                options = channelOptions,
                selectedValue = selectedVoiceChannel,
                onSelect = { channel ->
                    when (channel) {
                        "spatial" -> onSwitchToSpatial()
                        "call" -> onSwitchToActiveCall()
                    }
                },
                compact = true,
                modifier = Modifier.weight(1f),
            )
            if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING) {
                ThemedChip(
                    label = stringResource(R.string.social_voice_action_leave),
                    icon = LinkpointIcons.System.Logout,
                    accent = cs.error,
                    enabled = !busy,
                    onClick = onLeaveVoice,
                    modifier = Modifier.testTag("voice_leave_button"),
                )
            }
        }
    } else {
        ThemedChip(
            label = stringResource(R.string.social_voice_action_join_spatial),
            labelMaxLines = 2,
            icon = LinkpointIcons.Comms.VoiceSpeaking,
            active = true,
            enabled = isConnected && !busy,
            onClick = onSwitchToSpatial,
            modifier = Modifier.fillMaxWidth().testTag("voice_join_button"),
        )
    }
}

@Composable
internal fun VoiceSpatialModerationSection(
    busy: Boolean,
    feedback: AsyncActionFeedback,
    onMuteAll: () -> Unit,
    onUnmuteAll: () -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(R.string.social_voice_moderation_title))
    Row(
        modifier = Modifier.fillMaxWidth().testTag("voice_spatial_moderation_bar"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedChip(
            label = stringResource(R.string.social_voice_moderation_mute_all),
            icon = LinkpointIcons.Media.VoiceMicOff,
            accent = cs.error,
            enabled = !busy,
            onClick = onMuteAll,
            modifier = Modifier
                .weight(1f)
                .testTag("voice_moderate_mute_all"),
        )
        ThemedChip(
            label = stringResource(R.string.social_voice_moderation_unmute_all),
            icon = LinkpointIcons.Media.VoiceMic,
            enabled = !busy,
            onClick = onUnmuteAll,
            modifier = Modifier
                .weight(1f)
                .testTag("voice_moderate_unmute_all"),
        )
    }
    LinkpointInlineStatusBanner(
        feedback = feedback,
        onDismiss = onDismissFeedback,
        testTag = "voice_moderation_feedback_banner",
    )
}

@Composable
private fun VoiceIncomingCallSection(
    host: ViewerHost,
    scope: CoroutineScope,
    incomingCall: IncomingVoiceCall?,
    isRinging: Boolean,
    callActionState: VoiceActionGroupState,
    onAcceptWithMicPermission: () -> Unit,
) {
    val ctx = LocalContext.current
    val busyCallingLabel = stringResource(R.string.voice_action_busy_calling)
    val declineCallFailedMsg = stringResource(R.string.voice_call_decline_failed)
    if (incomingCall != null) {
        IncomingVoiceCallBanner(
            call = incomingCall,
            onAccept = {
                host.silenceIncomingCallRingtone()
                onAcceptWithMicPermission()
            },
            onDecline = {
                host.silenceIncomingCallRingtone()
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CALL_SIGNALING,
                    runningLabel = busyCallingLabel,
                    scopeKey = "incoming",
                    formatFailure = { formatVoiceFailure(ctx, it, declineCallFailedMsg, isCallAction = true) },
                ) {
                    host.session.declineVoiceCallResult(incomingCall)
                }
            },
            isRinging = isRinging,
            onSilence = { host.silenceIncomingCallRingtone() },
            busy = callActionState.isBusy,
        )
    }
    LinkpointInlineStatusBanner(
        feedback = callActionState.feedbackForScope("incoming"),
        onDismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "incoming") },
        testTag = "voice_incoming_call_feedback_banner",
    )
}

@Composable
private fun VoiceSheetReconnectingHeader(
    isConnected: Boolean,
) {
    if (!isConnected) {
        SimulatorReconnectingBanner(testTag = "voice_reconnecting_banner")
    }
}

/**
 * Full WebRTC Voice Controls & Participant Mixer sheet styled with [ThemedToolPanel].
 * Can be shown as an overlay in `WorldScreen` or embedded inside `SoundScreen`.
 */
@Composable
fun VoiceControlsSheet(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
    embeddedInFloater: Boolean = false,
    includePanelChrome: Boolean = true,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = host.session.voice
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val voiceFailedFallback = stringResource(R.string.social_voice_status_failed)
    val busySwitchingLabel = stringResource(R.string.voice_action_busy_switching)
    val busyModeratingLabel = stringResource(R.string.voice_action_busy_moderating)
    val speakerModFailedMsg = stringResource(R.string.voice_moderation_speaker_failed)
    val muteAllFailedMsg = speakerModFailedMsg
    val unmuteAllFailedMsg = speakerModFailedMsg
    val callActionState by host.voiceActionCoordinator.callState.collectAsStateWithLifecycle()
    val channelActionState by host.voiceActionCoordinator.channelState.collectAsStateWithLifecycle()
    val moderationActionState by host.voiceActionCoordinator.moderationState.collectAsStateWithLifecycle()
    val state by voice.state.collectAsStateWithLifecycle()
    val availability by voice.availability.collectAsStateWithLifecycle()
    val failure by voice.failure.collectAsStateWithLifecycle()
    val participantCountFlow = remember(voice) {
        voice.participants.map { it.size }.distinctUntilChanged()
    }
    val participantCount by participantCountFlow.collectAsStateWithLifecycle(
        initialValue = 0,
    )
    val isSpatialChannel by voice.isSpatialChannel.collectAsStateWithLifecycle()
    val processing by host.session.voiceProcessingSettings.collectAsStateWithLifecycle()
    val micMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
    val audioFocusSuspended by voice.audioFocusSuspended.collectAsStateWithLifecycle()
    val listenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val moderatorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
    val pttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val pttToggleMode by voice.pttToggleMode.collectAsStateWithLifecycle()
    val pttActive by voice.pttActive.collectAsStateWithLifecycle()
    val hardwarePttBinding by host.voiceHardwarePttBinding.collectAsStateWithLifecycle()
    val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
    val activeMultiagentCall by host.session.activeMultiagentCall.collectAsStateWithLifecycle()
    val incomingCall by host.session.incomingVoiceCall.collectAsStateWithLifecycle()
    val isIncomingCallRinging by host.isIncomingCallRinging.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val captionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    val audioRouting by host.voiceAudioRoutingState.collectAsStateWithLifecycle()
    val headTrackingStatus by host.headTrackingStatus.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(host) {
        host.refreshVoiceAudioRoutes()
    }

    var moderatorSelfMutedNotice by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(voice) {
        voice.events.collect { event ->
            if (event is VoiceEvent.SelfModeratorMuted) {
                moderatorSelfMutedNotice = event.muted
            }
        }
    }

    val canModerateSpatial = remember(availability, isSpatialChannel, state, parcel, region, groups) {
        isSpatialChannel && host.session.isSpatialVoiceModerator()
    }

    val busyCallingLabel = stringResource(R.string.voice_action_busy_calling)
    val acceptCallFailedMsg = stringResource(R.string.voice_call_accept_failed)

    fun performVoiceControlsAction(actionKey: String) {
        when (actionKey) {
            VOICE_CONTROLS_ACTION_ACCEPT_INCOMING -> {
                val pendingCall = incomingCall ?: return
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CALL_SIGNALING,
                    runningLabel = busyCallingLabel,
                    scopeKey = "incoming",
                    formatFailure = { formatVoiceFailure(ctx, it, acceptCallFailedMsg, isCallAction = true) },
                ) {
                    host.session.acceptVoiceCallResult(pendingCall)
                }
            }

            VOICE_CONTROLS_ACTION_SWITCH_SPATIAL -> {
                if (!host.session.isConnected()) return
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                    runningLabel = busySwitchingLabel,
                    formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
                ) {
                    host.session.switchToSpatialVoiceResult()
                }
            }

            VOICE_CONTROLS_ACTION_SWITCH_ACTIVE_CALL -> {
                if (!host.session.isConnected()) return
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                    runningLabel = busySwitchingLabel,
                    formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback, isCallAction = true) },
                ) {
                    host.session.switchToActiveCallResult()
                }
            }
        }
    }

    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
        onGranted = { actionKey ->
            if (actionKey == VOICE_CONTROLS_ACTION_REJOIN_MIC) {
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                    runningLabel = busySwitchingLabel,
                    formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
                ) {
                    voice.rejoinActiveWithMicrophoneResult()
                }
            } else {
                if (!pttEnabled) {
                    voice.setMicrophoneMuted(false)
                }
                performVoiceControlsAction(actionKey)
            }
        },
        onDenied = { actionKey ->
            voice.setMicrophoneMuted(true)
            if (actionKey != VOICE_CONTROLS_ACTION_REJOIN_MIC) {
                performVoiceControlsAction(actionKey)
            }
        },
    )

    fun runWithMicPermission(actionKey: String) {
        if (micPermRequester.hasPermission()) {
            performVoiceControlsAction(actionKey)
        } else {
            micPermRequester.request(actionKey)
        }
    }

    val audioPausedSuffix = stringResource(R.string.social_voice_status_suffix_audio_paused)
    val listenOnlySuffix = stringResource(R.string.social_voice_status_suffix_listen_only)
    val modMutedSuffix = stringResource(R.string.social_voice_status_suffix_mod_muted)
    val statusSubtitle = when (state) {
        VoiceSessionState.CONNECTED -> buildString {
            append(
                when {
                    !isSpatialChannel && activeMultiagentCall?.isGroupCall == true ->
                        pluralStringResource(R.plurals.social_voice_status_group_connected, participantCount, participantCount)

                    !isSpatialChannel ->
                        pluralStringResource(R.plurals.social_voice_status_call_connected, participantCount, participantCount)

                    else ->
                        pluralStringResource(R.plurals.social_voice_status_spatial_connected, participantCount, participantCount)
                },
            )
            if (audioFocusSuspended) append(audioPausedSuffix)
            if (listenOnly) append(listenOnlySuffix)
            if (moderatorMuted) append(modMutedSuffix)
        }

        VoiceSessionState.CONNECTING -> stringResource(R.string.social_voice_status_connecting)

        VoiceSessionState.FAILED -> failure ?: stringResource(R.string.social_voice_status_failed)

        else -> when (val av = availability) {
            is VoiceAvailability.WebRtc -> stringResource(R.string.social_voice_status_ready_webrtc)
            is VoiceAvailability.Unavailable -> stringResource(R.string.social_voice_status_unavailable, av.reason)
            VoiceAvailability.Unknown -> stringResource(R.string.social_voice_status_ready_spatial)
        }
    }

    val panelBody: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        VoiceSheetReconnectingHeader(isConnected)

        if (!failure.isNullOrBlank()) {
            // Mirror c1194 (Apple s2136 parity): voice failure -> ThemedInline
            // ERROR/assertive, bodySmall + voice_failure_message tag kept.
            ThemedInlineStatusBanner(
                message = failure.orEmpty(),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("voice_failure_message"),
            )
        }

        VoiceIncomingCallSection(
            host = host,
            scope = scope,
            incomingCall = incomingCall,
            isRinging = isIncomingCallRinging,
            callActionState = callActionState,
            onAcceptWithMicPermission = { runWithMicPermission(VOICE_CONTROLS_ACTION_ACCEPT_INCOMING) },
        )

        // Channel Switcher Row (Nearby Spatial / Active Multiagent Call / Leave)
        VoiceChannelSwitcherSection(
            state = state,
            isConnected = isConnected,
            isSpatialChannel = isSpatialChannel,
            activeCallLabel = activeCallLabel,
            activeMultiagentCall = activeMultiagentCall,
            busy = channelActionState.isBusy,
            onSwitchToSpatial = {
                if (!host.session.isConnected()) return@VoiceChannelSwitcherSection
                runWithMicPermission(VOICE_CONTROLS_ACTION_SWITCH_SPATIAL)
            },
            onSwitchToActiveCall = {
                if (!host.session.isConnected()) return@VoiceChannelSwitcherSection
                runWithMicPermission(VOICE_CONTROLS_ACTION_SWITCH_ACTIVE_CALL)
            },
            onLeaveVoice = {
                val _ = host.voiceActionCoordinator.tryLaunch(
                    scope = scope,
                    group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                    runningLabel = busySwitchingLabel,
                    formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
                ) {
                    host.session.leaveVoiceResult()
                }
            },
        )
        LinkpointInlineStatusBanner(
            feedback = channelActionState.feedback,
            onDismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN) },
            testTag = "voice_channel_feedback_banner",
        )

        // Suspended Audio Focus Banner & One-Tap Resume Control
        if (state == VoiceSessionState.CONNECTED && audioFocusSuspended) {
            VoiceAudioFocusSuspendedBanner(
                onResumeAudio = {
                    val _ = voice.resumeAudioFocus()
                },
            )
        }

        // Primary Talk / PTT Bar (when connected or connecting)
        if (state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CONNECTING) {
            if (pttEnabled && !pttToggleMode) {
                val holdLabel = if (pttActive) {
                    stringResource(R.string.social_voice_ptt_transmitting)
                } else {
                    stringResource(R.string.social_voice_ptt_hold_to_talk)
                }
                val holdStateDesc = stringResource(
                    if (pttActive) {
                        R.string.social_voice_ptt_state_transmitting
                    } else {
                        R.string.social_voice_ptt_state_idle
                    },
                )
                val look = LocalLinkpointLook.current
                ThemedHoldActionButton(
                    active = pttActive,
                    onHoldStart = { voice.setUserPttState(true) },
                    onHoldEnd = { voice.setUserPttState(false) },
                    onAccessibleActivate = { voice.toggleUserPttState() },
                    contentDescription = holdLabel,
                    stateDescription = holdStateDesc,
                    shape = look.chipShape,
                    containerColor = if (pttActive) cs.primary else cs.primaryContainer,
                    contentColor = if (pttActive) cs.onPrimary else cs.onPrimaryContainer,
                    border = resolveVoicePttHoldButtonBorder(
                        look = look,
                        borderColor = cs.themedBorderTint(cs.onPrimary, alpha = 0.35f),
                        pttActive = pttActive,
                    ),
                    pointerInputKey = voice,
                    modifier = Modifier.fillMaxWidth().testTag("voice_ptt_hold_button"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (pttActive) LinkpointIcons.Media.VoiceMic else LinkpointIcons.Media.VoiceMicOff,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(
                            text = holdLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else if (pttEnabled) {
                val toggleLabel = if (pttActive) {
                    stringResource(R.string.social_voice_ptt_tap_to_mute)
                } else {
                    stringResource(R.string.social_voice_ptt_tap_to_talk)
                }
                ThemedButton(
                    onClick = { voice.toggleUserPttState() },
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pttActive) cs.primary else cs.primaryContainer,
                        contentColor = if (pttActive) cs.onPrimary else cs.onPrimaryContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_ptt_toggle_button"),
                ) {
                    Icon(
                        imageVector = if (pttActive) LinkpointIcons.Media.VoiceMic else LinkpointIcons.Media.VoiceMicOff,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(toggleLabel)
                }
            } else {
                ThemedButton(
                    onClick = {
                        when {
                            listenOnly -> {
                                micPermRequester.request(VOICE_CONTROLS_ACTION_REJOIN_MIC)
                            }

                            moderatorMuted -> Unit

                            else -> voice.setMicrophoneMuted(!micMuted)
                        }
                    },
                    enabled = !listenOnly || !channelActionState.isBusy,
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (micMuted || listenOnly || moderatorMuted) cs.surfaceContainerHighest else cs.primaryContainer,
                        contentColor = if (micMuted || listenOnly || moderatorMuted) cs.onSurface else cs.onPrimaryContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_toggle_mic_button"),
                ) {
                    Icon(
                        imageVector = if (micMuted || listenOnly || moderatorMuted) LinkpointIcons.Media.VoiceMicOff else LinkpointIcons.Media.VoiceMic,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        when {
                            listenOnly -> stringResource(R.string.social_voice_action_enable_mic)
                            moderatorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
                            micMuted -> stringResource(R.string.social_voice_action_unmute_mic)
                            else -> stringResource(R.string.social_voice_action_mute_mic)
                        },
                    )
                }
            }
        }

        // Audio Output Route Picker & Shared Head-Tracking Status Card
        VoiceAudioOutputAndHeadTrackingSection(
            routingState = audioRouting,
            headTrackingStatus = headTrackingStatus,
            headTrackedSpatialAudioEnabled = audioSettings.headTrackedSpatialAudio,
            onSelectRoute = { deviceType, endpointId ->
                val _ = host.selectVoiceAudioRoute(deviceType, endpointId)
            },
            onRecenterHeadTracking = { host.recenterHeadTracking() },
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // Push-to-Talk switch & Hold/Toggle mode selector
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(R.string.social_voice_ptt_label),
                checked = pttEnabled,
                onCheckedChange = { host.setVoicePttEnabled(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_ptt_switch"),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = !pttToggleMode,
                    onClick = { host.setVoicePttToggleMode(false) },
                    label = { Text(stringResource(R.string.social_voice_ptt_mode_hold)) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_ptt_mode_hold_chip"),
                )
                ThemedChip(
                    selected = pttToggleMode,
                    onClick = { host.setVoicePttToggleMode(true) },
                    label = { Text(stringResource(R.string.social_voice_ptt_mode_toggle)) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_ptt_mode_toggle_chip"),
                )
            }
        }

        // Hardware PTT key binding selector (Off / Volume Down / Volume Up / Headset Button)
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            Text(
                text = stringResource(R.string.social_voice_hardware_ptt_title),
                style = MaterialTheme.typography.labelMedium,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                for ((binding, labelRes, tag) in listOf(
                    Triple(
                        app.linkpoint.viewer.voice.HardwarePttBinding.OFF,
                        R.string.social_voice_hardware_ptt_off,
                        "voice_hardware_ptt_off_chip",
                    ),
                    Triple(
                        app.linkpoint.viewer.voice.HardwarePttBinding.VOLUME_DOWN,
                        R.string.social_voice_hardware_ptt_volume_down,
                        "voice_hardware_ptt_volume_down_chip",
                    ),
                    Triple(
                        app.linkpoint.viewer.voice.HardwarePttBinding.VOLUME_UP,
                        R.string.social_voice_hardware_ptt_volume_up,
                        "voice_hardware_ptt_volume_up_chip",
                    ),
                    Triple(
                        app.linkpoint.viewer.voice.HardwarePttBinding.HEADSET_HOOK,
                        R.string.social_voice_hardware_ptt_headset_hook,
                        "voice_hardware_ptt_headset_hook_chip",
                    ),
                )) {
                    ThemedChip(
                        selected = hardwarePttBinding == binding,
                        onClick = { host.setVoiceHardwarePttBinding(binding) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag(tag),
                    )
                }
            }
            // Mirror c1198: hardware-PTT hint -> ThemedInline NEUTRAL
            // polite, incumbent bodySmall kept, no bottom action.
            ThemedInlineStatusBanner(
                message = stringResource(R.string.social_voice_hardware_ptt_hint),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
            )
        }

        // Opt-in on-device live captions (API 33+ with on-device SpeechRecognizer; hidden when unsupported)
        VoiceLiveCaptionsMixerHostSection(
            host = host,
            captionState = captionState,
        )

        val selfModNotice = moderatorSelfMutedNotice
        if (selfModNotice != null) {
            // Mirror c1193 (Apple s2135 parity): ThemedInline WARNING/assertive
            // when muted, NEUTRAL/polite when unmuted; tag kept, no Dismiss sibling.
            ThemedInlineStatusBanner(
                message = if (selfModNotice) {
                    stringResource(R.string.social_voice_moderator_muted_self)
                } else {
                    stringResource(R.string.social_voice_moderator_unmuted_self)
                },
                tone = if (selfModNotice) StatusBadgeTone.WARNING else StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = if (selfModNotice) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                modifier = Modifier.testTag("voice_moderator_self_notice"),
            )
        }
        if (state == VoiceSessionState.CONNECTING || state == VoiceSessionState.CONNECTED || state == VoiceSessionState.CLOSING) {
            // Mirror c1197: voice status subtitle -> ThemedInline NEUTRAL
            // polite, incumbent labelSmall kept, no bottom action.
            ThemedInlineStatusBanner(
                message = statusSubtitle,
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
            )
        }

        // Spatial-only Moderation controls (strictly hidden during multiagent calls and for non-moderators)
        if (canModerateSpatial && isSpatialChannel) {
            VoiceSpatialModerationSection(
                busy = moderationActionState.isBusy,
                feedback = moderationActionState.feedback,
                onMuteAll = {
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.MODERATION,
                        runningLabel = busyModeratingLabel,
                        formatFailure = { formatVoiceFailure(ctx, it, muteAllFailedMsg) },
                    ) {
                        voice.moderateMuteAllResult()
                    }
                },
                onUnmuteAll = {
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.MODERATION,
                        runningLabel = busyModeratingLabel,
                        formatFailure = { formatVoiceFailure(ctx, it, unmuteAllFailedMsg) },
                    ) {
                        voice.moderateUnmuteAllResult()
                    }
                },
                onDismissFeedback = {
                    host.voiceActionCoordinator.dismiss(VoiceActionGroup.MODERATION)
                },
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        VoiceParticipantMixerSection(
            host = host,
            state = state,
            isConnected = isConnected,
            canModerateSpatial = canModerateSpatial,
            isSpatialChannel = isSpatialChannel,
            moderationBusy = moderationActionState.isBusy,
            scope = scope,
            busyModeratingLabel = busyModeratingLabel,
            speakerModFailedMsg = speakerModFailedMsg,
            onClose = onClose,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        VoiceMicrophoneInputCard(host = host)

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSectionTitle(stringResource(R.string.social_voice_audio_processing_title))

        ThemedSwitchRow(
            title = stringResource(R.string.social_voice_aec_title),
            checked = processing.echoCancellation,
            onCheckedChange = { host.updateVoiceProcessingSettings(processing.copy(echoCancellation = it)) },
            modifier = Modifier.testTag("voice_aec_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.social_voice_agc_title),
            checked = processing.automaticGainControl,
            onCheckedChange = { host.updateVoiceProcessingSettings(processing.copy(automaticGainControl = it)) },
            modifier = Modifier.testTag("voice_agc_toggle"),
        )
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            Text(stringResource(R.string.social_voice_noise_suppression), style = MaterialTheme.typography.labelMedium)
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                for ((lvl, lblRes) in listOf(
                    VoiceProcessingSettings.NS_NONE to R.string.social_voice_ns_off,
                    VoiceProcessingSettings.NS_LOW to R.string.social_voice_ns_low,
                    VoiceProcessingSettings.NS_MODERATE to R.string.social_voice_ns_med,
                    VoiceProcessingSettings.NS_HIGH to R.string.social_voice_ns_high,
                    VoiceProcessingSettings.NS_VERY_HIGH to R.string.social_voice_ns_max,
                )) {
                    ThemedChip(
                        selected = processing.noiseSuppressionLevel == lvl,
                        onClick = { host.updateVoiceProcessingSettings(processing.copy(noiseSuppressionLevel = lvl)) },
                        label = { Text(stringResource(lblRes)) },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    )
                }
            }
        }
    }

    if (includePanelChrome) {
        ThemedToolPanel(
            title = stringResource(R.string.social_voice_title),
            subtitle = statusSubtitle,
            accentColor = if (state == VoiceSessionState.CONNECTED) cs.primary else cs.secondary,
            onClose = onClose,
            scrollableBody = true,
            embeddedInSheet = embeddedInSheet,
            embeddedInFloater = embeddedInFloater,
            modifier = modifier.testTag("voice_controls_sheet"),
            content = panelBody,
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag("voice_controls_sheet"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            content = panelBody,
        )
    }
}

@Composable
private fun VoiceParticipantMixerSection(
    host: ViewerHost,
    state: VoiceSessionState,
    isConnected: Boolean,
    canModerateSpatial: Boolean,
    isSpatialChannel: Boolean,
    moderationBusy: Boolean,
    scope: CoroutineScope,
    busyModeratingLabel: String,
    speakerModFailedMsg: String,
    onClose: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val voice = host.session.voice
    val participants by voice.participants.collectAsStateWithLifecycle()
    val peerVolumes by voice.peerVolumes.collectAsStateWithLifecycle()
    val muteList by host.session.muteList.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    val voiceBlockedIds = remember(muteList) {
        muteList
            .asSequence()
            .filter { it.id != MuteListCodec.NULL_UUID && it.blocksProperty(MuteFlags.VOICE_CHAT) }
            .map { it.id }
            .toSet()
    }
    val sortedParticipants = remember(participants) {
        participants.values.sortedByDescending { it.speaking }
    }

    ThemedSectionTitle(stringResource(R.string.social_voice_active_speakers_header, participants.size))

    if (sortedParticipants.isEmpty()) {
        // Mirror c1196: empty-speakers notice -> ThemedInline NEUTRAL
        // polite, incumbent bodySmall kept, no bottom action.
        ThemedInlineStatusBanner(
            message = if (state == VoiceSessionState.CONNECTED) {
                stringResource(R.string.social_voice_no_speakers_connected)
            } else {
                stringResource(R.string.social_voice_no_speakers_idle)
            },
            tone = StatusBadgeTone.NEUTRAL,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
        )
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val hideNames = LocalDisplayPrivacyPolicy.current.hideNames
            val anonymousResidentLabel = stringResource(UiComponentsR.string.system_dialog_anonymous_resident)
            sortedParticipants.forEach { p ->
                key(p.agentId) {
                    val savedVolume = remember(p.agentId, p.gain, peerVolumes) {
                        voice.peerVolumeFor(p)
                    }
                    val isSelf = p.agentId == host.session.selfId
                    val rawName = host.session.knownName(p.agentId)
                    val effectiveRawName = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: p.agentId.toString().take(8)
                    val isFriend = p.agentId in friendIds
                    val isBlocked = p.agentId in voiceBlockedIds
                    val canBlock = !isSelf && !MuteListCodec.isLinden(rawName.orEmpty())
                    val showModeratorAction = canModerateSpatial && isSpatialChannel && !isSelf
                    ParticipantMixerRow(
                        participant = p,
                        displayName = resolveVoiceParticipantDisplayName(
                            agentId = p.agentId,
                            rawName = rawName,
                            selfId = host.session.selfId,
                            hideNames = hideNames,
                            anonymousResidentLabel = anonymousResidentLabel,
                        ),
                        volume = savedVolume,
                        onVolumeChange = { vol -> voice.setPeerVolume(p.agentId, vol) },
                        onToggleMute = { muted -> voice.setPeerMuted(p.agentId, muted) },
                        canModerate = showModeratorAction,
                        moderationBusy = moderationBusy,
                        hideNames = hideNames,
                        isSelf = isSelf,
                        isFriend = isFriend,
                        isBlocked = isBlocked,
                        canBlock = canBlock,
                        isConnected = isConnected,
                        onOpenProfile = {
                            host.openProfile(p.agentId, effectiveRawName)
                            onClose?.invoke()
                        },
                        onSendIm = if (!isSelf) {
                            {
                                host.imTarget.value = p.agentId to effectiveRawName
                                onClose?.invoke()
                            }
                        } else {
                            null
                        },
                        onAddFriend = if (!isSelf && !isFriend) {
                            {
                                if (host.session.isConnected()) {
                                    host.session.sendFriendRequest(p.agentId)
                                }
                            }
                        } else {
                            null
                        },
                        onToggleBlock = if (canBlock) {
                            { shouldBlock ->
                                if (host.session.isConnected()) {
                                    if (shouldBlock) {
                                        host.session.muteEntity(p.agentId, rawName.orEmpty(), isObject = false)
                                    } else {
                                        host.session.unmuteEntity(p.agentId, rawName.orEmpty())
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        onModeratorToggleMute = if (showModeratorAction) {
                            { shouldMute ->
                                val _ = host.voiceActionCoordinator.tryLaunch(
                                    scope = scope,
                                    group = VoiceActionGroup.MODERATION,
                                    runningLabel = busyModeratingLabel,
                                    formatFailure = { formatVoiceFailure(ctx, it, speakerModFailedMsg) },
                                ) {
                                    if (shouldMute) {
                                        voice.moderateMuteResult(p.agentId)
                                    } else {
                                        voice.moderateUnmuteResult(p.agentId)
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
