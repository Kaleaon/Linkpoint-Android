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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.isGuestHandoffActive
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
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.resolveHeaderSoundIndicator
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import kotlinx.coroutines.launch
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
    val showGuestHandoffPill: Boolean = true,
    val showPocketModePill: Boolean = true,
    val showPrivacyShieldPill: Boolean = true,
    val showSoundButton: Boolean = true,
    val showNotificationsButton: Boolean = true,
    val showAccountHubButton: Boolean = true,
) {
    companion object {
        val MODAL_HOST_ONLY = HeaderActionSlotVisibility(
            showGuestHandoffPill = false,
            showPocketModePill = false,
            showPrivacyShieldPill = false,
            showSoundButton = false,
            showNotificationsButton = false,
            showAccountHubButton = false,
        )
    }
}

/**
 * True inside [RootMainChromeShellHost] when a root-level [HeaderActionIcons] modal host is
 * mounted so nested top-bar [HeaderActionIcons] instances do not duplicate host-driven modals
 * such as [AltMonitorBottomSheet].
 */
internal val LocalRootHeaderActionModalHostPresent = compositionLocalOf { false }

/**
 * Controller allowing overflow menu items (for example, folded Metro compact app bar actions)
 * to open the shared Account Hub sheet and Unified Sound sheet hosted by [HeaderActionIcons].
 */
@Stable
internal class HeaderActionIconsController(
    private val isGuestHandoffActive: () -> Boolean = { false },
) {
    var showAccountHub by mutableStateOf(false)
    var showSoundSheet by mutableStateOf(false)

    fun openAccountHub() {
        if (isGuestHandoffActive()) return
        showAccountHub = true
    }

    fun openSoundSheet() {
        showSoundSheet = true
    }
}

