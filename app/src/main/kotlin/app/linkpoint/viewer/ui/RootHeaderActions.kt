package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import kotlinx.coroutines.launch

internal fun shouldCollapseHeaderActions(
    windowClass: LinkpointWindowClass,
): Boolean = windowClass.collapseHeaderActions

internal fun shouldCollapseHeaderActions(
    screenWidthDp: Int,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = classifyLinkpointWindowClass(
    widthDp = screenWidthDp.toFloat(),
    heightDp = 0f,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
).collapseHeaderActions

internal fun shouldFoldBalanceIntoOverflow(
    windowClass: LinkpointWindowClass,
    reservedLeadingWidthDp: Float = 0f,
): Boolean {
    val effectiveWidthDp = (windowClass.widthDp - reservedLeadingWidthDp.coerceAtLeast(0f)).coerceAtLeast(0f)
    return effectiveWidthDp < 360f ||
        (effectiveWidthDp < COMPACT_PHONE_MAX_WIDTH_DP && windowClass.effectiveFontScale > HEADER_COLLAPSE_FONT_SCALE_THRESHOLD)
}

internal fun shouldFoldBalanceIntoOverflow(
    screenWidthDp: Int,
    fontScale: Float = 1.0f,
    largeTypeEnabled: Boolean = false,
    reservedLeadingWidthDp: Float = 0f,
): Boolean = shouldFoldBalanceIntoOverflow(
    windowClass = classifyLinkpointWindowClass(
        widthDp = screenWidthDp.toFloat(),
        heightDp = 0f,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    ),
    reservedLeadingWidthDp = reservedLeadingWidthDp,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HeaderActionIcons(
    balance: String,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    host: ViewerHost? = null,
    snack: SnackbarHostState? = null,
    isUltraCompactWidth: Boolean = false,
    forceCollapseSecondary: Boolean = false,
    showBalance: Boolean = true,
    showAppearance: Boolean = true,
    compactDesktop: Boolean = false,
    reservedLeadingWidthDp: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val coroutineScope = rememberCoroutineScope()
    val resolvedSnack = snack ?: LocalSnackbarHostState.current
    val windowClass = currentLinkpointWindowClass()
    val clampedHeaderWidthDp = LocalShellTopBarMaxWidthDp.current
    val effectiveWindowClass = if (clampedHeaderWidthDp != null && clampedHeaderWidthDp.value < windowClass.widthDp) {
        classifyLinkpointWindowClass(
            widthDp = clampedHeaderWidthDp.value,
            heightDp = windowClass.heightDp,
            fontScale = windowClass.effectiveFontScale,
        )
    } else {
        windowClass
    }
    val foldBalanceIntoOverflow =
        isUltraCompactWidth || shouldFoldBalanceIntoOverflow(
            windowClass = effectiveWindowClass,
            reservedLeadingWidthDp = reservedLeadingWidthDp.value,
        )
    val collapseSecondary =
        forceCollapseSecondary ||
            shouldCollapseHeaderActions(effectiveWindowClass) ||
            foldBalanceIntoOverflow
    val actionMinSize = if (compactDesktop) 32.dp else 48.dp
    val presenceStatus =
        if (host != null) {
            host.session.presenceConfig
                .collectAsStateWithLifecycle()
                .value.status
        } else {
            PresenceStatus.ONLINE
        }
    val isConnected =
        if (host != null) {
            host.session.state
                .collectAsStateWithLifecycle()
                .value == ConnectionState.CONNECTED
        } else {
            false
        }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val reportDisconnected: (String) -> Unit = { msg ->
        val _ = coroutineScope.launch {
            val _ = resolvedSnack?.showSnackbar(msg)
        }
    }
    val presenceDotColor =
        when (presenceStatus) {
            PresenceStatus.ONLINE -> cs.primary
            PresenceStatus.AWAY -> cs.tertiary
            PresenceStatus.BUSY -> cs.error
        }
    val presenceStatusLabel = presenceStatus.localizedLabel()
    var showAccountHub by rememberSaveable { mutableStateOf(false) }
    var showAltSwitcher by rememberSaveable { mutableStateOf(false) }
    var showPresenceDialog by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    var showVoiceControls by rememberSaveable { mutableStateOf(false) }
    val companionAlts =
        if (host != null) {
            host.companionAlts.collectAsStateWithLifecycle().value
        } else {
            emptyList()
        }
    val companionUnreadCount = companionAlts.sumOf { it.unreadCount }
    val showAltMonitor =
        if (host != null) {
            host.altMonitorSheetOpen.collectAsStateWithLifecycle().value
        } else {
            false
        }
    val rootContext = LocalContext.current
    val effectiveOnOpenSettings = onOpenSettings ?: host?.let { activeHost -> { activeHost.openSettingsRequested.value = true } }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides actionMinSize) {
        // Anchor 0: Global Master Audio Mute toggle (first header action across all NavChrome shells)
        if (host != null) {
            val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
            MasterAudioMuteButton(
                muted = audioSettings.masterMuted,
                onToggle = host::toggleMasterMute,
                minSize = actionMinSize,
                modifier =
                Modifier
                    .padding(end = 2.dp)
                    .testTag("topbar_master_mute_button"),
            )
            val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
            if (pocketModeEnabled) {
                PocketModeHeaderPill(
                    compact = collapseSecondary,
                    onClick = {
                        host.setPocketModeEnabled(false)
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
            val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
            if (privacyShield.isActive) {
                val recordingLockedMessage = stringResource(R.string.privacy_shield_topbar_recording_locked_snackbar)
                PrivacyShieldHeaderPill(
                    privacyShield = privacyShield,
                    compact = collapseSecondary,
                    onClick = {
                        when (
                            PrivacyShieldPolicy.handleHeaderPillTap(privacyShield) {
                                host.setPrivacyShieldManualEnabled(false)
                            }
                        ) {
                            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE -> {
                                val _ = coroutineScope.launch {
                                    val _ = resolvedSnack?.showSnackbar(recordingLockedMessage)
                                }
                            }

                            PrivacyShieldPolicy.HeaderTapOutcome.DISABLED_MANUAL,
                            PrivacyShieldPolicy.HeaderTapOutcome.NO_OP,
                            -> Unit
                        }
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
        }

        var voiceStatusLabel: String? = null
        var voiceIcon = LinkpointIcons.Comms.VoiceSpeaking
        if (host != null) {
            val voice = host.session.voice
            val voiceState by voice.state.collectAsStateWithLifecycle()
            val voiceParticipants by voice.participants.collectAsStateWithLifecycle()
            val voiceMicMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
            val voiceListenOnly by voice.listenOnly.collectAsStateWithLifecycle()
            val voiceModeratorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
            val voicePttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
            val voicePttActive by voice.pttActive.collectAsStateWithLifecycle()
            val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
            val activeSpeakers = voiceParticipants.values.count { it.speaking }
            val resolvedLabel = when (voiceState) {
                VoiceSessionState.IDLE, VoiceSessionState.CLOSED ->
                    stringResource(R.string.social_voice_pill_idle)

                VoiceSessionState.CONNECTING ->
                    stringResource(R.string.social_voice_pill_joining)

                VoiceSessionState.CLOSING ->
                    stringResource(R.string.social_voice_pill_leaving)

                VoiceSessionState.FAILED ->
                    stringResource(R.string.social_voice_pill_error)

                VoiceSessionState.CONNECTED -> when {
                    !activeCallLabel.isNullOrBlank() -> activeCallLabel.orEmpty()
                    voiceModeratorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
                    voiceListenOnly -> stringResource(R.string.social_voice_pill_listen_only)
                    voicePttEnabled && !voicePttActive -> stringResource(R.string.social_voice_pill_ptt)
                    activeSpeakers > 0 -> stringResource(R.string.social_voice_pill_live_count, activeSpeakers)
                    voiceMicMuted -> stringResource(R.string.social_voice_pill_muted)
                    else -> stringResource(R.string.social_voice_pill_live)
                }
            }
            voiceStatusLabel = resolvedLabel
            voiceIcon = when (voiceState) {
                VoiceSessionState.CONNECTED -> when {
                    !activeCallLabel.isNullOrBlank() -> LinkpointIcons.Comms.VoiceCall

                    voiceMicMuted || voiceListenOnly || voiceModeratorMuted ||
                        (voicePttEnabled && !voicePttActive) -> LinkpointIcons.Media.VoiceMicOff

                    else -> LinkpointIcons.Media.VoiceMic
                }

                VoiceSessionState.CONNECTING -> LinkpointIcons.Media.AudioEqualizer

                else -> LinkpointIcons.Comms.VoiceSpeaking
            }
            if (!collapseSecondary) {
                val voiceIsLive = voiceState == VoiceSessionState.CONNECTED &&
                    !voiceMicMuted && !voiceListenOnly && !voiceModeratorMuted &&
                    (!voicePttEnabled || voicePttActive)
                val voiceIsFailed = voiceState == VoiceSessionState.FAILED
                val voiceCd = stringResource(R.string.shell_root_voice_status_cd)
                val voiceContainerColor = when {
                    voiceIsLive -> cs.primaryContainer
                    voiceIsFailed -> cs.errorContainer
                    else -> cs.surface
                }
                val voiceBorderColor = when {
                    voiceIsLive -> cs.primary
                    voiceIsFailed -> cs.error
                    else -> cs.outlineVariant
                }
                val voiceIconTint = when {
                    voiceIsLive -> cs.onPrimaryContainer
                    voiceIsFailed -> cs.onErrorContainer
                    else -> cs.onSurfaceVariant
                }
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                val voiceShape = look.buttonShape
                val voiceInteractionSource = remember { MutableInteractionSource() }
                val isRetroBevel = look.usesRetroBevelChrome()
                val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
                val voiceBevelPolarity = rememberRetroBevelPolarity(
                    look = look,
                    interactionSource = voiceInteractionSource,
                    selectedOrChecked = voiceIsLive,
                )
                val isSkeuomorphPressed = if (isSkeuomorphBevel) {
                    voiceInteractionSource.collectIsPressedAsState().value
                } else {
                    false
                }
                CompositionLocalProvider(LocalFocusRingShape provides voiceShape) {
                    Box(
                        modifier =
                        Modifier
                            .padding(end = 2.dp)
                            .defaultMinSize(minWidth = actionMinSize, minHeight = actionMinSize)
                            .minimumInteractiveComponentSize()
                            .clip(voiceShape)
                            .background(voiceContainerColor, voiceShape)
                            .then(
                                when {
                                    isRetroBevel -> Modifier.retroBevelChrome(
                                        look = look,
                                        polarity = voiceBevelPolarity,
                                    )

                                    isSkeuomorphBevel -> Modifier.roundedTactileBevel(
                                        cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                                        raised = !(voiceIsLive || isSkeuomorphPressed),
                                        drawRim = true,
                                        rimColor = voiceBorderColor,
                                    )

                                    else -> Modifier.themedBorder(
                                        border = look.borderStroke(voiceBorderColor),
                                        shape = voiceShape,
                                    )
                                },
                            )
                            .audioClickable(
                                interactionSource = voiceInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                sound = null,
                                onClick = { showVoiceControls = true },
                            ).semantics(mergeDescendants = true) {
                                contentDescription = voiceCd
                                stateDescription = resolvedLabel
                            }.testTag("topbar_voice_status_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = voiceIcon,
                            contentDescription = null,
                            tint = voiceIconTint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        // Anchor 1: Compact L$ Balance pill (folded into overflow below 360dp or on compact viewports at large font scales)
        if (showBalance && !foldBalanceIntoOverflow) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = lp.hudScrim,
                borderColor = cs.primary,
                modifier = Modifier
                    .padding(end = 2.dp)
                    .minimumInteractiveComponentSize()
                    .clip(MaterialTheme.shapes.extraLarge)
                    .audioClickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.shell_root_refresh_balance),
                        sound = null,
                        onClick = onOpenBalance,
                    ).testTag("topbar_balance_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = balance,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Anchor 1a: Active Companion Alts badge (visible when 1-2 headless alts are online)
        if (host != null && companionAlts.isNotEmpty() && !collapseSecondary) {
            CompanionAltMonitorBadge(
                activeCount = companionAlts.size,
                unreadCount = companionUnreadCount,
                onOpen = { host.openAltMonitorSheet() },
            )
        }

        if (collapseSecondary) {
            val unreadCount =
                if (host != null) {
                    host.session.unreadNotificationCount
                        .collectAsStateWithLifecycle()
                        .value
                } else {
                    0
                }
            val teleportHistory =
                host
                    ?.session
                    ?.teleportHistory
                    ?.collectAsStateWithLifecycle()
                    ?.value
            val voiceMenuLabel =
                voiceStatusLabel?.let { stringResource(R.string.shell_root_voice_menu_item, it) }
            val overflowActions =
                buildList {
                    if (showBalance && foldBalanceIntoOverflow) {
                        add(
                            OverflowMenuAction(
                                label = balance,
                                icon = LinkpointIcons.System.Wallet,
                                onClick = onOpenBalance,
                                testTag = "topbar_balance_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null && voiceMenuLabel != null) {
                        add(
                            OverflowMenuAction(
                                label = voiceMenuLabel,
                                icon = voiceIcon,
                                onClick = { showVoiceControls = true },
                                testTag = "topbar_voice_status_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null && companionAlts.isNotEmpty()) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.alt_monitor_topbar_badge, companionAlts.size),
                                icon = LinkpointIcons.Nav.FriendsGroups,
                                onClick = { host.openAltMonitorSheet() },
                                testTag = "topbar_alt_monitor_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null) {
                        val pocketModeActive by host.pocketModeEnabled.collectAsStateWithLifecycle()
                        add(
                            OverflowMenuAction(
                                label = stringResource(
                                    if (pocketModeActive) {
                                        R.string.pocket_mode_menu_disable
                                    } else {
                                        R.string.pocket_mode_menu_enable
                                    },
                                ),
                                icon = LinkpointIcons.Inventory.Object,
                                onClick = {
                                    val _ = host.togglePocketMode()
                                },
                                testTag = "topbar_pocket_mode_menu_item",
                            ),
                        )
                    }
                    if (host != null) {
                        add(
                            OverflowMenuAction(
                                label = topBarNotificationsLabel(unreadCount),
                                icon = LinkpointIcons.Comms.Notifications,
                                onClick = host::openNotificationDrawer,
                                testTag = "topbar_notifications_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (showAppearance) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_root_theme_and_layout),
                                icon = LinkpointIcons.System.ThemeStudio,
                                onClick = onOpenAppearance,
                                testTag = "topbar_appearance_button",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (effectiveOnOpenSettings != null) {
                        add(buildHeaderOverflowSettingsAction(effectiveOnOpenSettings))
                    }
                    add(
                        OverflowMenuAction(
                            label = stringResource(R.string.shell_topbar_account_hub, presenceStatusLabel),
                            icon = LinkpointIcons.Avatar.AccountCircle,
                            onClick = { showAccountHub = true },
                            testTag = "topbar_account_hub_button",
                            playInteractionSound = false,
                        ),
                    )
                    if (host != null && teleportHistory != null && teleportHistory.canGoBack) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_topbar_teleport_back),
                                icon = LinkpointIcons.Nav.Back,
                                enabled = isConnected,
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportBack()
                                    }
                                },
                                testTag = "topbar_overflow_tp_back",
                            ),
                        )
                    }
                    if (host != null && teleportHistory != null && teleportHistory.canGoForward) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_topbar_teleport_forward),
                                icon = LinkpointIcons.Nav.Forward,
                                enabled = isConnected,
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportForward()
                                    }
                                },
                                testTag = "topbar_overflow_tp_forward",
                            ),
                        )
                    }
                }
            ThemedOverflowActionMenu(
                actions = overflowActions,
                contentDescription = stringResource(R.string.inventory_preview_more_actions),
                triggerTestTag = "topbar_more_actions_button",
                triggerMinSize = actionMinSize,
            )
        } else {
            // Anchor 1b: Notification Center Bell with unread badge across all shells
            if (host != null) {
                NotificationBellButton(
                    host = host,
                    onClick = host::openNotificationDrawer,
                    minSize = actionMinSize,
                )
            }

            // Anchor 2: Theme & Layout selector
            if (showAppearance) {
                ThemedIconButton(
                    onClick = onOpenAppearance,
                    minSize = actionMinSize,
                    playInteractionSound = false,
                    modifier = Modifier.testTag("topbar_appearance_button").minimumInteractiveComponentSize(),
                ) {
                    Icon(LinkpointIcons.System.ThemeStudio, contentDescription = stringResource(R.string.shell_root_theme_and_layout))
                }
            }

            // Anchor 3: Unified Account Hub (Avatar + Presence dot -> Profile, Presence, TP History, Alts, Log Out)
            ThemedIconButton(
                onClick = { showAccountHub = true },
                minSize = actionMinSize,
                playInteractionSound = false,
                modifier =
                Modifier
                    .testTag("topbar_account_hub_button")
                    .minimumInteractiveComponentSize(),
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.AccountCircle,
                        contentDescription = stringResource(R.string.shell_root_account_menu, presenceStatusLabel),
                    )
                    val presenceDotShape = LocalLinkpointLook.current.badgeShape
                    Box(
                        modifier =
                        Modifier
                            .size(9.dp)
                            .clip(presenceDotShape)
                            .background(presenceDotColor)
                            .themedBorder(
                                color = cs.surface,
                                width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                                shape = presenceDotShape,
                            ),
                    )
                }
            }
        }
    }

    if (showAccountHub) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showAccountHub = false },
            sheetState = sheetState,
            paneTitleText = host?.activeAccountLabel() ?: stringResource(R.string.notif_fallback_resident),
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("account_hub_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                // Resident Header
                val residentName = host?.activeAccountLabel() ?: stringResource(R.string.notif_fallback_resident)
                val gridLabel =
                    if (host != null) {
                        val customGrids by host.customGrids.collectAsStateWithLifecycle()
                        Grid.byKey(host.prefs.gridKey, customGrids).label
                    } else {
                        "—"
                    }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.AccountCircle,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(38.dp),
                        )
                        val sheetDotShape = LocalLinkpointLook.current.badgeShape
                        Box(
                            modifier =
                            Modifier
                                .size(11.dp)
                                .clip(sheetDotShape)
                                .background(presenceDotColor)
                                .themedBorder(
                                    color = cs.surfaceContainerLow,
                                    width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                                    shape = sheetDotShape,
                                ),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = residentName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.linkpointHeading(),
                        )
                        Text(
                            text = "$gridLabel · $presenceStatusLabel · $balance",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = {
                            showAccountHub = false
                            onOpenMyProfile()
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("topbar_my_profile_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Text(stringResource(R.string.shell_root_my_profile))
                    }
                }

                // Presence Quick-Switch Strip
                if (host != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ThemedSectionTitle(stringResource(R.string.automation_step_presence))
                        ThemedButton(
                            onClick = {
                                showAccountHub = false
                                showPresenceDialog = true
                            },
                            modifier = Modifier.testTag("account_hub_autoreply_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(R.string.shell_root_auto_reply))
                        }
                    }
                    FlowRow(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        PresenceStatus.entries.forEach { st ->
                            ThemedChip(
                                label = st.localizedShortLabel(),
                                icon = st.icon(),
                                selected = presenceStatus == st,
                                role = Role.RadioButton,
                                onClick = { host.setPresenceStatus(st) },
                                modifier = Modifier.testTag("account_hub_presence_${st.name.lowercase()}"),
                            )
                        }
                    }

                    // Pocket 3D-Off quick toggle (<= 2 taps from any foreground tab)
                    val accountHubPocketMode by host.pocketModeEnabled.collectAsStateWithLifecycle()
                    ThemedSwitchRow(
                        title = stringResource(R.string.pocket_mode_quick_prefs_title),
                        summary = stringResource(R.string.pocket_mode_quick_prefs_summary),
                        checked = accountHubPocketMode,
                        onCheckedChange = host::setPocketModeEnabled,
                        modifier = Modifier.testTag("account_hub_pocket_mode_switch"),
                    )

                    // Teleport History (only shown when Back/Forward is available)
                    val teleportHistory by host.session.teleportHistory.collectAsStateWithLifecycle()
                    if (teleportHistory.canGoBack || teleportHistory.canGoForward) {
                        ThemedSectionTitle(stringResource(R.string.shell_root_teleport_history))
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = 8.dp,
                            verticalSpacing = 8.dp,
                        ) {
                            ThemedButton(
                                onClick = {
                                    showAccountHub = false
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportBack()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoBack,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("topbar_teleport_back_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(
                                    LinkpointIcons.Nav.Back,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.shell_root_tp_back))
                            }
                            ThemedButton(
                                onClick = {
                                    showAccountHub = false
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportForward()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoForward,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("topbar_teleport_forward_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.shell_root_tp_forward))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Icon(
                                    LinkpointIcons.Nav.Forward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    // Switch Alt & Quick Actions
                    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
                    ThemedSurface(
                        shape = MaterialTheme.shapes.medium,
                        containerColor = cs.hudOverlaySurface(LocalLinkpointLook.current),
                        border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SafeListItem(
                                leadingContent = {
                                    Icon(
                                        LinkpointIcons.Avatar.AccountCircle,
                                        contentDescription = null,
                                        tint = cs.primary,
                                    )
                                },
                                headlineContent = { Text(stringResource(R.string.shell_root_switch_alt_account)) },
                                supportingContent = {
                                    Text(
                                        if (savedAccounts.size > 1) {
                                            pluralStringResource(
                                                R.plurals.shell_root_saved_accounts_ready,
                                                savedAccounts.size,
                                                savedAccounts.size,
                                            )
                                        } else {
                                            stringResource(R.string.shell_root_manage_saved_accounts)
                                        },
                                    )
                                },
                                modifier =
                                Modifier
                                    .audioClickable(role = Role.Button) {
                                        showAccountHub = false
                                        showAltSwitcher = true
                                    }.testTag("topbar_alt_switcher_button"),
                            )
                            if (companionAlts.isNotEmpty()) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                SafeListItem(
                                    leadingContent = {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.FriendsGroups,
                                            contentDescription = null,
                                            tint = cs.primary,
                                        )
                                    },
                                    headlineContent = { Text(stringResource(R.string.alt_monitor_title)) },
                                    supportingContent = {
                                        Text(
                                            stringResource(R.string.alt_monitor_topbar_badge_cd),
                                        )
                                    },
                                    modifier =
                                    Modifier
                                        .audioClickable(role = Role.Button) {
                                            showAccountHub = false
                                            host.openAltMonitorSheet()
                                        }.testTag("account_hub_alt_monitor_button"),
                                )
                            }
                        }
                    }
                }

                if (effectiveOnOpenSettings != null) {
                    AccountHubSettingsRecoveryCard(
                        onClick = {
                            showAccountHub = false
                            effectiveOnOpenSettings()
                        },
                    )
                }

                ThemedHorizontalDivider()

                // Separated safe Log Out footer (never accidentally tapped next to Theme)
                ThemedButton(
                    onClick = {
                        showAccountHub = false
                        showLogoutConfirm = true
                    },
                    border = LocalLinkpointLook.current.borderStroke(cs.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("topbar_logout_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.System.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(R.string.shell_root_log_out))
                }
            }
        }
    }

    if (showLogoutConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.shell_root_confirm_logout_title),
            message = stringResource(R.string.shell_root_confirm_logout_message),
            confirmLabel = stringResource(R.string.shell_root_log_out),
            onConfirm = {
                showLogoutConfirm = false
                onLogout()
            },
            onDismiss = { showLogoutConfirm = false },
            confirmTestTag = "topbar_logout_confirm",
        )
    }

    if (host != null && showAltSwitcher) {
        AltAccountSwitcherDialog(
            host = host,
            onOpenPresenceSettings = { showPresenceDialog = true },
            onDismiss = { showAltSwitcher = false },
        )
    }
    if (host != null && showAltMonitor) {
        val biometricUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
        AltMonitorBottomSheet(
            host = host,
            onManageAlts = { showAltSwitcher = true },
            onPromoteAlt = { profile ->
                val hasSavedPwd = host.prefs.hasSavedPassword(profile.gridKey, profile.residentName)
                val decision = BiometricGatePolicy.evaluateSavedAccountGate(
                    enabled = biometricUnlockEnabled,
                    hasSavedCredential = hasSavedPwd,
                    capability = BiometricGate.capability(rootContext),
                )
                when (decision) {
                    GateDecision.AllowDirectly,
                    is GateDecision.FallbackUnavailable,
                    -> host.promoteCompanionToPrimary(profile)

                    GateDecision.RequirePrompt -> {
                        BiometricGate.authenticate(
                            context = rootContext,
                            title = rootContext.getString(R.string.social_alt_switch_biometric_title),
                            subtitle = rootContext.getString(
                                R.string.social_alt_switch_biometric_subtitle,
                                profile.residentName,
                            ),
                        ) { authResult ->
                            when (authResult) {
                                BiometricAuthResult.Succeeded,
                                is BiometricAuthResult.NotAvailable,
                                -> host.promoteCompanionToPrimary(profile)

                                BiometricAuthResult.Cancelled,
                                is BiometricAuthResult.Failed,
                                -> Unit
                            }
                        }
                    }
                }
            },
            onReconnectAlt = { profile, onResult ->
                val hasSavedPwd = host.prefs.hasSavedPassword(profile.gridKey, profile.residentName)
                val decision = BiometricGatePolicy.evaluateSavedAccountGate(
                    enabled = biometricUnlockEnabled,
                    hasSavedCredential = hasSavedPwd,
                    capability = BiometricGate.capability(rootContext),
                )
                when (decision) {
                    GateDecision.AllowDirectly,
                    is GateDecision.FallbackUnavailable,
                    -> onResult(host.reconnectCompanionAccount(profile))

                    GateDecision.RequirePrompt -> {
                        BiometricGate.authenticate(
                            context = rootContext,
                            title = rootContext.getString(R.string.social_alt_switch_biometric_title),
                            subtitle = rootContext.getString(
                                R.string.social_alt_switch_biometric_subtitle,
                                profile.residentName,
                            ),
                        ) { authResult ->
                            when (authResult) {
                                BiometricAuthResult.Succeeded,
                                is BiometricAuthResult.NotAvailable,
                                -> onResult(host.reconnectCompanionAccount(profile))

                                BiometricAuthResult.Cancelled,
                                is BiometricAuthResult.Failed,
                                -> Unit
                            }
                        }
                    }
                }
            },
            onDismiss = host::closeAltMonitorSheet,
        )
    }
    if (host != null && showPresenceDialog) {
        PresenceSettingsDialog(
            host = host,
            onDismiss = { showPresenceDialog = false },
        )
    }
    if (host != null && showVoiceControls) {
        val voiceSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showVoiceControls = false },
            paneTitleText = stringResource(R.string.social_voice_title),
            sheetState = voiceSheetState,
            delegateHeaderFocus = true,
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("topbar_voice_controls_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            Box(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                    .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
            ) {
                VoiceControlsSheet(
                    host = host,
                    onClose = { showVoiceControls = false },
                )
            }
        }
    }
}

