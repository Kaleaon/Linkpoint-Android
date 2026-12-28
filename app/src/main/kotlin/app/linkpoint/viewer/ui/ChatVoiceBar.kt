package app.linkpoint.viewer.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import java.util.UUID

internal enum class ChatVoiceMode {
    MUTED,
    SPEAKING,
    PTT_READY,
}

internal fun resolveChatVoiceMode(
    pttEnabled: Boolean,
    micMuted: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
): ChatVoiceMode = when {
    listenOnly || moderatorMuted -> ChatVoiceMode.MUTED
    pttEnabled -> ChatVoiceMode.PTT_READY
    !micMuted -> ChatVoiceMode.SPEAKING
    else -> ChatVoiceMode.MUTED
}

internal fun nextChatVoiceMode(current: ChatVoiceMode): ChatVoiceMode = when (current) {
    ChatVoiceMode.MUTED -> ChatVoiceMode.SPEAKING
    ChatVoiceMode.SPEAKING -> ChatVoiceMode.PTT_READY
    ChatVoiceMode.PTT_READY -> ChatVoiceMode.MUTED
}

internal fun shouldUseChatBarHoldToTalk(
    pttEnabled: Boolean,
    pttToggleMode: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
): Boolean = pttEnabled && !pttToggleMode && !listenOnly && !moderatorMuted

internal fun resolveChatVoiceChannelLabel(
    voiceState: VoiceSessionState,
    activeCallLabel: String?,
    activeSubView: String,
    regionName: String?,
    imTargetName: String?,
    groupTargetName: String?,
    spatialLabel: String,
    directLabel: String,
    groupLabel: String,
): String {
    if (voiceState == VoiceSessionState.CONNECTED && !activeCallLabel.isNullOrBlank()) {
        return activeCallLabel
    }
    return when (activeSubView) {
        "local" -> {
            val suffix = regionName?.trim()?.takeIf { it.isNotEmpty() }
            if (suffix != null) "$spatialLabel · $suffix" else spatialLabel
        }

        "im" -> {
            val suffix = imTargetName?.trim()?.takeIf { it.isNotEmpty() }
            if (suffix != null) "$directLabel · $suffix" else directLabel
        }

        else -> {
            val suffix = groupTargetName?.trim()?.takeIf { it.isNotEmpty() }
            if (suffix != null) "$groupLabel · $suffix" else groupLabel
        }
    }
}

internal fun isChatVoiceSpeaking(
    voiceState: VoiceSessionState,
    micMuted: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
    pttEnabled: Boolean,
    pttActive: Boolean,
    participants: Map<UUID, VoiceParticipant>,
): Boolean {
    if (participants.values.any { it.speaking }) return true
    if (listenOnly || moderatorMuted) return false
    if (pttEnabled) return pttActive
    return voiceState == VoiceSessionState.CONNECTED && !micMuted
}

private val VOICE_METER_IDLE_FRACTIONS = listOf(0.28f, 0.42f, 0.56f, 0.36f, 0.24f)
private val VOICE_METER_ACTIVE_STATIC_FRACTIONS = listOf(0.46f, 0.78f, 1.0f, 0.64f, 0.38f)
private val VOICE_METER_BAR_DURATIONS_MS = listOf(310, 260, 340, 290, 370)
private val VOICE_METER_BAR_MINS = listOf(0.25f, 0.35f, 0.4f, 0.3f, 0.2f)
private val VOICE_METER_BAR_MAXS = listOf(0.85f, 1.0f, 0.95f, 0.9f, 0.75f)

/**
 * 5-bar speaking activity meter for [ChatVoiceBar].
 * Animates bar heights when [isSpeaking] is true and [reducedMotion] is false; switches to
 * static bars when [reducedMotion] is true or the channel is quiet.
 */
