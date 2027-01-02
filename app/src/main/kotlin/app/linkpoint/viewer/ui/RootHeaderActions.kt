package app.linkpoint.viewer.ui

import android.content.SharedPreferences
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.inventoryLayoutModeOverride
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.security.GuestHandoffEntryResult
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AccountRoleBadgePill
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.resolveHeaderSoundIndicator
import app.linkpoint.viewer.ui.components.resolvePanelReadingMeasure
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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

/**
 * Per-slot inline visibility configuration for [HeaderActionIcons]. Slots hidden inline remain
 * backed by the shared modal sheets/dialogs hosted by [HeaderActionIcons] so callers (such as
 * Metro compact World mode) can fold excess trailing actions into an overflow menu by width budget.
 */
@Immutable
internal data class HeaderActionSlotVisibility(
    val showPocketModePill: Boolean = true,
    val showPrivacyShieldPill: Boolean = true,
    val showSoundButton: Boolean = true,
    val showNotificationsButton: Boolean = true,
    val showAccountHubButton: Boolean = true,
)

/**
 * Controller allowing overflow menu items (for example, folded Metro compact app bar actions)
 * to open the shared Account Hub sheet and Unified Sound sheet hosted by [HeaderActionIcons].
 */
@Stable
internal class HeaderActionIconsController {
    var showAccountHub by mutableStateOf(false)
    var showSoundSheet by mutableStateOf(false)

    fun openAccountHub() {
        showAccountHub = true
    }

    fun openSoundSheet() {
        showSoundSheet = true
    }
}

@Composable
internal fun rememberHeaderActionIconsController(): HeaderActionIconsController = remember {
    HeaderActionIconsController()
}