@Composable
private fun topBarNotificationsLabel(unreadCount: Int): String = if (unreadCount > 0) {
    stringResource(R.string.shell_topbar_notifications_count, unreadCount)
} else {
    stringResource(R.string.shell_notification_center_notifications)
}

@Composable
internal fun HeaderActionIcons(
    state: ShellChromeState,
    forceCollapseSecondary: Boolean = false,
    showBalance: Boolean = true,
    showAppearance: Boolean = true,
    compactDesktop: Boolean = false,
    reservedLeadingWidthDp: Dp = 0.dp,
) {
    HeaderActionIcons(
        balance = state.balance,
        onOpenBalance = state.onOpenBalance,
        onOpenMyProfile = state.onOpenMyProfile,
        onOpenAppearance = state.onOpenAppearance,
        onLogout = state.onLogout,
        onOpenSettings = state.onOpenSettings,
        host = state.host,
        snack = state.snack,
        isUltraCompactWidth = state.isUltraCompactWidth,
        forceCollapseSecondary = forceCollapseSecondary,
        showBalance = showBalance,
        showAppearance = showAppearance,
        compactDesktop = compactDesktop,
        reservedLeadingWidthDp = reservedLeadingWidthDp,
    )
}

/**
 * Returns true when the shell should suppress the top [SubViewBarHost] because the active screen
 * or compact Pip-Boy shell docks sub-view tabs in the bottom thumb zone (for example, Pip-Boy
 * Inventory owns [PipBoyInventoryThumbTabs] across compact and wide layouts, and Pip-Boy live
 * shell screens dock [SubViewBarHost] above `shell_pipboy_bottom_dock` only when neither a left
 * start rail nor a split-cockpit pane is active).
 */
