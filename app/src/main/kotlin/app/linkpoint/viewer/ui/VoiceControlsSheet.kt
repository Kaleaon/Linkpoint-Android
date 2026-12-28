package app.linkpoint.viewer.ui

import android.media.AudioDeviceInfo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceAvailability
import app.linkpoint.core.voice.VoiceEvent
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.voice.VoiceAudioRoute
import app.linkpoint.viewer.voice.VoiceAudioRouteKind
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import kotlinx.coroutines.CoroutineScope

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
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedChip(
                label = stringResource(R.string.social_voice_channel_nearby_spatial),
                icon = LinkpointIcons.Comms.VoiceSpeaking,
                selected = state == VoiceSessionState.CONNECTED && isSpatialChannel,
                enabled = isConnected && !busy,
                role = Role.Tab,
                onClick = onSwitchToSpatial,
                modifier = Modifier.testTag("voice_channel_spatial_chip"),
            )
            if (activeMultiagentCall != null) {
                ThemedChip(
                    label = activeCallLabel?.takeIf { !isSpatialChannel } ?: activeMultiagentCall.label,
                    icon = LinkpointIcons.Comms.VoiceCall,
                    selected = state == VoiceSessionState.CONNECTED && !isSpatialChannel,
                    enabled = isConnected && !busy,
                    role = Role.Tab,
                    onClick = onSwitchToActiveCall,
                    modifier = Modifier.testTag("voice_channel_call_chip"),
                )
            }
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
    runWithMicPermission: (onReady: () -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    val busyCallingLabel = stringResource(R.string.voice_action_busy_calling)
    val acceptCallFailedMsg = stringResource(R.string.voice_call_accept_failed)
    val declineCallFailedMsg = stringResource(R.string.voice_call_decline_failed)
    if (incomingCall != null) {
        IncomingVoiceCallBanner(
            call = incomingCall,
            onAccept = {
                host.silenceIncomingCallRingtone()
                runWithMicPermission {
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.CALL_SIGNALING,
                        runningLabel = busyCallingLabel,
                        scopeKey = "incoming",
                        formatFailure = { formatVoiceFailure(ctx, it, acceptCallFailedMsg, isCallAction = true) },
                    ) {
                        host.session.acceptVoiceCallResult(incomingCall)
                    }
                }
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
private fun VoiceSheetReconnectingAndMuteHeader(
    isConnected: Boolean,
    masterMuted: Boolean,
    host: ViewerHost,
) {
    if (!isConnected) {
        SimulatorReconnectingBanner(testTag = "voice_reconnecting_banner")
    }
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_audio_master_mute),
        checked = masterMuted,
        onCheckedChange = { muted -> host.setAudio { it.copy(masterMuted = muted) } },
        invertAudioCue = true,
        modifier = Modifier.testTag("voice_master_audio_mute"),
    )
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
    val participants by voice.participants.collectAsStateWithLifecycle()
    val peerVolumes by voice.peerVolumes.collectAsStateWithLifecycle()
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

    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
    )

    fun runWithMicPermission(action: () -> Unit) {
        if (micPermRequester.hasPermission()) {
            action()
        } else {
            micPermRequester.request(
                onGranted = {
                    if (!pttEnabled) {
                        voice.setMicrophoneMuted(false)
                    }
                    action()
                },
                onDenied = {
                    voice.setMicrophoneMuted(true)
                    action()
                },
            )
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
                        pluralStringResource(R.plurals.social_voice_status_group_connected, participants.size, participants.size)

                    !isSpatialChannel ->
                        pluralStringResource(R.plurals.social_voice_status_call_connected, participants.size, participants.size)

                    else ->
                        pluralStringResource(R.plurals.social_voice_status_spatial_connected, participants.size, participants.size)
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

    ThemedToolPanel(
        title = stringResource(R.string.social_voice_title),
        subtitle = statusSubtitle,
        accentColor = if (state == VoiceSessionState.CONNECTED) cs.primary else cs.secondary,
        onClose = onClose,
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("voice_controls_sheet"),
    ) {
        VoiceSheetReconnectingAndMuteHeader(isConnected, audioSettings.masterMuted, host)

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
            runWithMicPermission = ::runWithMicPermission,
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
                runWithMicPermission {
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                        runningLabel = busySwitchingLabel,
                        formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
                    ) {
                        host.session.switchToSpatialVoiceResult()
                    }
                }
            },
            onSwitchToActiveCall = {
                if (!host.session.isConnected()) return@VoiceChannelSwitcherSection
                runWithMicPermission {
                    val _ = host.voiceActionCoordinator.tryLaunch(
                        scope = scope,
                        group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                        runningLabel = busySwitchingLabel,
                        formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback, isCallAction = true) },
                    ) {
                        host.session.switchToActiveCallResult()
                    }
                }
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
                    border = if (pttActive) {
                        look.borderStroke(
                            color = cs.onPrimary.copy(alpha = 0.35f),
                            width = look.emphasisBorderWidth(),
                        )
                    } else {
                        null
                    },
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
                                micPermRequester.request(
                                    onGranted = {
                                        val _ = host.voiceActionCoordinator.tryLaunch(
                                            scope = scope,
                                            group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                                            runningLabel = busySwitchingLabel,
                                            formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
                                        ) {
                                            voice.rejoinActiveWithMicrophoneResult()
                                        }
                                    },
                                    onDenied = {
                                        voice.setMicrophoneMuted(true)
                                    },
                                )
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
            onSelectRoute = { deviceType ->
                val _ = host.selectVoiceAudioRoute(deviceType)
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
        ThemedSectionTitle(stringResource(R.string.social_voice_active_speakers_header, participants.size))

        if (participants.isEmpty()) {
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
                participants.values.sortedByDescending { it.speaking }.forEach { p ->
                    key(p.agentId) {
                        val savedVolume = remember(p.agentId, p.gain, peerVolumes) {
                            voice.peerVolumeFor(p)
                        }
                        val showModeratorAction = canModerateSpatial && isSpatialChannel && p.agentId != host.session.selfId
                        ParticipantMixerRow(
                            participant = p,
                            displayName = host.session.knownName(p.agentId) ?: p.agentId.toString().take(8),
                            volume = savedVolume,
                            onVolumeChange = { vol -> voice.setPeerVolume(p.agentId, vol) },
                            onToggleMute = { muted -> voice.setPeerMuted(p.agentId, muted) },
                            canModerate = showModeratorAction,
                            moderationBusy = moderationActionState.isBusy,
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
}

@Composable
private fun ParticipantMixerRow(
    participant: VoiceParticipant,
    displayName: String,
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    canModerate: Boolean = false,
    moderationBusy: Boolean = false,
    onModeratorToggleMute: ((Boolean) -> Unit)? = null,
) {
    var muted by remember(participant.agentId, participant.muted) { mutableStateOf(participant.muted) }
    val cs = MaterialTheme.colorScheme
    val initials = remember(displayName) {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "?"
        }
    }
    val levelDesc = stringResource(R.string.social_voice_speaker_audio_level_cd, displayName)
    val muteDesc = if (muted) {
        stringResource(R.string.social_voice_speaker_unmute_cd, displayName)
    } else {
        stringResource(R.string.social_voice_speaker_mute_cd, displayName)
    }
    val volumeLabel = stringResource(R.string.social_voice_speaker_volume_label, displayName)

    val participantState = when {
        muted -> stringResource(R.string.social_voice_badge_muted)
        participant.speaking -> stringResource(R.string.social_voice_badge_speaking)
        else -> stringResource(R.string.social_voice_badge_silent)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        shape = MaterialTheme.shapes.small,
        borderColor = if (participant.speaking) cs.primary else cs.outlineVariant,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val initialsBadgeShape = LocalLinkpointLook.current.badgeShape
                ThemedInitialsBadge(
                    text = initials,
                    baseSize = 36.dp,
                    containerColor = if (participant.speaking) {
                        cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                    } else {
                        cs.surfaceContainerHigh
                    },
                    contentColor = if (participant.speaking) cs.primary else cs.onSurfaceVariant,
                    shape = initialsBadgeShape,
                    textStyle = MaterialTheme.typography.labelMedium,
                    border = LocalLinkpointLook.current.borderStroke(
                        color = if (participant.speaking) cs.primary else cs.outlineVariant,
                        width = if (participant.speaking) 2.dp else 1.dp,
                    ),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(
                            mergeDescendants = true,
                            properties = AccessibleControlsDefaults.buildStatusSemantics(
                                label = displayName,
                                state = participantState,
                            ),
                        ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (participant.speaking) FontWeight.Medium else FontWeight.Normal,
                            color = when {
                                participant.speaking -> cs.primary
                                muted -> cs.onSurfaceVariant
                                else -> cs.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (participant.speaking) {
                            val speakingLabel = stringResource(R.string.social_voice_badge_speaking)
                            ThemedStatusBadge(
                                label = speakingLabel,
                                icon = LinkpointIcons.Media.AudioEqualizer,
                                tone = StatusBadgeTone.PRIMARY,
                                stateDescriptionText = speakingLabel,
                            )
                        } else if (muted) {
                            val mutedLabel = stringResource(R.string.social_voice_badge_muted)
                            ThemedStatusBadge(
                                label = mutedLabel,
                                icon = LinkpointIcons.Media.VolumeMuted,
                                tone = StatusBadgeTone.ERROR,
                                stateDescriptionText = mutedLabel,
                            )
                        }
                    }
                    ThemedLinearTrack(
                        progress = participant.level.coerceIn(0f, 1f),
                        fillColor = if (participant.speaking) cs.primary else cs.outlineVariant,
                        height = 6.dp,
                        contentDescription = levelDesc,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ThemedEntityIconButton(
                    icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                    actionLabel = muteDesc,
                    entityName = displayName,
                    onClick = {
                        muted = !muted
                        onToggleMute(muted)
                    },
                    tint = if (muted) cs.error else cs.onSurface,
                )
                if (canModerate && onModeratorToggleMute != null) {
                    val modCd = if (participant.muted) {
                        stringResource(R.string.social_voice_moderation_unmute_speaker_cd, displayName)
                    } else {
                        stringResource(R.string.social_voice_moderation_mute_speaker_cd, displayName)
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.System.Moderation,
                        actionLabel = modCd,
                        entityName = displayName,
                        onClick = { onModeratorToggleMute(!participant.muted) },
                        enabled = !moderationBusy,
                        modifier = Modifier.testTagForPersonId("voice_moderate_speaker", participant.agentId),
                        tint = if (participant.muted) cs.error else cs.onSurfaceVariant,
                        iconSize = 18.dp,
                    )
                }
            }
            ThemedLabeledSlider(
                label = volumeLabel,
                value = volume.coerceIn(0f, 1f),
                onValueChange = onVolumeChange,
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                showHeader = false,
            )
        }
    }
}

@Composable
internal fun VoiceAudioOutputAndHeadTrackingSection(
    routingState: VoiceAudioRoutingState,
    headTrackingStatus: HeadTrackingStatus,
    headTrackedSpatialAudioEnabled: Boolean,
    onSelectRoute: (Int) -> Unit,
    onRecenterHeadTracking: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val routes = routingState.availableRoutes.ifEmpty {
        listOf(
            VoiceAudioRoute(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, VoiceAudioRouteKind.SPEAKER),
            VoiceAudioRoute(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, VoiceAudioRouteKind.EARPIECE),
        )
    }
    val activeDeviceType = routingState.activeRoute?.deviceType
        ?: if (routingState.defaultHandheldSpeaker) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
    val isVoiceHeadTrackingActive = headTrackingStatus.supportedByOs &&
        headTrackedSpatialAudioEnabled &&
        routingState.isHeadsetActive &&
        headTrackingStatus.active

    val headTrackingStatusText = when {
        !headTrackingStatus.supportedByOs ->
            stringResource(R.string.social_voice_head_tracking_requires_android_13)

        !headTrackedSpatialAudioEnabled ->
            stringResource(R.string.social_voice_head_tracking_disabled)

        !routingState.isHeadsetActive ->
            stringResource(R.string.social_voice_head_tracking_paused_handheld)

        headTrackingStatus.active ->
            stringResource(R.string.social_voice_head_tracking_active)

        else ->
            stringResource(R.string.social_voice_head_tracking_no_sensor)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_audio_output_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(R.string.social_voice_audio_output_title),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )

        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("voice_audio_output_row"),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            routes.forEach { route ->
                val label = when (route.kind) {
                    VoiceAudioRouteKind.SPEAKER ->
                        stringResource(R.string.social_voice_route_speaker)

                    VoiceAudioRouteKind.EARPIECE ->
                        stringResource(R.string.social_voice_route_earpiece)

                    VoiceAudioRouteKind.BLUETOOTH ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.social_voice_route_bluetooth)

                    VoiceAudioRouteKind.HEARING_AID ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.social_voice_route_hearing_aid)

                    VoiceAudioRouteKind.WIRED_HEADSET ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.social_voice_route_wired_headset)

                    VoiceAudioRouteKind.USB_HEADSET ->
                        route.productName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.social_voice_route_usb_headset)
                }
                val icon = when (route.kind) {
                    VoiceAudioRouteKind.SPEAKER -> LinkpointIcons.Media.VolumeOn

                    VoiceAudioRouteKind.EARPIECE -> LinkpointIcons.Comms.VoiceCall

                    VoiceAudioRouteKind.BLUETOOTH -> LinkpointIcons.Media.VolumeOn

                    VoiceAudioRouteKind.HEARING_AID -> LinkpointIcons.Media.AudioEqualizer

                    VoiceAudioRouteKind.WIRED_HEADSET,
                    VoiceAudioRouteKind.USB_HEADSET,
                    -> LinkpointIcons.Media.VolumeOn
                }
                ThemedChip(
                    label = label,
                    icon = icon,
                    selected = route.deviceType == activeDeviceType,
                    role = Role.RadioButton,
                    onClick = { onSelectRoute(route.deviceType) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_audio_route_chip_${route.kind.name.lowercase()}"),
                )
            }
        }

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = cs.surfaceContainer,
            borderColor = cs.outlineVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("voice_head_tracking_card"),
        ) {
            AdaptiveCompactEntityHeader(
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                leading = {
                    Icon(
                        imageVector = LinkpointIcons.Media.AudioEqualizer,
                        contentDescription = null,
                        tint = if (isVoiceHeadTrackingActive) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.social_voice_head_tracking_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(LocalLinkpointLook.current.densityTokens.microSpacing))
                    Text(
                        text = headTrackingStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isVoiceHeadTrackingActive) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus().testTag("voice_head_tracking_status"),
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onRecenterHeadTracking,
                        enabled = isVoiceHeadTrackingActive,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("voice_head_tracking_recenter_button"),
                    ) {
                        Text(text = stringResource(R.string.social_voice_head_tracking_recenter), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
        }
    }
}
