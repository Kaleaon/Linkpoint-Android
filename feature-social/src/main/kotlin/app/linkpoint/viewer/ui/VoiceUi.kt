package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.hudChipBorderColors
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipDualRingSeparatorBorder
import app.linkpoint.viewer.ui.components.hudChipSolidBackgroundColor
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.feature.social.R as FeatureSocialR

fun shouldUseDirectHoldToTalkPill(
    voiceState: VoiceSessionState,
    pttEnabled: Boolean,
    pttToggleMode: Boolean,
    listenOnly: Boolean,
    moderatorMuted: Boolean,
    audioFocusSuspended: Boolean = false,
): Boolean = voiceState == VoiceSessionState.CONNECTED &&
    pttEnabled &&
    !pttToggleMode &&
    !listenOnly &&
    !moderatorMuted &&
    !audioFocusSuspended

fun voiceControlLabelStyle(
    baseStyle: TextStyle,
    pack: LayoutPack,
    fontWeight: FontWeight,
    fallbackLetterSpacing: TextUnit,
): TextStyle = baseStyle.copy(
    fontFamily = if (pack.uppercaseHeaders) pack.displayFontFamily else baseStyle.fontFamily,
    fontWeight = fontWeight,
    letterSpacing = if (pack.uppercaseHeaders) {
        pack.headerLetterSpacing.coerceAtMost(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING).sp
    } else {
        fallbackLetterSpacing
    },
)

/**
 * Compact theme-adapted WebRTC voice pill for the 3D HUD cockpit.
 * Requests `RECORD_AUDIO` gracefully on first join; falls back to listen-only if denied.
 */