internal fun shouldSuppressTopSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean = false,
    inSplitPane: Boolean = false,
): Boolean {
    if (navChrome != NavChrome.PIP_BOY || screenKey == null) return false
    if (screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY) return true
    return !useStartRail && !inSplitPane && ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)
}

/**
 * Returns true when the shell should dock a shared bottom [SubViewBarHost] directly above
 * `shell_pipboy_bottom_dock` in compact Pip-Boy mode (when neither a start rail nor a split pane
 * is active). Excludes [ScreenSubViewRegistry.SCREEN_INVENTORY] because Pip-Boy Inventory renders
 * its own [PipBoyInventoryThumbTabs] bar.
 */
internal fun shouldDockBottomSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
): Boolean = navChrome == NavChrome.PIP_BOY &&
    !useStartRail &&
    !inSplitPane &&
    screenKey != null &&
    screenKey != ScreenSubViewRegistry.SCREEN_INVENTORY &&
    ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)

/**
 * Resolved sub-view state shared by [LcarsSplitFrameShell] and [SubViewBarHost] so Marketplace
 * grid gating, unread chat/inbox badges, and local-chat read synchronization stay in parity.
 */
@Immutable
internal data class ResolvedSubViewState(
    val screenKey: String,
    val entries: List<SubViewEntry>,
    val selectedId: String,
    val badgeCounts: Map<String, Int>,
    val onSelect: (String) -> Unit,
) {
    fun badgeCount(entry: SubViewEntry): Int = badgeCounts[entry.id] ?: 0
}

