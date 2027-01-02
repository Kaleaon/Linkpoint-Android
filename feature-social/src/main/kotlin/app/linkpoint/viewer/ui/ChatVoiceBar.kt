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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.semantics.role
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

enum class ChatVoiceMode {
    MUTED,
    SPEAKING,
    PTT_READY,
}

fun resolveChatVoiceMode(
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

fun nextChatVoiceMode(current: ChatVoiceMode): ChatVoiceMode = when (current) {
    ChatVoiceMode.MUTED -> ChatVoiceMode.SPEAKING
    ChatVoiceMode.SPEAKING -> ChatVoiceMode.PTT_READY
    ChatVoiceMode.PTT_READY -> ChatVoiceMode.MUTED
}

fun shouldUseChatBarHoldToTalk(
    pttEnabled: Boolean,
    pttToggleMode: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
): Boolean = pttEnabled && !pttToggleMode && !listenOnly && !moderatorMuted

fun resolveChatVoiceChannelLabel(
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

fun isChatVoiceSpeaking(
    voiceState: VoiceSessionState,
    micMuted: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
    pttEnabled: Boolean,
    pttActive: Boolean,
    activeSpeakerCount: Int,
): Boolean {
    if (activeSpeakerCount > 0) return true
    if (listenOnly || moderatorMuted) return false
    if (pttEnabled) return pttActive
    return voiceState == VoiceSessionState.CONNECTED && !micMuted
}

fun isChatVoiceSpeaking(
    voiceState: VoiceSessionState,
    micMuted: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
    pttEnabled: Boolean,
    pttActive: Boolean,
    participants: Map<UUID, VoiceParticipant>,
): Boolean = isChatVoiceSpeaking(
    voiceState = voiceState,
    micMuted = micMuted,
    listenOnly = listenOnly,
    moderatorMuted = moderatorMuted,
    pttEnabled = pttEnabled,
    pttActive = pttActive,
    activeSpeakerCount = participants.values.count { it.speaking },
)

private val VOICE_METER_IDLE_FRACTIONS = listOf(0.28f, 0.42f, 0.56f, 0.36f, 0.24f)
private val VOICE_METER_ACTIVE_STATIC_FRACTIONS = listOf(0.46f, 0.78f, 1.0f, 0.64f, 0.38f)
private val VOICE_METER_BAR_DURATIONS_MS = listOf(310, 260, 340, 290, 370)
private val VOICE_METER_BAR_MINS = listOf(0.25f, 0.35f, 0.4f, 0.3f, 0.2f)
private val VOICE_METER_BAR_MAXS = listOf(0.85f, 1.0f, 0.95f, 0.9f, 0.75f)

/**
 * 5-bar speaking activity meter for [ChatVoiceBar].
 * Animates bar heights when [isSpeaking] is true, [reducedMotion] is false, and
 * [LocalDecorativeMotionAllowed] is true; switches to static bars when motion is disallowed
 * or the channel is quiet.
 */
@Composable
fun VoiceActivityMeter(
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
) {
    val motion = rememberEffectiveLinkpointMotion(reducedMotionOverride = reducedMotion)
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val shouldAnimate = AccessibleControlsDefaults.shouldRunDecorativeAnimation(
        requested = isSpeaking,
        reducedMotion = motion.isMotionCollapsed,
        decorativeMotionAllowed = decorativeMotionAllowed,
    )
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val activeBarColor = ColorContrast.resolveNonTextAccent(
        candidate = cs.primary,
        backdrop = cs.surfaceContainer,
        highContrast = highContrast,
    )
    val idleBarColor = ColorContrast.resolveNonTextAccent(
        candidate = cs.primary,
        backdrop = cs.surfaceContainer,
        preferredTintWeight = 0.45f,
        highContrast = highContrast,
    )
    val maxBarHeight = 14.dp
    val fractions: List<Float> = if (shouldAnimate) {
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
            FeatureSocialR.string.social_voice_chat_bar_meter_active
        } else {
            FeatureSocialR.string.social_voice_chat_bar_meter_idle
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
                activeBarColor
            } else if (index < 3) {
                idleBarColor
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
    val activeSpeakerCount by voice.activeSpeakerCount.collectAsStateWithLifecycle()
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
    val voiceFailedFallback = stringResource(ViewerResourceBridge.stringResByName("social_voice_status_failed", "Voice connection failed"))
    val channelActionState by host.voiceActionCoordinator.channelState.collectAsStateWithLifecycle()
    val channelBusy = channelActionState.isBusy
    val busySwitchingLabel = stringResource(ViewerResourceBridge.stringResByName("voice_action_busy_switching", "Updating voice channel…"))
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

    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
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

    fun requestMicAndEnableSpeaking() {
        val isActiveChannel = voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING
        when {
            listenOnly -> {
                if (!host.session.isConnected()) return
                micPermRequester.request()
            }

            isActiveChannel -> {
                host.setVoicePttEnabled(false)
                voice.setMicrophoneMuted(false)
            }

            else -> {
                if (!host.session.isConnected()) return
                micPermRequester.request()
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
        spatialLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_chat_bar_channel_spatial", "Spatial Voice")),
        directLabel = stringResource(FeatureSocialR.string.social_voice_chat_bar_channel_direct),
        groupLabel = stringResource(FeatureSocialR.string.social_voice_chat_bar_channel_group),
    )
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val showMusicIndicator = parcelAudioState.isAnyStreamActive ||
        parcelAudioState.music == StreamStatus.ERROR ||
        parcelAudioState.mediaStatus == StreamStatus.ERROR ||
        parcelAudioState.meteredPaused
    val parcelAudioError = parcelAudioState.music == StreamStatus.ERROR ||
        parcelAudioState.mediaStatus == StreamStatus.ERROR
    val isSpeaking = isChatVoiceSpeaking(
        voiceState = voiceState,
        micMuted = micMuted,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
        pttEnabled = pttEnabled,
        pttActive = pttActive,
        activeSpeakerCount = activeSpeakerCount,
    )
    val useHoldToTalk = shouldUseChatBarHoldToTalk(
        pttEnabled = pttEnabled,
        pttToggleMode = pttToggleMode,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
    )

    val rawModeLabel = when {
        moderatorMuted -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_mod_muted", "Mod Muted"))
        listenOnly -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_listen_only", "Listen"))
        mode == ChatVoiceMode.PTT_READY -> stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_ptt_ready)
        mode == ChatVoiceMode.SPEAKING -> stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_speaking)
        else -> stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_muted)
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
        else -> look.controlBorder
    }
    val modeIcon = when {
        moderatorMuted || listenOnly || mode == ChatVoiceMode.MUTED -> LinkpointIcons.Media.VoiceMicOff
        else -> LinkpointIcons.Media.VoiceMic
    }
    val modeCd = stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_cd, rawModeLabel)

    val channelCd = stringResource(FeatureSocialR.string.social_voice_chat_bar_channel_cd, channelLabel)
    val channelStateDesc = when (voiceState) {
        VoiceSessionState.CONNECTED -> when {
            moderatorMuted -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_mod_muted", "Mod Muted"))
            listenOnly -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_listen_only", "Listen"))
            isSpeaking -> stringResource(FeatureSocialR.string.social_voice_chat_bar_meter_active)
            else -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_live", "Live"))
        }

        VoiceSessionState.CONNECTING -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_joining", "Joining…"))

        VoiceSessionState.FAILED -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_error", "Voice Err"))

        else -> rawModeLabel
    }

    val modeActionNeedsNetwork = listenOnly || (voiceState != VoiceSessionState.CONNECTED && voiceState != VoiceSessionState.CONNECTING)
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val horizontalBarPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
    val verticalBarPadding = LocalLinkpointDensity.current.microSpacing

    val modeControl: @Composable () -> Unit = {
        ThemedSurface(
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
            enabled = !moderatorMuted &&
                (!channelBusy || !modeActionNeedsNetwork) &&
                (isConnected || voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING),
            role = ThemedSurfaceRole.BADGE,
            containerColor = modeContainerColor,
            contentColor = modeContentColor,
            shape = look.chipShape,
            border = look.borderStroke(
                color = modeBorderColor,
                width = look.controlBorderWidth.coerceAtLeast(0.75.dp),
            ),
            playInteractionSound = false,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .clip(look.chipShape)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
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
    }

    val channelControl: @Composable (Modifier, Alignment.Horizontal) -> Unit = { channelModifier, alignment ->
        Row(
            modifier = channelModifier
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(look.chipShape)
                .themedAudioClickable(
                    role = Role.Button,
                    shape = look.chipShape,
                    onClick = onOpenControls,
                )
                .semantics {
                    contentDescription = channelCd
                    stateDescription = channelStateDesc
                }
                .padding(compactSpacing)
                .testTag("chat_voice_channel_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(compactSpacing, alignment),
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
    }

    val primaryActionControl: @Composable () -> Unit = {
        if (useHoldToTalk) {
            val holdIdleLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_ptt_hold_to_talk", "Hold to Talk"))
            val holdActiveLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_ptt_transmitting", "Transmitting…"))
            val holdLabel = if (pttActive) holdActiveLabel else holdIdleLabel
            val holdStateDesc = stringResource(
                if (pttActive) {
                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_transmitting", "Transmitting")
                } else {
                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_idle", "Idle")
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
                moderatorMuted -> stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_muted)
                effectiveMuted -> stringResource(FeatureSocialR.string.social_voice_chat_bar_action_unmute)
                else -> stringResource(FeatureSocialR.string.social_voice_chat_bar_action_mute)
            }
            val actionStateDesc = if (effectiveMuted) {
                stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_muted)
            } else {
                stringResource(FeatureSocialR.string.social_voice_chat_bar_mode_speaking)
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
                enabled = !moderatorMuted && (!channelBusy || !muteActionNeedsNetwork),
                role = ThemedSurfaceRole.BADGE,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                containerColor = actionContainerColor,
                contentColor = actionContentColor,
                shape = look.chipShape,
                playInteractionSound = false,
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .clip(look.chipShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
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

    val musicIndicatorControl: @Composable () -> Unit = {
        if (showMusicIndicator) {
            val musicCd = stringResource(ViewerResourceBridge.stringResByName("shell_login_sound", "Sound"))
            ThemedSurface(
                onClick = onOpenControls,
                role = ThemedSurfaceRole.BADGE,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                playInteractionSound = false, // ui-audio-quiet: opening voice controls sheet emits modal transition audio
                containerColor = if (parcelAudioError) cs.errorContainer else cs.surfaceContainerHighest,
                contentColor = if (parcelAudioError) cs.onErrorContainer else cs.primary,
                shape = look.chipShape,
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .clip(look.chipShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = musicCd
                    }
                    .testTag("chat_voice_bar_music_indicator"),
            ) {
                Box(
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (parcelAudioError) LinkpointIcons.Status.Warning else LinkpointIcons.Media.AudioEqualizer,
                        contentDescription = null,
                        tint = LocalContentColor.current,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_voice_bar"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalBarPadding, vertical = verticalBarPadding),
            ) {
                val isCompact = isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = currentEffectiveFontScale(),
                )
                if (!isCompact) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                    ) {
                        modeControl()
                        channelControl(Modifier.weight(1f), Alignment.CenterHorizontally)
                        musicIndicatorControl()
                        primaryActionControl()
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(compactSpacing),
                    ) {
                        channelControl(Modifier.fillMaxWidth(), Alignment.Start)
                        ThemedFlowActionRow(
                            fillMaxWidth = true,
                            horizontalSpacing = compactSpacing,
                            verticalSpacing = compactSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            modeControl()
                            musicIndicatorControl()
                            primaryActionControl()
                        }
                    }
                }
            }
            LinkpointInlineStatusBanner(
                feedback = channelActionState.feedback,
                modifier = Modifier.padding(horizontal = horizontalBarPadding, vertical = verticalBarPadding),
                onDismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN) },
                testTag = "chat_voice_bar_feedback_banner",
            )
        }
    }
}