@Composable
fun VoiceActivityMeter(
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
) {
    val effectiveReducedMotion = reducedMotion || rememberReducedMotionEnabled()
    val cs = MaterialTheme.colorScheme
    val maxBarHeight = 14.dp
    val fractions: List<Float> = if (isSpeaking && !effectiveReducedMotion) {
        val transition = rememberInfiniteTransition(label = "chat_voice_activity_meter")
        List(5) { index ->
            val animated by transition.animateFloat(
                initialValue = VOICE_METER_BAR_MINS[index],
                targetValue = VOICE_METER_BAR_MAXS[index],
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = VOICE_METER_BAR_DURATIONS_MS[index],
                        easing = LinearEasing,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "chat_voice_meter_bar_$index",
            )
            animated
        }
    } else if (isSpeaking) {
        VOICE_METER_ACTIVE_STATIC_FRACTIONS
    } else {
        VOICE_METER_IDLE_FRACTIONS
    }
    val meterStateDesc = stringResource(
        if (isSpeaking) {
            R.string.social_voice_chat_bar_meter_active
        } else {
            R.string.social_voice_chat_bar_meter_idle
        },
    )

    Row(
        modifier = modifier
            .height(maxBarHeight)
            .semantics { stateDescription = meterStateDesc }
            .testTag("chat_voice_activity_meter"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        verticalAlignment = Alignment.Bottom,
    ) {
        fractions.forEachIndexed { index, fraction ->
            val barColor = if (isSpeaking) {
                cs.primary
            } else if (index < 3) {
                cs.primary.copy(alpha = 0.45f)
            } else {
                cs.outlineVariant
            }
            val progressTrackShape = LocalLinkpointLook.current.progressTrackShape
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(maxBarHeight * fraction.coerceIn(0.18f, 1f))
                    .clip(progressTrackShape)
                    .background(barColor),
            )
        }
    }
}

/**
 * Persistent channel-aware voice bar mounted above the message feed in [ChatScreen].
 *
 * Keeps voice mode cycling (`MUTED`, `SPEAKING`, `PTT READY`), speaking activity meter,
 * inline `HOLD TO TALK` / `MUTE` / `UNMUTE` controls, and one-tap access to [VoiceControlsSheet]
 * visible across Local, IM, and Group sub-views on both compact phones and split cockpit panes.
 */