@Composable
internal fun rememberResolvedSubViewState(
    host: ViewerHost,
    screenKey: String?,
): ResolvedSubViewState? {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return null
    val subEntries = remember(screenKey) { host.subViews.entriesFor(screenKey) }
    if (subEntries.isEmpty()) return null

    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubId = subViewSelections[screenKey] ?: subEntries.first().id
    val isChat = screenKey == ScreenSubViewRegistry.SCREEN_CHAT
    val isInventory = screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY
    val gridProfile = if (isInventory) {
        host.session.gridCapabilityProfile.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val hideMarketplaceTab = isInventory &&
        (
            gridProfile?.platform == app.linkpoint.core.net.GridPlatform.LOCAL ||
                gridProfile?.platform == app.linkpoint.core.net.GridPlatform.OPENSIM
            )
    val visibleSubEntries = remember(subEntries, hideMarketplaceTab) {
        if (hideMarketplaceTab) subEntries.filterNot { it.id == "marketplace" } else subEntries
    }
    if (visibleSubEntries.isEmpty()) return null
    LaunchedEffect(screenKey, hideMarketplaceTab, activeSubId) {
        if (hideMarketplaceTab && activeSubId == "marketplace") {
            host.inventoryNavigation.selectTab("all", recordHistory = false)
        }
    }
    val effectiveActiveSubId = if (hideMarketplaceTab && activeSubId == "marketplace") {
        visibleSubEntries.first().id
    } else {
        activeSubId
    }
    val unreadLocal: Int
    val unreadImTotal: Int
    val unreadGroupTotal: Int
    if (isChat) {
        val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
        val unreadNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
        unreadLocal = chatUnread.localCount
        unreadImTotal = chatUnread.messagesTotal
        unreadGroupTotal = chatUnread.groupTotal + unreadNotices
    } else {
        unreadLocal = 0
        unreadImTotal = 0
        unreadGroupTotal = 0
    }
    val inventoryInboxCount = if (isInventory) {
        val inv by host.session.inventory.collectAsStateWithLifecycle()
        inv.receivedItemsFolderId()?.let { inv.items[it]?.size ?: 0 } ?: 0
    } else {
        0
    }
    val badgeCounts = remember(
        screenKey,
        visibleSubEntries,
        unreadLocal,
        unreadImTotal,
        unreadGroupTotal,
        inventoryInboxCount,
    ) {
        when (screenKey) {
            ScreenSubViewRegistry.SCREEN_CHAT -> visibleSubEntries.associate { entry ->
                entry.id to when (entry.id) {
                    "local" -> unreadLocal
                    "im" -> unreadImTotal
                    else -> unreadGroupTotal
                }
            }

            ScreenSubViewRegistry.SCREEN_INVENTORY -> mapOf("inbox" to inventoryInboxCount)

            else -> emptyMap()
        }
    }
    val onSelect: (String) -> Unit = remember(host, screenKey, isChat, isInventory) {
        { selected ->
            if (isInventory) {
                host.inventoryNavigation.selectTab(selected)
            } else {
                host.subViews.select(screenKey, selected)
            }
            if (isChat && selected == "local") {
                host.session.markLocalChatRead()
            }
        }
    }
    return ResolvedSubViewState(
        screenKey = screenKey,
        entries = visibleSubEntries,
        selectedId = effectiveActiveSubId,
        badgeCounts = badgeCounts,
        onSelect = onSelect,
    )
}

/**
 * Tracks the distance in [Dp] from the logical leading edge of the root window (physical left in
 * LTR, physical right in RTL) to this container's logical leading edge, reporting updates via
 * [onOffsetChanged].
 */
@Composable
internal fun Modifier.trackLeadingWindowOffset(
    onOffsetChanged: (Dp) -> Unit,
): Modifier {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    return this.onGloballyPositioned { coords ->
        val originX = coords.positionInRoot().x
        val leadingOffsetPx = if (layoutDirection == LayoutDirection.Rtl) {
            val rootWidthPx = coords.findRootCoordinates().size.width.toFloat()
            (rootWidthPx - (originX + coords.size.width)).coerceAtLeast(0f)
        } else {
            originX.coerceAtLeast(0f)
        }
        onOffsetChanged(with(density) { leadingOffsetPx.toDp() })
    }
}

/**
 * Resolves the maximum width in [Dp] for shell-hosted [SubViewBarHost] chrome in BOOK posture
 * using [rememberBookLeadingPaneWidthDp] and [resolveBookLeadingPaneCanopyMaxWidth], subtracting
 * any active start rail (or leading safe-area offset) so interactive tabs never cross the vertical
 * hinge. Returns `null` on flat, tabletop, or non-separating viewports.
 */
@Composable
internal fun rememberSubViewBarBookMaxWidthDp(
    useStartRail: Boolean,
    leadingOffsetDp: Dp? = null,
): Dp? {
    val windowWidthDp = rememberWindowWidthDp()
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
        ?: return null
    val fallbackRailWidthDp = rememberAdaptiveRailWidth(
        resolvePackRailBaseWidth(LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key)),
    )
    return resolveBookLeadingPaneCanopyMaxWidth(
        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
        useStartRail = useStartRail,
        startRailWidthDp = leadingOffsetDp ?: fallbackRailWidthDp,
        horizontalPadding = if (!useStartRail) leadingOffsetDp ?: 0.dp else 0.dp,
    )
}