@Composable
fun VoiceCockpitPill(
    host: ViewerHost,
    onOpenControls: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
    itemSpacing: Dp = 6.dp,
    iconOnly: Boolean = false,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val resolvedLookForScale = LocalLinkpointLook.current
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = resolvedLookForScale.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val effectiveMinHeight = minHeight.coerceAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
    val pillMinSize = if (iconOnly) {
        Modifier.size(effectiveMinHeight)
    } else {
        Modifier.defaultMinSize(
            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            minHeight = effectiveMinHeight,
        )
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = host.session.voice
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val voiceFailedFallback = stringResource(ViewerResourceBridge.stringResByName("social_voice_status_failed", "Voice connection failed"))
    val busySwitchingLabel = stringResource(ViewerResourceBridge.stringResByName("voice_action_busy_switching", "Updating voice channel…"))
    val channelActionState by host.voiceActionCoordinator.channelState.collectAsStateWithLifecycle()
    val channelBusy = channelActionState.isBusy
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val activeSpeakers by voice.activeSpeakerCount.collectAsStateWithLifecycle()
    val micMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
    val audioFocusSuspended by voice.audioFocusSuspended.collectAsStateWithLifecycle()
    val listenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val moderatorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
    val pttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val pttToggleMode by voice.pttToggleMode.collectAsStateWithLifecycle()
    val pttActive by voice.pttActive.collectAsStateWithLifecycle()
    val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val isAudioFocusSuspended = voiceState == VoiceSessionState.CONNECTED && audioFocusSuspended

    fun joinVoice(listenOnlyJoin: Boolean) {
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

    fun rejoinWithMicrophone() {
        if (!host.session.isConnected()) return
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
                rejoinWithMicrophone()
            } else {
                joinVoice(listenOnlyJoin = false)
            }
        },
        onDenied = {
            val currentState = voice.state.value
            if (currentState == VoiceSessionState.CONNECTED || currentState == VoiceSessionState.CONNECTING) {
                voice.setMicrophoneMuted(true)
            } else {
                joinVoice(listenOnlyJoin = true)
            }
        },
    )

    val channelError = (channelActionState.feedback as? AsyncActionFeedback.Error)?.message
    val label = when {
        channelBusy -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_joining", "Joining…"))

        voiceState == VoiceSessionState.IDLE || voiceState == VoiceSessionState.CLOSED -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_idle", "Voice"))

        voiceState == VoiceSessionState.CONNECTING -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_joining", "Joining…"))

        voiceState == VoiceSessionState.CLOSING -> stringResource(FeatureSocialR.string.social_voice_pill_leaving)

        voiceState == VoiceSessionState.FAILED || channelError != null -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_error", "Voice Err"))

        else -> when {
            audioFocusSuspended -> stringResource(FeatureSocialR.string.social_voice_pill_audio_paused)
            !activeCallLabel.isNullOrBlank() -> activeCallLabel.orEmpty()
            moderatorMuted -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_mod_muted", "Mod Muted"))
            listenOnly -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_listen_only", "Listen"))
            pttEnabled && !pttActive -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_ptt", "PTT"))
            activeSpeakers > 0 -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_live_count", "Live (%1\$d)"), activeSpeakers)
            micMuted -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_muted", "Muted"))
            else -> stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_live", "Live"))
        }
    }
    val icon = when (voiceState) {
        VoiceSessionState.CONNECTED -> when {
            audioFocusSuspended -> LinkpointIcons.Media.VolumeMuted
            !activeCallLabel.isNullOrBlank() -> LinkpointIcons.Comms.VoiceCall
            micMuted || listenOnly || moderatorMuted -> LinkpointIcons.Media.VoiceMicOff
            else -> LinkpointIcons.Media.VoiceMic
        }

        VoiceSessionState.CONNECTING -> LinkpointIcons.Media.AudioEqualizer

        else -> LinkpointIcons.Comms.VoiceSpeaking
    }

    val directHoldToTalk = shouldUseDirectHoldToTalkPill(
        voiceState = voiceState,
        pttEnabled = pttEnabled,
        pttToggleMode = pttToggleMode,
        listenOnly = listenOnly,
        moderatorMuted = moderatorMuted,
        audioFocusSuspended = audioFocusSuspended,
    )

    ThemedFlowActionRow(
        modifier = modifier,
        horizontalSpacing = itemSpacing,
        verticalSpacing = itemSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
        fillMaxWidth = false,
    ) {
        if (directHoldToTalk) {
            val pack = LocalLinkpointLayout.current
            val lp = LocalLinkpoint.current
            val resolvedLook = LocalLinkpointLook.current
            val highContrast = LocalHighContrastEnabled.current
            val holdIdleLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_ptt", "PTT"))
            val holdToTalkLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_ptt_hold_to_talk", "Hold to Talk"))
            val holdTransmittingLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_ptt_transmitting", "Transmitting…"))
            val holdLabel = if (pttActive) holdTransmittingLabel else holdIdleLabel
            val holdContentDescription = if (pttActive) {
                holdTransmittingLabel
            } else {
                "$holdIdleLabel, $holdToTalkLabel"
            }
            val holdStateDescription = stringResource(
                if (pttActive) {
                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_transmitting", "Transmitting")
                } else {
                    ViewerResourceBridge.stringResByName("social_voice_ptt_state_idle", "Idle")
                },
            )
            val (fg, baseBg) = hudChipColors(
                active = pttActive,
                accent = cs.primary,
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = lp,
                highContrast = highContrast,
            )
            val containerColor = hudChipSolidBackgroundColor(
                isActive = pttActive,
                activeBaseBg = baseBg,
                resolvedLook = resolvedLook,
                colorScheme = cs,
            )
            val chipBorderColors = hudChipBorderColors(
                active = pttActive,
                accent = cs.primary,
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = lp,
                highContrast = highContrast,
            )
            val activeCueColor = hudChipActiveBorderColor(
                accent = cs.primary,
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = lp,
                highContrast = highContrast,
            )
            val border = hudChipBorder(
                showStatefulActiveCue = pttActive,
                navChrome = pack.navChrome,
                resolvedLook = resolvedLook,
                chipBorderColor = chipBorderColors.borderColor,
                activeCueColor = activeCueColor,
            )
            val separatorBorder = hudChipDualRingSeparatorBorder(
                enabled = true,
                showStatefulActiveCue = pttActive,
                navChrome = pack.navChrome,
                resolvedLook = resolvedLook,
                effectiveBorder = border,
                separatorColor = chipBorderColors.separatorColor,
            )
            val displayLabel = if (pack.uppercaseHeaders) holdLabel.uppercase() else holdLabel
            val holdIcon = if (pttActive) LinkpointIcons.Media.VoiceMic else LinkpointIcons.Media.VoiceMicOff
            ThemedHoldActionButton(
                active = pttActive,
                onHoldStart = { voice.setUserPttState(true) },
                onHoldEnd = { voice.setUserPttState(false) },
                onAccessibleActivate = { voice.toggleUserPttState() },
                contentDescription = holdContentDescription,
                stateDescription = holdStateDescription,
                shape = resolvedLook.chipShape,
                containerColor = containerColor,
                contentColor = fg,
                border = border,
                separatorBorder = separatorBorder,
                pointerInputKey = voice,
                modifier = pillMinSize.testTag("voice_cockpit_pill"),
            ) {
                if (iconOnly) {
                    Box(
                        modifier = Modifier.size(effectiveMinHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = holdIcon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(chipScaleTokens.iconOnlySize),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = (LocalLinkpointDensity.current.screenPadding.value * chipScaleTokens.clampedScale).dp,
                            vertical = chipScaleTokens.verticalPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            (LocalLinkpointLook.current.densityTokens.compactSpacing.value * chipScaleTokens.clampedScale).dp,
                            Alignment.CenterHorizontally,
                        ),
                    ) {
                        Icon(
                            imageVector = holdIcon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(chipScaleTokens.labeledIconSize),
                        )
                        Text(
                            text = displayLabel,
                            style = chipScaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium).copy(
                                fontFamily = resolvedLook.hudChipLabelFontFamily,
                                fontWeight = if (pttActive || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.SemiBold
                                },
                                letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                            ),
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            val pausedStateDesc = stringResource(FeatureSocialR.string.social_voice_audio_paused_state)
            val pausedResumeCd = stringResource(FeatureSocialR.string.social_voice_resume_audio_cd)
            val pillClickNeedsNetwork = voiceState != VoiceSessionState.CONNECTED || listenOnly
            val pillEnabled = (isConnected || voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.CONNECTING) &&
                (!channelBusy || !pillClickNeedsNetwork)
            if (channelError != null) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointPoliteStatus(channelError)
                        .testTag("voice_cockpit_error_status"),
                )
            }
            val voiceStateDesc = when {
                channelBusy -> stringResource(FeatureSocialR.string.social_voice_state_connecting)

                channelError != null -> channelError

                voiceState == VoiceSessionState.CONNECTED -> when {
                    audioFocusSuspended -> pausedStateDesc
                    micMuted -> stringResource(FeatureSocialR.string.social_voice_state_connected_muted)
                    else -> stringResource(FeatureSocialR.string.social_voice_state_connected_live)
                }

                voiceState == VoiceSessionState.CONNECTING -> stringResource(FeatureSocialR.string.social_voice_state_connecting)

                voiceState == VoiceSessionState.FAILED -> stringResource(FeatureSocialR.string.social_voice_state_failed)

                else -> stringResource(FeatureSocialR.string.social_voice_state_disconnected)
            }
            val voiceAccent = when {
                voiceState == VoiceSessionState.FAILED || channelError != null -> cs.error
                isAudioFocusSuspended -> cs.tertiary
                else -> cs.primary
            }
            val voiceChecked = voiceState == VoiceSessionState.CONNECTED && !audioFocusSuspended
            val onVoicePillClick: () -> Unit = {
                when (voiceState) {
                    VoiceSessionState.CONNECTED -> {
                        when {
                            audioFocusSuspended -> {
                                val _ = voice.resumeAudioFocus()
                            }

                            listenOnly -> {
                                micPermRequester.request()
                            }

                            moderatorMuted -> Unit

                            pttEnabled -> {
                                if (pttToggleMode) {
                                    voice.toggleUserPttState()
                                } else {
                                    onOpenControls()
                                }
                            }

                            else -> voice.setMicrophoneMuted(!micMuted)
                        }
                    }

                    VoiceSessionState.CONNECTING -> Unit

                    else -> {
                        micPermRequester.request()
                    }
                }
            }
            if (iconOnly) {
                val iconOnlyCd = if (isAudioFocusSuspended) pausedResumeCd else label
                ThemedHudIconButton(
                    onClick = onVoicePillClick,
                    enabled = pillEnabled,
                    active = voiceChecked,
                    accent = voiceAccent,
                    modifier = pillMinSize
                        .semantics {
                            contentDescription = iconOnlyCd
                            stateDescription = voiceStateDesc
                        }
                        .testTag("voice_cockpit_pill"),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(chipScaleTokens.iconOnlySize),
                    )
                }
            } else {
                ThemedChip(
                    onClick = onVoicePillClick,
                    label = {
                        Text(
                            text = label,
                            style = chipScaleTokens.scaleTextStyle(LocalTextStyle.current).copy(
                                fontWeight = if (voiceChecked) FontWeight.Bold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(chipScaleTokens.labeledIconSize),
                        )
                    },
                    enabled = pillEnabled,
                    checked = voiceChecked,
                    contentDescription = if (isAudioFocusSuspended) pausedResumeCd else null,
                    stateDescription = voiceStateDesc,
                    accent = voiceAccent,
                    modifier = pillMinSize.testTag("voice_cockpit_pill"),
                )
            }
        }
        if (!iconOnly && (voiceState == VoiceSessionState.CONNECTED || voiceState == VoiceSessionState.FAILED)) {
            val mixerLabel = stringResource(ViewerResourceBridge.stringResByName("social_voice_pill_mixer", "Mixer"))
            ThemedChip(
                onClick = onOpenControls,
                label = {
                    Text(
                        text = mixerLabel,
                        style = chipScaleTokens.scaleTextStyle(LocalTextStyle.current).copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.SlidersHorizontal,
                        contentDescription = null,
                        modifier = Modifier.size(chipScaleTokens.labeledIconSize),
                    )
                },
                modifier = pillMinSize.testTag("voice_mixer_open"),
            )
        }
    }
}

/**
 * Pure display-time redaction for [IncomingVoiceCallBanner] caller metadata under `@shownames=n`
 * or Privacy Shield. Preserves group call channel titles while redacting individual caller names
 * and 1:1 / conference labels to [anonymousResidentLabel] or [conferenceFallback].
 */
fun resolveIncomingVoiceCallDisplay(
    call: IncomingVoiceCall,
    hideNames: Boolean,
    anonymousResidentLabel: String,
    conferenceFallback: String = app.linkpoint.viewer.PrivacyShieldPolicy.DEFAULT_REDACTED_CONFERENCE_TITLE,
): Pair<String, String?> {
    val displayLabel = if (!hideNames) {
        call.label
    } else if (call.isGroupCall) {
        call.label
    } else {
        anonymousResidentLabel
    }
    val displayFromName = when {
        call.fromName.isBlank() -> null
        hideNames -> if (call.isGroupCall) anonymousResidentLabel else null
        call.fromName == displayLabel -> null
        else -> call.fromName
    }
    return displayLabel to displayFromName
}

/**
 * Accessible incoming multiagent voice call banner shown in ChatScreen and VoiceControlsSheet.
 */
@Composable
fun IncomingVoiceCallBanner(
    call: IncomingVoiceCall,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    isRinging: Boolean = false,
    onSilence: (() -> Unit)? = null,
    busy: Boolean = false,
    hideNames: Boolean = LocalDisplayPrivacyPolicy.current.hideNames,
) {
    val cs = MaterialTheme.colorScheme
    val title = if (call.isGroupCall) {
        stringResource(FeatureSocialR.string.social_voice_incoming_group_call_title)
    } else {
        stringResource(FeatureSocialR.string.social_voice_incoming_call_title)
    }
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))
    val conferenceFallback = stringResource(ViewerResourceBridge.stringResByName("system_dialog_conference_fallback", "Conference"))
    val (displayLabel, displayFromName) = resolveIncomingVoiceCallDisplay(
        call = call,
        hideNames = hideNames,
        anonymousResidentLabel = anonymousResidentLabel,
        conferenceFallback = conferenceFallback,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        borderColor = cs.primary,
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_incoming_call_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
                ),
                vertical = LocalLinkpointLook.current.densityTokens.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.linkpointPoliteStatus(),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(LocalLinkpointLook.current.badgeShape)
                        .background(contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.VoiceCall,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!displayFromName.isNullOrBlank()) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_voice_incoming_call_from, displayFromName),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (isRinging) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_voice_incoming_ringing_status),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val actionButtonPadding = PaddingValues(
                horizontal = INCOMING_CALL_ACTION_HORIZONTAL_PADDING,
                vertical = densityTokens.controlVerticalPadding,
            )
            IncomingCallActionLayout(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = densityTokens.listSpacing,
                verticalSpacing = densityTokens.listSpacing,
            ) {
                ThemedButton(
                    onClick = onAccept,
                    enabled = !busy,
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = contentCs.primaryContainer,
                        contentColor = contentCs.onPrimaryContainer,
                    ),
                    contentPadding = actionButtonPadding,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_incoming_accept_button"),
                ) {
                    Icon(LinkpointIcons.Comms.VoiceCall, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_voice_call_accept", "Accept")), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ThemedButton(
                    onClick = onDecline,
                    enabled = !busy,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    border = LocalLinkpointLook.current.borderStroke(contentCs.error),
                    contentPadding = actionButtonPadding,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_incoming_decline_button"),
                ) {
                    Icon(LinkpointIcons.Comms.VoiceCallEnd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_voice_call_decline", "Decline")), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (isRinging && onSilence != null) {
                    ThemedButton(
                        onClick = onSilence,
                        variant = ThemedButtonVariant.TONAL,
                        contentPadding = actionButtonPadding,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("voice_incoming_silence_button"),
                    ) {
                        Icon(
                            LinkpointIcons.Media.VolumeMuted,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(ViewerResourceBridge.stringResByName("social_voice_call_silence", "Silence")),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private val INCOMING_CALL_ACTION_HORIZONTAL_PADDING = 12.dp
private val INCOMING_CALL_ACTION_FIT_SLACK = 2.dp
private val INCOMING_CALL_ACTION_CHROME_WIDTH = 48.dp // 2 * 12dp horizontal padding + 18dp icon + 6dp spacer
private val INCOMING_CALL_ACTION_MIN_LABEL_WIDTH_AT_1X = 64.dp

/**
 * Responsive action container for [IncomingVoiceCallBanner] that keeps all actions on a single
 * equal-width row when every label fits without truncation, wraps `Silence` onto a balanced
 * second row while keeping `Accept` and `Decline` side by side on compact phones, and reflows
 * buttons onto separate full-width rows at extreme font scales (such as 2.0x).
 *
 * Implemented with standard [Layout] (never `BoxWithConstraints`) so `IntrinsicSize.Min` theme
 * containers such as LCARS `PanelSpineContainer` can measure safely.
 */
@Composable
private fun IncomingCallActionLayout(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 8.dp,
    verticalSpacing: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        if (measurables.isEmpty()) {
            return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        }

        val hGap = horizontalSpacing.roundToPx()
        val vGap = verticalSpacing.roundToPx()
        val fitSlackPx = INCOMING_CALL_ACTION_FIT_SLACK.roundToPx()
        val effectiveFontScale = fontScale.coerceAtLeast(1f)
        val minButtonWidthPx = (
            INCOMING_CALL_ACTION_CHROME_WIDTH + INCOMING_CALL_ACTION_MIN_LABEL_WIDTH_AT_1X * effectiveFontScale
            ).roundToPx()
        val hasBoundedWidth = constraints.hasBoundedWidth
        val availableWidth = constraints.maxWidth
        val requiredWidths = measurables.map { measurable ->
            maxOf(measurable.maxIntrinsicWidth(Constraints.Infinity) + fitSlackPx, minButtonWidthPx)
        }

        fun fitsEvenly(indices: List<Int>): Boolean {
            if (!hasBoundedWidth || indices.size <= 1) return true
            val totalGaps = hGap * (indices.size - 1)
            val slotWidth = (availableWidth - totalGaps) / indices.size
            if (slotWidth <= 0) return false
            return indices.all { index -> requiredWidths[index] <= slotWidth }
        }

        val rows: List<List<Int>> = when {
            !hasBoundedWidth -> listOf(measurables.indices.toList())

            measurables.size == 3 -> when {
                fitsEvenly(listOf(0, 1, 2)) -> listOf(listOf(0, 1, 2))
                fitsEvenly(listOf(0, 1)) -> listOf(listOf(0, 1), listOf(2))
                else -> listOf(listOf(0), listOf(1), listOf(2))
            }

            measurables.size == 2 -> when {
                fitsEvenly(listOf(0, 1)) -> listOf(listOf(0, 1))
                else -> listOf(listOf(0), listOf(1))
            }

            else -> buildList {
                var current = mutableListOf<Int>()
                for (i in measurables.indices) {
                    val candidate = current + i
                    if (current.isNotEmpty() && !fitsEvenly(candidate)) {
                        add(current)
                        current = mutableListOf(i)
                    } else {
                        current += i
                    }
                }
                if (current.isNotEmpty()) add(current)
            }
        }

        val measuredRows = rows.map { row ->
            val totalGaps = hGap * (row.size - 1)
            val baseSlotWidth = if (hasBoundedWidth) {
                (availableWidth - totalGaps).coerceAtLeast(0) / row.size
            } else {
                0
            }
            val remainder = if (hasBoundedWidth) {
                (availableWidth - totalGaps).coerceAtLeast(0) % row.size
            } else {
                0
            }
            row.mapIndexed { position, childIndex ->
                val childConstraints = if (hasBoundedWidth) {
                    val width = baseSlotWidth + if (position < remainder) 1 else 0
                    Constraints(
                        minWidth = width,
                        maxWidth = width,
                        minHeight = 0,
                        maxHeight = Constraints.Infinity,
                    )
                } else {
                    constraints.copy(minWidth = 0, minHeight = 0)
                }
                measurables[childIndex].measure(childConstraints)
            }
        }

        val rowHeights = measuredRows.map { row -> row.maxOfOrNull { it.height } ?: 0 }
        val totalHeight = (rowHeights.sum() + vGap * (measuredRows.size - 1))
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val totalWidth = if (hasBoundedWidth) {
            availableWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        } else {
            val widestRow = measuredRows.maxOfOrNull { row ->
                row.sumOf { it.width } + hGap * (row.size - 1)
            } ?: 0
            widestRow.coerceIn(constraints.minWidth, constraints.maxWidth)
        }

        layout(totalWidth, totalHeight) {
            var y = 0
            measuredRows.forEachIndexed { rowIndex, row ->
                val rowHeight = rowHeights[rowIndex]
                var x = 0
                row.forEach { placeable ->
                    val yOffset = (rowHeight - placeable.height) / 2
                    placeable.placeRelative(x = x, y = y + yOffset)
                    x += placeable.width + hGap
                }
                y += rowHeight + vGap
            }
        }
    }
}

/**
 * Accessible banner shown in [VoiceControlsSheet] when platform audio focus is suspended
 * (for example after another app takes audio focus), offering one-tap audio recovery
 * without altering microphone mute, listen-only, or moderator-mute state.
 */
@Composable
fun VoiceAudioFocusSuspendedBanner(
    onResumeAudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val resumeCd = stringResource(FeatureSocialR.string.social_voice_resume_audio_cd)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        borderColor = cs.tertiary,
        modifier = modifier
            .fillMaxWidth()
            .testTag("voice_audio_focus_suspended_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                ),
                vertical = LocalLinkpointDensity.current.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.linkpointPoliteStatus(),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.VolumeMuted,
                    contentDescription = null,
                    tint = contentCs.tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_voice_audio_paused_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                    Text(
                        text = stringResource(FeatureSocialR.string.social_voice_audio_paused_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
            ThemedButton(
                onClick = onResumeAudio,
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.tertiaryContainer,
                    contentColor = contentCs.onTertiaryContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = resumeCd }
                    .testTag("voice_resume_audio_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.VolumeOn,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = stringResource(FeatureSocialR.string.social_voice_action_resume_audio),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