@Composable
fun ChatVoiceBar(
    host: ViewerHost,
    activeSubView: String,
    onOpenControls: () -> Unit,
    modifier: Modifier = Modifier,
    activeImName: String? = null,
    activeGroupName: String? = null,
) {
    val scope = rememberCoroutineScope()
    val voice = host.session.voice
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val participants by voice.participants.collectAsStateWithLifecycle()
    val micMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
    val listenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val moderatorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
    val pttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val pttToggleMode by voice.pttToggleMode.collectAsStateWithLifecycle()
    val pttActive by voice.pttActive.collectAsStateWithLifecycle()
    val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    val reducedMotion = rememberReducedMotionEnabled()

    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pack = LocalLinkpointLayout.current
    val performUiAudio = rememberUiAudioPerformer()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val ctx = LocalContext.current
    val voiceFailedFallback = stringResource(R.string.social_voice_status_failed)
    val channelActionState by host.voiceActionCoordinator.channelState.collectAsStateWithLifecycle()
    val channelBusy = channelActionState.isBusy
    val busySwitchingLabel = stringResource(R.string.voice_action_busy_switching)

    fun joinSpatialIfIdle(listenOnlyJoin: Boolean) {
        if (!host.session.isConnected()) return
        if (listenOnlyJoin) {
            voice.setMicrophoneMuted(true)
        } else if (!pttEnabled) {
            voice.setMicrophoneMuted(false)
        }
        val _ = host.voiceActionCoordinator.tryLaunch(
            scope = scope,
            group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
            runningLabel = busySwitchingLabel,
            formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
        ) {
            host.session.switchToSpatialVoiceResult()
        }
    }

    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
    )

    fun launchMicRejoin() {
        val _ = host.voiceActionCoordinator.tryLaunch(
            scope = scope,
            group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
            runningLabel = busySwitchingLabel,
            formatFailure = { formatVoiceFailure(ctx, it, voiceFailedFallback) },
        ) {
            voice.rejoinActiveWithMicrophoneResult()
        }
    }

    fun requestMicAndEnableSpeaking() {
        val isActiveChannel = voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING
        when {
            listenOnly -> {
                if (!host.session.isConnected()) return
                micPermRequester.request(
                    onGranted = {
                        val currentState = voice.state.value
                        if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                            launchMicRejoin()
                        } else {
                            host.setVoicePttEnabled(false)
                            voice.setMicrophoneMuted(false)
                            joinSpatialIfIdle(listenOnlyJoin = false)
                        }
                    },
                    onDenied = {
                        val currentState = voice.state.value
                        if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                            voice.setMicrophoneMuted(true)
                        } else {
                            joinSpatialIfIdle(listenOnlyJoin = true)
                        }
                    },
                )
            }

            isActiveChannel -> {
                host.setVoicePttEnabled(false)
                voice.setMicrophoneMuted(false)
            }

            else -> {
                if (!host.session.isConnected()) return
                micPermRequester.request(
                    onGranted = {
                        val currentState = voice.state.value
                        if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                            launchMicRejoin()
                        } else {
                            host.setVoicePttEnabled(false)
                            voice.setMicrophoneMuted(false)
                            joinSpatialIfIdle(listenOnlyJoin = false)
                        }
                    },
                    onDenied = {
                        val currentState = voice.state.value
                        if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                            voice.setMicrophoneMuted(true)
                        } else {
                            joinSpatialIfIdle(listenOnlyJoin = true)
                        }
                    },
                )
            }
        }
    }

    val mode = resolveChatVoiceMode(
        pttEnabled = pttEnabled,
        micMuted = micMuted,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
    )
    val channelLabel = resolveChatVoiceChannelLabel(
        voiceState = voiceState,
        activeCallLabel = activeCallLabel,
        activeSubView = activeSubView,
        regionName = region?.name,
        imTargetName = activeImName ?: imTarget?.second ?: conferenceTarget?.second,
        groupTargetName = activeGroupName ?: groupTarget?.second,
        spatialLabel = stringResource(R.string.social_voice_chat_bar_channel_spatial),
        directLabel = stringResource(R.string.social_voice_chat_bar_channel_direct),
        groupLabel = stringResource(R.string.social_voice_chat_bar_channel_group),
    )
    val isSpeaking = isChatVoiceSpeaking(
        voiceState = voiceState,
        micMuted = micMuted,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
        pttEnabled = pttEnabled,
        pttActive = pttActive,
        participants = participants,
    )
    val useHoldToTalk = shouldUseChatBarHoldToTalk(
        pttEnabled = pttEnabled,
        pttToggleMode = pttToggleMode,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
    )

    val rawModeLabel = when {
        moderatorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
        listenOnly -> stringResource(R.string.social_voice_pill_listen_only)
        mode == ChatVoiceMode.PTT_READY -> stringResource(R.string.social_voice_chat_bar_mode_ptt_ready)
        mode == ChatVoiceMode.SPEAKING -> stringResource(R.string.social_voice_chat_bar_mode_speaking)
        else -> stringResource(R.string.social_voice_chat_bar_mode_muted)
    }
    val modeLabel = rawModeLabel.uppercase()
    val modeContentColor = when {
        moderatorMuted -> cs.error
        listenOnly -> cs.onSurfaceVariant
        mode == ChatVoiceMode.PTT_READY -> cs.secondary
        mode == ChatVoiceMode.SPEAKING -> cs.primary
        else -> cs.onSurfaceVariant
    }
    val modeContainerColor = when {
        moderatorMuted -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        mode == ChatVoiceMode.SPEAKING -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        else -> cs.surfaceContainerHigh
    }
    val modeBorderColor = when {
        moderatorMuted -> cs.error
        mode == ChatVoiceMode.PTT_READY -> cs.secondary
        mode == ChatVoiceMode.SPEAKING -> cs.primary
        else -> cs.outlineVariant
    }
    val modeIcon = when {
        moderatorMuted || listenOnly || mode == ChatVoiceMode.MUTED -> LinkpointIcons.Media.VoiceMicOff
        else -> LinkpointIcons.Media.VoiceMic
    }
    val modeCd = stringResource(R.string.social_voice_chat_bar_mode_cd, rawModeLabel)

    val channelCd = stringResource(R.string.social_voice_chat_bar_channel_cd, channelLabel)
    val channelStateDesc = when (voiceState) {
        VoiceSessionState.CONNECTED -> when {
            moderatorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
            listenOnly -> stringResource(R.string.social_voice_pill_listen_only)
            isSpeaking -> stringResource(R.string.social_voice_chat_bar_meter_active)
            else -> stringResource(R.string.social_voice_pill_live)
        }

        VoiceSessionState.CONNECTING -> stringResource(R.string.social_voice_pill_joining)

        VoiceSessionState.FAILED -> stringResource(R.string.social_voice_pill_error)

        else -> rawModeLabel
    }

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_voice_bar"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                // Left: 3-state mode cycle control (MUTED -> SPEAKING -> PTT READY -> MUTED)
                val modeActionNeedsNetwork = listenOnly || (voiceState != VoiceSessionState.CONNECTED && voiceState != VoiceSessionState.CONNECTING)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = modeContainerColor,
                    contentColor = modeContentColor,
                    shape = look.chipShape,
                    border = look.borderStroke(
                        color = modeBorderColor,
                        width = look.controlBorderWidth.coerceAtLeast(0.75.dp),
                    ),
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                            minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        )
                        .clip(look.chipShape)
                        .audioClickable(
                            enabled = !moderatorMuted &&
                                (!channelBusy || !modeActionNeedsNetwork) &&
                                (isConnected || voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING),
                            role = Role.Button,
                            sound = null,
                            onClick = {
                                when {
                                    moderatorMuted -> Unit

                                    listenOnly -> {
                                        performUiAudio(UiInteractionSound.SELECTION_TICK)
                                        requestMicAndEnableSpeaking()
                                    }

                                    else -> {
                                        performUiAudio(UiInteractionSound.SELECTION_TICK)
                                        when (nextChatVoiceMode(mode)) {
                                            ChatVoiceMode.SPEAKING -> requestMicAndEnableSpeaking()

                                            ChatVoiceMode.PTT_READY -> host.setVoicePttEnabled(true)

                                            ChatVoiceMode.MUTED -> {
                                                host.setVoicePttEnabled(false)
                                                voice.setMicrophoneMuted(true)
                                            }
                                        }
                                    }
                                }
                            },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = modeCd
                            stateDescription = rawModeLabel
                        }
                        .testTag("chat_voice_mode_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Icon(
                            imageVector = modeIcon,
                            contentDescription = null,
                            tint = modeContentColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = modeLabel,
                            style = voiceControlLabelStyle(
                                baseStyle = MaterialTheme.typography.labelSmall,
                                pack = pack,
                                fontWeight = FontWeight.Bold,
                                fallbackLetterSpacing = 0.4.sp,
                            ),
                            color = modeContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Center: Channel label + 5-bar activity meter (opens VoiceControlsSheet on tap)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                        .clip(look.chipShape)
                        .audioClickable(
                            role = Role.Button,
                            onClick = onOpenControls,
                        )
                        .semantics {
                            contentDescription = channelCd
                            stateDescription = channelStateDesc
                        }
                        .padding(horizontal = LocalLinkpointLook.current.densityTokens.compactSpacing, vertical = LocalLinkpointLook.current.densityTokens.compactSpacing)
                        .testTag("chat_voice_channel_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = channelLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    VoiceActivityMeter(
                        isSpeaking = isSpeaking,
                        reducedMotion = reducedMotion,
                    )
                }

                // Right: Inline HOLD TO TALK (in PTT hold mode) or MUTE / UNMUTE
                if (useHoldToTalk) {
                    val holdIdleLabel = stringResource(R.string.social_voice_ptt_hold_to_talk)
                    val holdActiveLabel = stringResource(R.string.social_voice_ptt_transmitting)
                    val holdLabel = if (pttActive) holdActiveLabel else holdIdleLabel
                    val holdStateDesc = stringResource(
                        if (pttActive) {
                            R.string.social_voice_ptt_state_transmitting
                        } else {
                            R.string.social_voice_ptt_state_idle
                        },
                    )
                    val holdContainerColor = if (pttActive) cs.secondaryContainer else cs.primaryContainer
                    val holdContentColor = if (pttActive) cs.onSecondaryContainer else cs.onPrimaryContainer
                    ThemedHoldActionButton(
                        active = pttActive,
                        onHoldStart = { voice.setUserPttState(true) },
                        onHoldEnd = { voice.setUserPttState(false) },
                        onAccessibleActivate = { voice.toggleUserPttState() },
                        contentDescription = holdLabel,
                        stateDescription = holdStateDesc,
                        shape = look.chipShape,
                        containerColor = holdContainerColor,
                        contentColor = holdContentColor,
                        pointerInputKey = voice,
                        modifier = Modifier.testTag("chat_voice_hold_to_talk_button"),
                    ) {
                        Text(
                            text = holdLabel.uppercase(),
                            style = voiceControlLabelStyle(
                                baseStyle = MaterialTheme.typography.labelSmall,
                                pack = pack,
                                fontWeight = FontWeight.Bold,
                                fallbackLetterSpacing = 0.4.sp,
                            ),
                            color = holdContentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        )
                    }
                } else {
                    val effectiveMuted = when {
                        moderatorMuted || listenOnly -> true
                        pttEnabled -> !pttActive
                        else -> micMuted
                    }
                    val rawActionLabel = when {
                        moderatorMuted -> stringResource(R.string.social_voice_chat_bar_mode_muted)
                        effectiveMuted -> stringResource(R.string.social_voice_chat_bar_action_unmute)
                        else -> stringResource(R.string.social_voice_chat_bar_action_mute)
                    }
                    val actionStateDesc = if (effectiveMuted) {
                        stringResource(R.string.social_voice_chat_bar_mode_muted)
                    } else {
                        stringResource(R.string.social_voice_chat_bar_mode_speaking)
                    }
                    val actionContainerColor = when {
                        moderatorMuted -> cs.surfaceContainerHighest
                        effectiveMuted -> cs.primaryContainer
                        else -> cs.surfaceContainerHighest
                    }
                    val actionContentColor = when {
                        moderatorMuted -> cs.onSurfaceVariant
                        effectiveMuted -> cs.onPrimaryContainer
                        else -> cs.onSurface
                    }
                    val muteActionNeedsNetwork = listenOnly || (voiceState != VoiceSessionState.CONNECTED && voiceState != VoiceSessionState.CONNECTING)
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        useDefaultBorder = false,
                        containerColor = actionContainerColor,
                        contentColor = actionContentColor,
                        shape = look.chipShape,
                        modifier = Modifier
                            .defaultMinSize(
                                minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                                minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                            )
                            .clip(look.chipShape)
                            .audioClickable(
                                enabled = !moderatorMuted && (!channelBusy || !muteActionNeedsNetwork),
                                role = Role.Button,
                                sound = null,
                                onClick = {
                                    if (!moderatorMuted) {
                                        val nextMuted = !effectiveMuted
                                        LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                                        when {
                                            listenOnly -> requestMicAndEnableSpeaking()
                                            pttEnabled -> voice.toggleUserPttState()
                                            micMuted -> requestMicAndEnableSpeaking()
                                            else -> voice.setMicrophoneMuted(true)
                                        }
                                    }
                                },
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = rawActionLabel
                                stateDescription = actionStateDesc
                            }
                            .testTag("chat_voice_mute_button"),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = rawActionLabel.uppercase(),
                                style = voiceControlLabelStyle(
                                    baseStyle = MaterialTheme.typography.labelSmall,
                                    pack = pack,
                                    fontWeight = FontWeight.Bold,
                                    fallbackLetterSpacing = 0.4.sp,
                                ),
                                color = actionContentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            LinkpointInlineStatusBanner(
                feedback = channelActionState.feedback,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointLook.current.densityTokens.microSpacing),
                onDismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN) },
                testTag = "chat_voice_bar_feedback_banner",
            )
        }
    }
}