/**
 * Shared segmented sub-view bar host used by both the main shell and [AdaptiveSplitCockpitPane].
 * Only renders when [screenKey] is in [ScreenSubViewRegistry.LIVE_SHELL_SCREENS] so screens with
 * local tabs or single-list layouts never display inert or duplicate bars.
 */
@Composable
internal fun SubViewBarHost(
    host: ViewerHost,
    screenKey: String?,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = true,
    bookMaxWidthDp: Dp? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current == screenKey
    if (hideOnLcars && isHostedByLcarsRail) return
    val resolved = rememberResolvedSubViewState(host = host, screenKey = screenKey) ?: return

    val clampedModifier = if (bookMaxWidthDp != null) {
        modifier.widthIn(max = bookMaxWidthDp)
    } else {
        modifier
    }
    val effectiveAvailableWidth = bookMaxWidthDp
        ?: LocalCompactNavBarAvailableWidth.current
        ?: rememberWindowWidthDp()
    val effectiveTrailingContent: (@Composable RowScope.() -> Unit)? = when {
        trailingContent != null -> trailingContent

        screenKey == ScreenSubViewRegistry.SCREEN_CHAT -> {
            {
                ChatSubViewTrailingActions(
                    host = host,
                    activeSubView = resolved.selectedId,
                    availableWidth = effectiveAvailableWidth,
                )
            }
        }

        else -> null
    }
    val renderBar: @Composable () -> Unit = {
        ThemedSegmentedSubViewBar(
            entries = resolved.entries,
            selectedId = resolved.selectedId,
            onSelect = resolved.onSelect,
            modifier = clampedModifier,
            hideOnLcars = hideOnLcars && isHostedByLcarsRail,
            labelProvider = { entry ->
                entry.labelRes?.let { stringResource(it) } ?: entry.label
            },
            badgeCountProvider = resolved::badgeCount,
            badgeTagProvider = { entry ->
                when (screenKey) {
                    ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                        "local" -> "chat_tab_local_badge"
                        "im" -> "chat_tab_messages_badge"
                        else -> "chat_tab_groups_badge"
                    }

                    ScreenSubViewRegistry.SCREEN_INVENTORY -> if (entry.id == "inbox") {
                        "inventory_tab_inbox_badge"
                    } else {
                        null
                    }

                    else -> null
                }
            },
            testTagProvider = { entry ->
                when (screenKey) {
                    ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                        "local" -> "chat_tab_local"
                        "im" -> "chat_tab_messages"
                        else -> "chat_tab_groups"
                    }

                    ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_CONTACTS -> "contacts_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_INVENTORY -> "inventory_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_${entry.id}"

                    ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entry.id) {
                        "outfits" -> "outfits_tab_outfits"
                        "saved" -> "outfits_tab_saved"
                        "starters" -> "outfits_tab_starters"
                        else -> "outfits_tab_appearance"
                    }

                    else -> "subview_tab_${screenKey.lowercase()}_${entry.id}"
                }
            },
            trailingContent = effectiveTrailingContent,
        )
    }
    if (bookMaxWidthDp != null) {
        CompositionLocalProvider(LocalCompactNavBarAvailableWidth provides bookMaxWidthDp) {
            renderBar()
        }
    } else {
        renderBar()
    }
}