@Composable
internal fun rememberHeaderActionIconsController(
    host: ViewerHost? = null,
): HeaderActionIconsController = remember(host) {
    HeaderActionIconsController(
        isGuestHandoffActive = { host?.isGuestHandoffActive == true },
    )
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
    isRootModalHost: Boolean = false,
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
    val showAltMonitor = if (host != null && (isRootModalHost || !LocalRootHeaderActionModalHostPresent.current)) {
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
            HeaderSafetyStatusPills(
                host = host,
                guestHandoffActive = guestHandoffActive,
                slotVisibility = slotVisibility,
                compactStatusPills = compactStatusPills,
                rootContext = rootContext,
                coroutineScope = coroutineScope,
                resolvedSnack = resolvedSnack,
            )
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
            HeaderSoundButtonSlot(
                host = host,
                actionMinSize = actionMinSize,
                soundButtonVerticalInset = soundButtonVerticalInset,
                onOpenSoundSheet = { setShowSoundSheet(true) },
            )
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
        HeaderAccountHubSheet(
            host = host,
            balance = balance,
            showBalance = showBalance,
            showAppearance = showAppearance,
            headerIdentity = headerIdentity,
            presenceStatus = presenceStatus,
            presenceStatusLabel = presenceStatusLabel,
            presenceDotColor = presenceDotColor,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            reportDisconnected = reportDisconnected,
            rootContext = rootContext,
            coroutineScope = coroutineScope,
            resolvedSnack = resolvedSnack,
            effectiveOnOpenSettings = effectiveOnOpenSettings,
            onOpenBalance = onOpenBalance,
            onOpenMyProfile = onOpenMyProfile,
            onOpenAppearance = onOpenAppearance,
            onDismiss = { setShowAccountHub(false) },
            onShowPresenceDialog = { showPresenceDialog = true },
            onShowAltSwitcher = { showAltSwitcher = true },
            onShowLogoutConfirm = { showLogoutConfirm = true },
        )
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
        HeaderAltMonitorHost(
            host = host,
            rootContext = rootContext,
            onManageAlts = { showAltSwitcher = true },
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

@Composable
private fun HeaderSafetyStatusPills(
    host: ViewerHost,
    guestHandoffActive: Boolean,
    slotVisibility: HeaderActionSlotVisibility,
    compactStatusPills: Boolean,
    rootContext: android.content.Context,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    resolvedSnack: SnackbarHostState?,
) {
    if (guestHandoffActive && slotVisibility.showGuestHandoffPill) {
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

@Composable
private fun HeaderSoundButtonSlot(
    host: ViewerHost,
    actionMinSize: Dp,
    soundButtonVerticalInset: Dp,
    onOpenSoundSheet: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isRetroBevel = look.usesRetroBevelChrome()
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
                    sound = null, // ui-audio-quiet: opening sound sheet emits modal transition audio
                    onClick = onOpenSoundSheet,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeaderAccountHubSheet(
    host: ViewerHost?,
    balance: String,
    showBalance: Boolean,
    showAppearance: Boolean,
    headerIdentity: HeaderAccountIdentity,
    presenceStatus: PresenceStatus,
    presenceStatusLabel: String,
    presenceDotColor: Color,
    isConnected: Boolean,
    disconnectedMsg: String,
    reportDisconnected: (String) -> Unit,
    rootContext: android.content.Context,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    resolvedSnack: SnackbarHostState?,
    effectiveOnOpenSettings: (() -> Unit)?,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onDismiss: () -> Unit,
    onShowPresenceDialog: () -> Unit,
    onShowAltSwitcher: () -> Unit,
    onShowLogoutConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val residentName = host?.activeAccountLabel() ?: stringResource(UiComponentsR.string.notif_fallback_resident)
    val gridLabel =
        if (host != null) {
            val customGrids by host.customGrids.collectAsStateWithLifecycle()
            Grid.byKey(host.prefs.gridKey, customGrids).label
        } else {
            "—"
        }
    val companionAlts = if (host != null) {
        host.companionAlts.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    val savedAccounts = if (host != null) {
        host.savedAccounts.collectAsStateWithLifecycle().value
    } else {
        emptyList()
    }
    val activeAccountRoleBadge = headerIdentity.roleBadge
    val activeAccountAccentPreset = headerIdentity.accentPreset
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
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
                    onDismiss()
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
                ThemedSurface( // guardrail-allow-non-overlay-surface: Account Hub modal sheet card, not a floating canvas overlay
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
                                playInteractionSound = false, // ui-audio-quiet: opening balance dialog emits modal transition audio
                                onClick = {
                                    onDismiss()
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
                                playInteractionSound = false, // ui-audio-quiet: opening appearance sheet emits modal transition audio
                                onClick = {
                                    onDismiss()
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
                                onDismiss()
                                onShowPresenceDialog()
                            },
                            modifier = Modifier.testTag("account_hub_autoreply_button"),
                            variant = ThemedButtonVariant.TEXT,
                            // ui-audio-quiet: opens presence/auto-reply dialog which emits DRAWER_OPEN
                            playInteractionSound = false,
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
                        onDismiss()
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
                                onDismiss()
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
                                onDismiss()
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
                ThemedSurface( // guardrail-allow-non-overlay-surface: Account Hub modal sheet card, not a floating canvas overlay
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
                                onDismiss()
                                onShowAltSwitcher()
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
                                    onDismiss()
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
                        onDismiss()
                        effectiveOnOpenSettings()
                    },
                )
            }

            ThemedHorizontalDivider()

            // Separated safe Log Out footer (never accidentally tapped next to Theme)
            ThemedButton(
                onClick = {
                    onDismiss()
                    onShowLogoutConfirm()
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

@Composable
private fun HeaderAltMonitorHost(
    host: ViewerHost,
    rootContext: android.content.Context,
    onManageAlts: () -> Unit,
) {
    val biometricUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    AltMonitorBottomSheet(
        host = host,
        onManageAlts = onManageAlts,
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
    isRootModalHost: Boolean = false,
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
        isRootModalHost = isRootModalHost,
    )
}