@Composable
internal fun rememberHeaderPresenceStatusLabel(host: ViewerHost?): String {
    val presenceStatus = if (host != null) {
        host.session.presenceConfig.collectAsStateWithLifecycle().value.status
    } else {
        PresenceStatus.ONLINE
    }
    return presenceStatus.localizedLabel()
}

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
    soundButtonVerticalInset: Dp = 0.dp,
    slotVisibility: HeaderActionSlotVisibility = HeaderActionSlotVisibility(),
    controller: HeaderActionIconsController? = null,
) {
    val cs = MaterialTheme.colorScheme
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
    val compactStatusPills =
        isUltraCompactWidth ||
            forceCollapseSecondary ||
            shouldCollapseHeaderActions(effectiveWindowClass) ||
            shouldFoldBalanceIntoOverflow(
                windowClass = effectiveWindowClass,
                reservedLeadingWidthDp = reservedLeadingWidthDp.value,
            )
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
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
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
    var localShowAccountHub by rememberSaveable { mutableStateOf(false) }
    var showAltSwitcher by rememberSaveable { mutableStateOf(false) }
    var showPresenceDialog by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    var localShowSoundSheet by rememberSaveable { mutableStateOf(false) }
    val showAccountHub = controller?.showAccountHub ?: localShowAccountHub
    val setShowAccountHub: (Boolean) -> Unit = { open ->
        if (controller != null) {
            controller.showAccountHub = open
        } else {
            localShowAccountHub = open
        }
    }
    val showSoundSheet = controller?.showSoundSheet ?: localShowSoundSheet
    val setShowSoundSheet: (Boolean) -> Unit = { open ->
        if (controller != null) {
            controller.showSoundSheet = open
        } else {
            localShowSoundSheet = open
        }
    }
    val companionAlts =
        if (host != null) {
            host.companionAlts.collectAsStateWithLifecycle().value
        } else {
            emptyList()
        }
    val savedAccounts =
        if (host != null) {
            host.savedAccounts.collectAsStateWithLifecycle().value
        } else {
            emptyList()
        }
    val headerIdentity = rememberHeaderAccountIdentity(host = host, savedAccounts = savedAccounts, surfaceColor = cs.surface)
    val activeResidentLabel = headerIdentity.residentLabel
    val activeAccountAccentPreset = headerIdentity.accentPreset
    val activeAccountRoleBadge = headerIdentity.roleBadge
    val activeAccountAccentColor = headerIdentity.accentColor
    val showAltMonitor =
        if (host != null) {
            host.altMonitorSheetOpen.collectAsStateWithLifecycle().value
        } else {
            false
        }
    val rootContext = LocalContext.current
    val effectiveOnOpenSettings = onOpenSettings ?: host?.let { activeHost -> { activeHost.openSettingsRequested.value = true } }
    val guestHandoffActive = if (host != null) {
        val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
        guestHandoffState.active
    } else {
        false
    }
    LaunchedEffect(guestHandoffActive) {
        if (guestHandoffActive && showAccountHub) {
            setShowAccountHub(false)
        }
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides actionMinSize) {
        // Active safety status pills (only rendered while explicitly enabled)
        if (host != null) {
            if (guestHandoffActive) {
                val unlockPromptTitle = stringResource(R.string.guest_handoff_unlock_prompt_title)
                val unlockPromptSubtitle = stringResource(R.string.guest_handoff_unlock_prompt_subtitle)
                val unlockCancelledMessage = stringResource(R.string.guest_handoff_unlock_cancelled)
                val unlockFailedMessage = stringResource(R.string.guest_handoff_unlock_failed)
                val unavailableMessage = stringResource(R.string.guest_handoff_unavailable_notice)
                GuestHandoffHeaderPill(
                    compact = compactStatusPills,
                    onClick = {
                        val currentCapability = BiometricGate.capability(rootContext)
                        BiometricGatePolicy.dispatchGuestHandoffExit(
                            guestHandoffActive = true,
                            capability = currentCapability,
                            prompt = { onResult ->
                                BiometricGate.authenticate(
                                    context = rootContext,
                                    title = unlockPromptTitle,
                                    subtitle = unlockPromptSubtitle,
                                    onResult = onResult,
                                )
                            },
                            onUnlocked = {
                                host.exitGuestHandoffModeVerified()
                            },
                            onDenied = { reason ->
                                val message = when (reason) {
                                    BiometricAuthResult.Cancelled -> unlockCancelledMessage
                                    is BiometricAuthResult.NotAvailable -> unavailableMessage
                                    is BiometricAuthResult.Failed -> unlockFailedMessage
                                    BiometricAuthResult.Succeeded -> null
                                }
                                if (!message.isNullOrBlank()) {
                                    val _ = coroutineScope.launch {
                                        val _ = resolvedSnack?.showSnackbar(message)
                                    }
                                }
                            },
                        )
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
            val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
            if (!guestHandoffActive && pocketModeEnabled && slotVisibility.showPocketModePill) {
                PocketModeHeaderPill(
                    compact = compactStatusPills,
                    onClick = {
                        host.setPocketModeEnabled(false)
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
            val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
            if (privacyShield.isActive && slotVisibility.showPrivacyShieldPill) {
                val recordingLockedMessage = stringResource(R.string.privacy_shield_topbar_recording_locked_snackbar)
                val guestHandoffLockedMessage = stringResource(R.string.guest_handoff_privacy_shield_locked_snackbar)
                PrivacyShieldHeaderPill(
                    privacyShield = privacyShield,
                    compact = compactStatusPills,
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

                            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE -> {
                                val _ = coroutineScope.launch {
                                    val _ = resolvedSnack?.showSnackbar(guestHandoffLockedMessage)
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

        val look = LocalLinkpointLook.current
        val isRetroBevel = look.usesRetroBevelChrome()
        val retroActionColors = if (isRetroBevel) {
            IconButtonDefaults.iconButtonColors(containerColor = cs.surface)
        } else {
            null
        }

        // Slot 1: Unified Sound header button across all viewport widths and NavChrome shells
        if (host != null && slotVisibility.showSoundButton) {
            val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
            val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
            val voice = host.session.voice
            val voiceState by voice.state.collectAsStateWithLifecycle()
            val activeSpeakers by voice.activeSpeakerCount.collectAsStateWithLifecycle()
            val voiceMicMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
            val voiceListenOnly by voice.listenOnly.collectAsStateWithLifecycle()
            val voiceModeratorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
            val voicePttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
            val voicePttActive by voice.pttActive.collectAsStateWithLifecycle()
            val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()

            val soundIndicator = resolveHeaderSoundIndicator(
                audioSettings = audioSettings,
                parcelAudioState = parcelAudioState,
                voiceState = voiceState,
                voiceMicMuted = voiceMicMuted,
                voiceListenOnly = voiceListenOnly,
                voiceModeratorMuted = voiceModeratorMuted,
                voicePttEnabled = voicePttEnabled,
                voicePttActive = voicePttActive,
                activeCallLabel = activeCallLabel,
            )
            val soundStateLabel = when (soundIndicator.state) {
                HeaderSoundState.ERROR -> stringResource(R.string.social_voice_pill_error)

                HeaderSoundState.MASTER_MUTED -> stringResource(R.string.world_sound_world_audio_muted)

                HeaderSoundState.VOICE_LIVE -> when {
                    voiceState == VoiceSessionState.CONNECTING -> stringResource(R.string.social_voice_pill_joining)
                    !activeCallLabel.isNullOrBlank() -> activeCallLabel.orEmpty()
                    voiceModeratorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
                    voiceListenOnly -> stringResource(R.string.social_voice_pill_listen_only)
                    voicePttEnabled && !voicePttActive -> stringResource(R.string.social_voice_pill_ptt)
                    activeSpeakers > 0 -> stringResource(R.string.social_voice_pill_live_count, activeSpeakers)
                    voiceMicMuted -> stringResource(R.string.social_voice_pill_muted)
                    else -> stringResource(R.string.social_voice_pill_live)
                }

                HeaderSoundState.MUSIC_ACTIVE -> stringResource(R.string.parcel_audio_bar_badge_live)

                HeaderSoundState.IDLE -> stringResource(R.string.social_voice_pill_idle)
            }
            val soundCd = stringResource(FeatureWorldToolsR.string.shell_login_sound)
            val soundContainerColor = resolveHeaderSoundContainerColor(
                state = soundIndicator.state,
                look = look,
                colorScheme = cs,
            )
            val soundBorderColor = when (soundIndicator.state) {
                HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> cs.error
                HeaderSoundState.VOICE_LIVE, HeaderSoundState.MUSIC_ACTIVE -> cs.primary
                HeaderSoundState.IDLE -> cs.outlineVariant
            }
            val soundIconTint = when (soundIndicator.state) {
                HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> cs.onErrorContainer
                HeaderSoundState.VOICE_LIVE, HeaderSoundState.MUSIC_ACTIVE -> cs.onPrimaryContainer
                HeaderSoundState.IDLE -> cs.onSurfaceVariant
            }
            val layout = LocalLinkpointLayout.current
            val soundShape = look.buttonShape
            val soundInteractionSource = remember { MutableInteractionSource() }
            val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
            val soundBevelPolarity = rememberRetroBevelPolarity(
                look = look,
                interactionSource = soundInteractionSource,
                selectedOrChecked = soundIndicator.isActiveSunken,
            )
            val isSkeuomorphPressed = if (isSkeuomorphBevel) {
                soundInteractionSource.collectIsPressedAsState().value
            } else {
                false
            }
            CompositionLocalProvider(LocalFocusRingShape provides soundShape) {
                Box(
                    modifier =
                    Modifier
                        .padding(end = 2.dp)
                        .defaultMinSize(minWidth = actionMinSize, minHeight = actionMinSize)
                        .minimumInteractiveComponentSize()
                        .themedAudioClickable(
                            interactionSource = soundInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            sound = null,
                            onClick = { setShowSoundSheet(true) },
                        ).semantics(mergeDescendants = true) {
                            contentDescription = soundCd
                            stateDescription = soundStateLabel
                        }.testTag("topbar_sound_button")
                        .then(
                            if (soundButtonVerticalInset > 0.dp) {
                                Modifier.padding(vertical = soundButtonVerticalInset)
                            } else {
                                Modifier
                            },
                        )
                        .clip(soundShape)
                        .background(soundContainerColor, soundShape)
                        .then(
                            when {
                                isRetroBevel -> Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = soundBevelPolarity,
                                )

                                isSkeuomorphBevel -> Modifier.roundedTactileBevel(
                                    cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                                    raised = !(soundIndicator.isActiveSunken || isSkeuomorphPressed),
                                    drawRim = true,
                                    rimColor = if (soundIndicator.state == HeaderSoundState.IDLE) null else soundBorderColor,
                                )

                                else -> Modifier.themedBorder(
                                    border = look.borderStroke(soundBorderColor),
                                    shape = soundShape,
                                )
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = soundIndicator.icon,
                        contentDescription = null,
                        tint = soundIconTint,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Slot 2: Notification Center Bell with unread badge across all shells and widths
        if (host != null && !guestHandoffActive && slotVisibility.showNotificationsButton) {
            NotificationBellButton(
                host = host,
                onClick = host::openNotificationDrawer,
                minSize = actionMinSize,
                colors = retroActionColors,
            )
        }

        // Slot 3: Unified Account & Overflow Hub (Balance, Appearance, Profile, Presence, TP History, Alts, Settings, Log Out)
        if (!guestHandoffActive && slotVisibility.showAccountHubButton) {
            HeaderAccountHubSlot(
                compactStatusPills = compactStatusPills,
                activeResidentLabel = activeResidentLabel,
                activeAccountRoleBadge = activeAccountRoleBadge,
                activeAccountAccentColor = activeAccountAccentColor,
                presenceDotColor = presenceDotColor,
                presenceStatusLabel = presenceStatusLabel,
                actionMinSize = actionMinSize,
                retroActionColors = retroActionColors,
                onOpenAccountHub = { setShowAccountHub(true) },
            )
        }
    }

    if (showAccountHub) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val residentName = host?.activeAccountLabel() ?: stringResource(UiComponentsR.string.notif_fallback_resident)
        val gridLabel =
            if (host != null) {
                val customGrids by host.customGrids.collectAsStateWithLifecycle()
                Grid.byKey(host.prefs.gridKey, customGrids).label
            } else {
                "—"
            }
        ThemedBottomSheet(
            onDismissRequest = { setShowAccountHub(false) },
            title = residentName,
            subtitle = if (activeAccountRoleBadge != null) {
                "$activeAccountRoleBadge · $gridLabel · $presenceStatusLabel · $balance"
            } else {
                "$gridLabel · $presenceStatusLabel · $balance"
            },
            leadingHeaderContent = {
                val sheetAccentColor = activeAccountAccentPreset?.let { preset ->
                    rememberResolvedAccountAccentColor(accent = preset, surfaceColor = cs.surfaceContainerLow)
                }
                AccountAvatarWithPresenceDot(
                    accentColor = sheetAccentColor,
                    defaultIconTint = cs.primary,
                    presenceDotColor = presenceDotColor,
                    presenceDotBorderColor = cs.surfaceContainerLow,
                    presenceDotSize = 11.dp,
                    iconSize = 38.dp,
                    contentDescription = null,
                )
            },
            headerActions = {
                ThemedButton(
                    onClick = {
                        setShowAccountHub(false)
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
            },
            sheetState = sheetState,
            paneTitleText = residentName,
            scrollableBody = true,
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("account_hub_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                // Consolidated Global Actions: L$ Balance & Appearance
                if (showBalance || showAppearance) {
                    ThemedSurface(
                        containerColor = contentCs.hudOverlaySurface(LocalLinkpointLook.current),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (showBalance) {
                                SafeListItem(
                                    leadingContent = {
                                        Icon(
                                            imageVector = LinkpointIcons.System.Wallet,
                                            contentDescription = null,
                                            tint = contentCs.primary,
                                        )
                                    },
                                    headlineContent = { Text(balance) },
                                    supportingContent = {
                                        Text(stringResource(R.string.dest_transactions_subtitle))
                                    },
                                    modifier = Modifier.testTag("account_hub_balance_button"),
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.shell_root_refresh_balance),
                                    playInteractionSound = false,
                                    onClick = {
                                        setShowAccountHub(false)
                                        onOpenBalance()
                                    },
                                )
                            }
                            if (showBalance && showAppearance) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            }
                            if (showAppearance) {
                                SafeListItem(
                                    leadingContent = {
                                        Icon(
                                            imageVector = LinkpointIcons.System.ThemeStudio,
                                            contentDescription = null,
                                            tint = contentCs.primary,
                                        )
                                    },
                                    headlineContent = { Text(stringResource(R.string.shell_root_theme_and_layout)) },
                                    supportingContent = {
                                        Text(stringResource(R.string.more_settings_label))
                                    },
                                    modifier = Modifier.testTag("account_hub_appearance_button"),
                                    role = Role.Button,
                                    playInteractionSound = false,
                                    onClick = {
                                        setShowAccountHub(false)
                                        onOpenAppearance()
                                    },
                                )
                            }
                        }
                    }
                }

                // Presence Quick-Switch Strip
                if (host != null) {
                    AdaptiveCompactEntityHeader(
                        title = {
                            ThemedSectionTitle(stringResource(R.string.automation_step_presence))
                        },
                        trailing = {
                            ThemedButton(
                                onClick = {
                                    setShowAccountHub(false)
                                    showPresenceDialog = true
                                },
                                modifier = Modifier.testTag("account_hub_autoreply_button"),
                                variant = ThemedButtonVariant.TEXT,
                            ) {
                                Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                Text(stringResource(R.string.shell_root_auto_reply))
                            }
                        },
                    )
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

                    // Guest Handoff Mode quick entry (<= 2 taps from any foreground tab)
                    val guestUnavailableNotice = stringResource(R.string.guest_handoff_unavailable_notice)
                    ThemedButton(
                        onClick = {
                            val currentCapability = BiometricGate.capability(rootContext)
                            setShowAccountHub(false)
                            when (host.enterGuestHandoffMode(currentCapability)) {
                                GuestHandoffEntryResult.Entered -> Unit

                                is GuestHandoffEntryResult.BlockedUnavailable -> {
                                    val _ = coroutineScope.launch {
                                        val _ = resolvedSnack?.showSnackbar(guestUnavailableNotice)
                                    }
                                }
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("account_hub_guest_handoff_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            text = stringResource(R.string.guest_handoff_start_button),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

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
                                    setShowAccountHub(false)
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
                                    setShowAccountHub(false)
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
                    ThemedSurface(
                        containerColor = contentCs.hudOverlaySurface(LocalLinkpointLook.current),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SafeListItem(
                                leadingContent = {
                                    Icon(
                                        LinkpointIcons.Avatar.AccountCircle,
                                        contentDescription = null,
                                        tint = contentCs.primary,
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
                                modifier = Modifier.testTag("topbar_alt_switcher_button"),
                                role = Role.Button,
                                onClick = {
                                    setShowAccountHub(false)
                                    showAltSwitcher = true
                                },
                            )
                            if (companionAlts.isNotEmpty()) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                SafeListItem(
                                    leadingContent = {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.FriendsGroups,
                                            contentDescription = null,
                                            tint = contentCs.primary,
                                        )
                                    },
                                    headlineContent = { Text(stringResource(R.string.alt_monitor_title)) },
                                    supportingContent = {
                                        Text(
                                            stringResource(R.string.alt_monitor_topbar_badge_cd),
                                        )
                                    },
                                    trailingContent = {
                                        CompanionAltAccentDotsRow(
                                            companionAlts = companionAlts,
                                            savedAccounts = savedAccounts,
                                            surfaceColor = contentCs.surfaceContainerLow,
                                        )
                                    },
                                    modifier = Modifier.testTag("account_hub_alt_monitor_button"),
                                    role = Role.Button,
                                    onClick = {
                                        setShowAccountHub(false)
                                        host.openAltMonitorSheet()
                                    },
                                )
                            }
                        }
                    }
                }

                if (effectiveOnOpenSettings != null) {
                    AccountHubSettingsRecoveryCard(
                        onClick = {
                            setShowAccountHub(false)
                            effectiveOnOpenSettings()
                        },
                    )
                }

                ThemedHorizontalDivider()

                // Separated safe Log Out footer (never accidentally tapped next to Theme)
                ThemedButton(
                    onClick = {
                        setShowAccountHub(false)
                        showLogoutConfirm = true
                    },
                    border = LocalLinkpointLook.current.borderStroke(contentCs.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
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
                    -> host.promoteCompanionToPrimary(profile, biometricVerified = true)

                    GateDecision.BlockedByGuestHandoff -> Unit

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
                                -> host.promoteCompanionToPrimary(profile, biometricVerified = true)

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

                    GateDecision.BlockedByGuestHandoff -> Unit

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
    if (host != null && showSoundSheet) {
        UnifiedSoundSheetDialog(
            host = host,
            onDismiss = { setShowSoundSheet(false) },
        )
    }
}

internal fun resolveHeaderSoundContainerColor(
    state: HeaderSoundState,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): Color = when (state) {
    HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> colorScheme.errorContainer

    HeaderSoundState.VOICE_LIVE, HeaderSoundState.MUSIC_ACTIVE -> colorScheme.primaryContainer

    HeaderSoundState.IDLE -> if (look.look.card == CardStyle.TONAL && !look.highContrast) {
        colorScheme.surfaceContainerHigh
    } else {
        colorScheme.surface
    }
}

@Composable
internal fun HeaderActionIcons(
    state: ShellChromeState,
    forceCollapseSecondary: Boolean = false,
    showBalance: Boolean = true,
    showAppearance: Boolean = true,
    compactDesktop: Boolean = false,
    reservedLeadingWidthDp: Dp = 0.dp,
    soundButtonVerticalInset: Dp = 0.dp,
    slotVisibility: HeaderActionSlotVisibility = HeaderActionSlotVisibility(),
    controller: HeaderActionIconsController? = null,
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
        soundButtonVerticalInset = soundButtonVerticalInset,
        slotVisibility = slotVisibility,
        controller = controller,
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
        host.session.receivedItemsCount.collectAsStateWithLifecycle().value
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

internal fun SubViewBarWidthPolicy.toPanelContentWidthPolicy(): PanelContentWidthPolicy = when (this) {
    SubViewBarWidthPolicy.READING -> PanelContentWidthPolicy.READING
    SubViewBarWidthPolicy.WIDE_GRID -> PanelContentWidthPolicy.WIDE_GRID
    SubViewBarWidthPolicy.FULL_WORKSPACE -> PanelContentWidthPolicy.FULL_WORKSPACE
}

/**
 * Resolves the [PanelContentWidthPolicy] for shell-hosted [SubViewBarHost] chrome so reading-mode
 * screens align their tab strip to `LocalLinkpointLook.current.measure` (e.g. Press `520.dp`),
 * while wide-grid and full-workspace screens keep full-width chrome above their expanded bodies.
 */
internal fun resolveSubViewBarWidthPolicy(
    screenKey: String,
    activeSubView: String,
    isInventoryGridMode: Boolean = false,
    hasInventoryContent: Boolean = false,
    isParcelTerraformBoundsActive: Boolean = false,
    hasSearchDestinationsUrl: Boolean = false,
    isOutfitsGridMode: Boolean = true,
    isRadarTwoPaneActive: Boolean = false,
    isFriendsTwoPaneActive: Boolean = false,
): PanelContentWidthPolicy = when (screenKey.uppercase(Locale.ROOT)) {
    ScreenSubViewRegistry.SCREEN_MAP -> PanelContentWidthPolicy.FULL_WORKSPACE

    ScreenSubViewRegistry.SCREEN_RADAR -> if (isRadarTwoPaneActive) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_PEOPLE -> if (isFriendsTwoPaneActive) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_PARCEL -> if (
        activeSubView == "terraform" &&
        isParcelTerraformBoundsActive
    ) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_SEARCH -> if (
        activeSubView == "destinations" &&
        hasSearchDestinationsUrl
    ) {
        PanelContentWidthPolicy.FULL_WORKSPACE
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_OUTFITS -> if (
        (activeSubView == "saved" || activeSubView == "starters") &&
        isOutfitsGridMode
    ) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }

    ScreenSubViewRegistry.SCREEN_INVENTORY -> if (
        activeSubView != "marketplace" &&
        isInventoryGridMode &&
        hasInventoryContent
    ) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }

    else -> PanelContentWidthPolicy.READING
}

@Composable
private fun rememberSubViewBarInventoryGridModeActive(host: ViewerHost): Boolean {
    val defaultLayoutMode = rememberPackDefaultInventoryLayoutMode()
    var persistedOverride by remember(host) { mutableStateOf(host.prefs.inventoryLayoutModeOverride) }
    DisposableEffect(host) {
        persistedOverride = host.prefs.inventoryLayoutModeOverride
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.KEY_INVENTORY_LAYOUT_MODE) {
                persistedOverride = host.prefs.inventoryLayoutModeOverride
            }
        }
        host.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            host.prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    return InventoryLayoutMode.fromPrefValue(
        value = persistedOverride,
        defaultMode = defaultLayoutMode,
    ) == InventoryLayoutMode.GRID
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
    compact: Boolean = false,
    bookMaxWidthDp: Dp? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current == screenKey
    val suppressSegmentedBarForLcarsRail = hideOnLcars && isHostedByLcarsRail
    val resolved = rememberResolvedSubViewState(host = host, screenKey = screenKey) ?: return

    val isInventoryScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_INVENTORY, ignoreCase = true)
    val isInventoryGridMode = if (isInventoryScreen) {
        rememberSubViewBarInventoryGridModeActive(host = host)
    } else {
        false
    }
    val hasInventoryContent = if (isInventoryScreen) {
        val hasInventoryFlow = remember(host.session.inventory) {
            host.session.inventory
                .map { it.rootId != null }
                .distinctUntilChanged()
        }
        hasInventoryFlow.collectAsStateWithLifecycle(
            initialValue = host.session.inventory.value.rootId != null,
        ).value
    } else {
        false
    }
    val isParcelScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_PARCEL, ignoreCase = true)
    val isParcelTerraformBoundsActive = if (isParcelScreen) {
        val hasParcel = host.session.parcel.collectAsStateWithLifecycle().value != null
        val terraformBoundsActive = host.subViews.parcelTerraformBoundsActive.collectAsStateWithLifecycle().value
        hasParcel && terraformBoundsActive
    } else {
        false
    }
    val isSearchScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_SEARCH, ignoreCase = true)
    val hasSearchDestinationsUrl = if (isSearchScreen) {
        val activeGrid = host.activeGrid.collectAsStateWithLifecycle().value
        PlacesUiLogic.destinationsUrlForGrid(activeGrid).isNotBlank()
    } else {
        false
    }
    val isOutfitsScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_OUTFITS, ignoreCase = true)
    val isOutfitsGridMode = if (isOutfitsScreen) {
        val outfitsGridModes = host.subViews.outfitsGridModes.collectAsStateWithLifecycle().value
        outfitsGridModes[resolved.selectedId] ?: true
    } else {
        true
    }
    val isRadarScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_RADAR, ignoreCase = true)
    val isRadarTwoPaneActive = if (isRadarScreen) {
        host.subViews.radarTwoPaneActive.collectAsStateWithLifecycle().value
    } else {
        false
    }
    val isPeopleScreen = screenKey.equals(ScreenSubViewRegistry.SCREEN_PEOPLE, ignoreCase = true)
    val isFriendsTwoPaneActive = if (isPeopleScreen) {
        host.subViews.friendsTwoPaneActive.collectAsStateWithLifecycle().value
    } else {
        false
    }
    val reportedWidthPolicyFlow = remember(host.subViews, screenKey) {
        host.subViews.activeWidthPolicyFlow(screenKey)
    }
    val reportedWidthPolicy = reportedWidthPolicyFlow.collectAsStateWithLifecycle(
        initialValue = host.subViews.activeWidthPolicy(screenKey),
    ).value
    val widthPolicy = reportedWidthPolicy?.toPanelContentWidthPolicy()
        ?: resolveSubViewBarWidthPolicy(
            screenKey = screenKey,
            activeSubView = resolved.selectedId,
            isInventoryGridMode = isInventoryGridMode,
            hasInventoryContent = hasInventoryContent,
            isParcelTerraformBoundsActive = isParcelTerraformBoundsActive,
            hasSearchDestinationsUrl = hasSearchDestinationsUrl,
            isOutfitsGridMode = isOutfitsGridMode,
            isRadarTwoPaneActive = isRadarTwoPaneActive,
            isFriendsTwoPaneActive = isFriendsTwoPaneActive,
        )
    val readingMeasureMaxWidthDp = resolvePanelReadingMeasure(
        lookMeasure = LocalLinkpointLook.current.measure,
        widthPolicy = widthPolicy,
    )
    val clampedModifier = if (bookMaxWidthDp != null) {
        modifier.widthIn(max = bookMaxWidthDp)
    } else {
        modifier
    }
    val outerAvailableWidth = bookMaxWidthDp
        ?: LocalCompactNavBarAvailableWidth.current
        ?: rememberWindowWidthDp()
    val effectiveAvailableWidth = if (readingMeasureMaxWidthDp != null) {
        minOf(outerAvailableWidth, readingMeasureMaxWidthDp)
    } else {
        outerAvailableWidth
    }
    val shouldProvideAvailableWidth = bookMaxWidthDp != null || readingMeasureMaxWidthDp != null
    val isChatThreadOpen = if (trailingContent == null && screenKey == ScreenSubViewRegistry.SCREEN_CHAT) {
        rememberIsChatThreadOpen(
            host = host,
            activeSubView = resolved.selectedId,
        )
    } else {
        false
    }
    val effectiveTrailingContent: (@Composable RowScope.() -> Unit)? = when {
        trailingContent != null -> trailingContent

        screenKey == ScreenSubViewRegistry.SCREEN_CHAT && !isChatThreadOpen -> {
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
    if (suppressSegmentedBarForLcarsRail && effectiveTrailingContent == null) return
    val renderBar: @Composable () -> Unit = {
        ResponsiveReadingChromeContainer(
            modifier = clampedModifier,
            widthPolicy = widthPolicy,
            maxWidth = Dp.Unspecified,
        ) {
            if (suppressSegmentedBarForLcarsRail) {
                val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subview_rail_hosted_trailing_bar"),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = spacing)
                            .testTag("themed_segmented_subview_bar_trailing"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing / 2),
                        content = checkNotNull(effectiveTrailingContent),
                    )
                }
            } else {
                ThemedSegmentedSubViewBar(
                    entries = resolved.entries,
                    selectedId = resolved.selectedId,
                    onSelect = resolved.onSelect,
                    hideOnLcars = false,
                    compact = compact,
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

                            ScreenSubViewRegistry.SCREEN_CALENDAR -> "calendar_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST -> "blacklist_scope_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES -> "automation_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_SOUND -> "sound_screen_tab_${entry.id}"

                            ScreenSubViewRegistry.SCREEN_DESTINATIONS -> "destinations_tab_${entry.id}"

                            else -> "subview_tab_${screenKey.lowercase()}_${entry.id}"
                        }
                    },
                    trailingContent = effectiveTrailingContent,
                )
            }
        }
    }
    if (shouldProvideAvailableWidth) {
        CompositionLocalProvider(LocalCompactNavBarAvailableWidth provides effectiveAvailableWidth) {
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
        "CALENDAR" -> ScreenSubViewRegistry.SCREEN_CALENDAR
        "SOUND" -> ScreenSubViewRegistry.SCREEN_SOUND
        "ASSET_BLACKLIST" -> ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST
        "DESTINATIONS" -> ScreenSubViewRegistry.SCREEN_DESTINATIONS
        else -> null
    }
}

private data class HeaderAccountIdentity(
    val residentLabel: String,
    val accentPreset: AccountAccentColor?,
    val roleBadge: String?,
    val accentColor: Color?,
)

@Composable
private fun rememberHeaderAccountIdentity(
    host: ViewerHost?,
    savedAccounts: List<app.linkpoint.viewer.data.SavedAccountProfile>,
    surfaceColor: Color,
): HeaderAccountIdentity {
    val activeResidentLabel = host?.activeAccountLabel().orEmpty()
    val activeAccountProfile = remember(savedAccounts, host?.prefs?.gridKey, activeResidentLabel) {
        if (host == null || activeResidentLabel.isBlank()) {
            null
        } else {
            savedAccounts.firstOrNull { account ->
                account.gridKey == host.prefs.gridKey &&
                    account.residentName.equals(activeResidentLabel, ignoreCase = true)
            }
        }
    }
    val accentPreset = remember(activeAccountProfile, host?.prefs?.gridKey, activeResidentLabel) {
        activeAccountProfile?.resolvedAccentColor()
            ?: if (host != null && activeResidentLabel.isNotBlank()) {
                AccountAccentColor.defaultForIdentity(host.prefs.gridKey, activeResidentLabel)
            } else {
                null
            }
    }
    val accentColor = accentPreset?.let { preset ->
        rememberResolvedAccountAccentColor(accent = preset, surfaceColor = surfaceColor)
    }
    return HeaderAccountIdentity(
        residentLabel = activeResidentLabel,
        accentPreset = accentPreset,
        roleBadge = activeAccountProfile?.sanitizedRoleBadge(),
        accentColor = accentColor,
    )
}

@Composable
private fun HeaderAccountHubSlot(
    compactStatusPills: Boolean,
    activeResidentLabel: String,
    activeAccountRoleBadge: String?,
    activeAccountAccentColor: Color?,
    presenceDotColor: Color,
    presenceStatusLabel: String,
    actionMinSize: Dp,
    retroActionColors: androidx.compose.material3.IconButtonColors?,
    onOpenAccountHub: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (!compactStatusPills && activeAccountRoleBadge != null && activeAccountAccentColor != null) {
        AccountRoleBadgePill(
            label = activeAccountRoleBadge,
            accentColor = activeAccountAccentColor,
            surfaceColor = cs.surface,
            modifier = Modifier
                .padding(end = LocalLinkpointDensity.current.microSpacing)
                .testTag("topbar_account_identity_badge"),
        )
    }
    ThemedIconButton(
        onClick = onOpenAccountHub,
        colors = retroActionColors,
        minSize = actionMinSize,
        playInteractionSound = false,
        modifier = Modifier
            .testTag("topbar_account_hub_button")
            .minimumInteractiveComponentSize(),
    ) {
        AccountAvatarWithPresenceDot(
            accentColor = activeAccountAccentColor,
            defaultIconTint = cs.onSurface,
            presenceDotColor = presenceDotColor,
            presenceDotBorderColor = cs.surface,
            presenceDotSize = 9.dp,
            contentDescription = if (activeAccountRoleBadge != null && activeResidentLabel.isNotBlank()) {
                stringResource(
                    R.string.topbar_account_identity_cd,
                    activeResidentLabel,
                    activeAccountRoleBadge,
                )
            } else {
                stringResource(R.string.shell_root_account_menu, presenceStatusLabel)
            },
        )
    }
}

@Composable
private fun AccountAvatarWithPresenceDot(
    accentColor: Color?,
    defaultIconTint: Color,
    presenceDotColor: Color,
    presenceDotBorderColor: Color,
    presenceDotSize: Dp,
    contentDescription: String?,
    iconSize: Dp? = null,
) {
    val ringShape = LocalLinkpointLook.current.badgeShape
    Box(contentAlignment = Alignment.BottomEnd) {
        Box(
            modifier = Modifier.then(
                if (accentColor != null) {
                    Modifier
                        .clip(ringShape)
                        .themedBorder(
                            color = accentColor,
                            width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                            shape = ringShape,
                            allowOnTonal = true,
                        )
                        .padding(2.dp)
                } else {
                    Modifier
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LinkpointIcons.Avatar.AccountCircle,
                contentDescription = contentDescription,
                tint = accentColor ?: defaultIconTint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }
        Box(
            modifier = Modifier
                .size(presenceDotSize)
                .clip(ringShape)
                .background(presenceDotColor)
                .themedBorder(
                    color = presenceDotBorderColor,
                    width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                    shape = ringShape,
                    allowOnTonal = true,
                ),
        )
    }
}

@Composable
private fun CompanionAltAccentDotsRow(
    companionAlts: List<app.linkpoint.viewer.CompanionAltState>,
    savedAccounts: List<app.linkpoint.viewer.data.SavedAccountProfile>,
    surfaceColor: Color,
) {
    val altDotShape = LocalLinkpointLook.current.badgeShape
    Row(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        companionAlts.take(4).forEach { alt ->
            val altProfile = savedAccounts.firstOrNull {
                it.normalizedIdentity() == alt.accountScope
            } ?: alt.profile
            val altDotColor = rememberResolvedAccountAccentColor(
                accent = altProfile.resolvedAccentColor(),
                surfaceColor = surfaceColor,
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(altDotShape)
                    .background(altDotColor, altDotShape),
            )
        }
    }
}