/**
 * Resolves the canonical [ScreenSubViewRegistry] key for the active navigation destination,
 * shared between the LCARS spine rail and the unified shell-hosted [ThemedSegmentedSubViewBar].
 */
internal fun resolveSubViewKey(
    destination: NavDestination,
    activeMoreSubscreen: String?,
    activeWorldToolName: String?,
    activePeopleHubTab: String? = null,
): String? = when (destination) {
    NavDestination.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    // PeopleHubScreen anchors its parent section tabs at the top and each child sub-screen
    // (Friends, Nearby, Groups, Contacts) hosts its own secondary filter strip directly beneath them.
    NavDestination.FRIENDS -> null

    NavDestination.RADAR -> ScreenSubViewRegistry.SCREEN_RADAR

    NavDestination.GROUPS -> ScreenSubViewRegistry.SCREEN_GROUPS

    NavDestination.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    // Self-managed 3D overlays (SCREEN_WORLD, SCREEN_BUILD) own their in-viewport chrome
    // and are explicitly excluded from persistent shell and spine sub-view bars.
    NavDestination.WORLD -> null

    NavDestination.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

    NavDestination.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    NavDestination.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    NavDestination.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    NavDestination.TRANSACTIONS -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS

    NavDestination.MUTE_LIST -> ScreenSubViewRegistry.SCREEN_MUTE_LIST

    NavDestination.MORE -> when (activeMoreSubscreen) {
        "INVENTORY" -> ScreenSubViewRegistry.SCREEN_INVENTORY
        "OUTFITS" -> ScreenSubViewRegistry.SCREEN_OUTFITS
        "GRID_SEARCH" -> ScreenSubViewRegistry.SCREEN_SEARCH
        "AREA_SEARCH" -> ScreenSubViewRegistry.SCREEN_OBJECTS
        "GROUPS" -> ScreenSubViewRegistry.SCREEN_GROUPS
        "PARCEL" -> ScreenSubViewRegistry.SCREEN_PARCEL
        "TRANSACTIONS" -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS
        "BLOCKED" -> ScreenSubViewRegistry.SCREEN_MUTE_LIST
        "SETTINGS" -> ScreenSubViewRegistry.SCREEN_SETTINGS
        "CACHE" -> ScreenSubViewRegistry.SCREEN_CACHE
        "NOTICES" -> ScreenSubViewRegistry.SCREEN_NOTICES
        "TELEPORT" -> ScreenSubViewRegistry.SCREEN_TELEPORT
        "PROFILE" -> ScreenSubViewRegistry.SCREEN_PROFILE
        "DIAGNOSTICS" -> ScreenSubViewRegistry.SCREEN_DIAGNOSTICS
        "OFFLINE_GRID" -> ScreenSubViewRegistry.SCREEN_OFFLINE_GRID
        "GRID_CONSOLE" -> ScreenSubViewRegistry.SCREEN_GRID_CONSOLE
        else -> null
    }
}
