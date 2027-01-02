package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHeaderSoundIndicator
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch

val SHELL_COMPACT_RAIL_HEADER_STACK_GAP: Dp = 4.dp

/**
 * Injectable biometric capability and prompt dispatcher for Guest Handoff unlock in merged-rail
 * headers. Production defaults to [BiometricGate.capability] and [BiometricGate.authenticate].
 */
data class GuestHandoffBiometricDispatcher(
    val capability: (Context) -> BiometricCapability = BiometricGate::capability,
    val authenticate: (
        context: Context,
        title: String,
        subtitle: String,
        onResult: (BiometricAuthResult) -> Unit,
    ) -> Unit = BiometricGate::authenticate,
)

val LocalGuestHandoffBiometricDispatcher = compositionLocalOf { GuestHandoffBiometricDispatcher() }

@Composable
fun rememberGuestHandoffUnlockAction(
    host: ViewerHost,
    snackbarHostState: SnackbarHostState?,
): () -> Unit {
    val context = LocalContext.current
    val dispatcher = LocalGuestHandoffBiometricDispatcher.current
    val coroutineScope = rememberCoroutineScope()
    val unlockPromptTitle = viewerStringResource("guest_handoff_unlock_prompt_title", "Unlock Guest Mode")
    val unlockPromptSubtitle = viewerStringResource(
        "guest_handoff_unlock_prompt_subtitle",
        "Verify your identity to restore full account access",
    )
    val unlockCancelledMessage = viewerStringResource(
        "guest_handoff_unlock_cancelled",
        "Unlock cancelled. Guest Mode remains active.",
    )
    val unlockFailedMessage = viewerStringResource(
        "guest_handoff_unlock_failed",
        "Verification failed. Guest Mode remains active.",
    )
    val unavailableMessage = viewerStringResource(
        "guest_handoff_unavailable_notice",
        "Guest Mode requires a fingerprint, face unlock, or device screen lock in Android Settings.",
    )
    return {
        val currentCapability = dispatcher.capability(context)
        BiometricGatePolicy.dispatchGuestHandoffExit(
            guestHandoffActive = true,
            capability = currentCapability,
            prompt = { onResult ->
                dispatcher.authenticate(
                    context,
                    unlockPromptTitle,
                    unlockPromptSubtitle,
                    onResult,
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
                        val _ = snackbarHostState?.showSnackbar(message)
                    }
                }
            },
        )
    }
}

@Composable
private fun rememberPrivacyShieldTapAction(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    snackbarHostState: SnackbarHostState?,
): () -> Unit {
    val coroutineScope = rememberCoroutineScope()
    val recordingLockedMessage = viewerStringResource(
        "privacy_shield_topbar_recording_locked_snackbar",
        "Privacy Shield stays active automatically while screen recording is in progress.",
    )
    val guestHandoffLockedMessage = viewerStringResource(
        "guest_handoff_privacy_shield_locked_snackbar",
        "Privacy Shield is locked on while Guest Mode is active.",
    )
    return {
        when (
            PrivacyShieldPolicy.handleHeaderPillTap(privacyShield) {
                host.setPrivacyShieldManualEnabled(false)
            }
        ) {
            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE -> {
                val _ = coroutineScope.launch {
                    val _ = snackbarHostState?.showSnackbar(recordingLockedMessage)
                }
            }

            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE -> {
                val _ = coroutineScope.launch {
                    val _ = snackbarHostState?.showSnackbar(guestHandoffLockedMessage)
                }
            }

            PrivacyShieldPolicy.HeaderTapOutcome.DISABLED_MANUAL,
            PrivacyShieldPolicy.HeaderTapOutcome.NO_OP,
            -> Unit
        }
    }
}

/**
 * Maximum width in [Dp] enforced by [ShellTopBarFrame] when clamped to the leading pane in `BOOK`
 * foldable posture, or `null` when unclamped. Header action bars read this so action buttons fold
 * into overflow according to the clamped bar width rather than the full dual-pane window width.
 */
val LocalShellTopBarMaxWidthDp = compositionLocalOf<Dp?> { null }

/**
 * Shared overflow action button (`>= 48.dp` touch target) exposing audio, active safety controls,
 * and—when Guest Handoff Mode is inactive—all five global header actions (Balance, Notifications,
 * Theme & Layout, My Profile, Log Out) plus the logout confirmation dialog whenever a shell omits
 * its top header bar (either merged into a start rail or collapsed into a compact bottom bar).
 */
@Composable
fun ShellCompactHeaderOverflowMenu(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    iconTint: Color = LocalContentColor.current,
    triggerMinSize: Dp = 48.dp,
) {
    val guestHandoffState by state.host.guestHandoffState.collectAsStateWithLifecycle()
    val guestHandoffActive = guestHandoffState.active
    val pocketModeEnabled by state.host.pocketModeEnabled.collectAsStateWithLifecycle()
    val privacyShield by state.host.privacyShieldState.collectAsStateWithLifecycle()
    val audioSettings by state.host.audioSettings.collectAsStateWithLifecycle()
    val parcelAudioState by state.host.parcelAudio.state.collectAsStateWithLifecycle()
    val voice = state.host.session.voice
    val voiceState by voice.state.collectAsStateWithLifecycle()
    val activeSpeakers by voice.activeSpeakerCount.collectAsStateWithLifecycle()
    val voiceMicMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
    val voiceListenOnly by voice.listenOnly.collectAsStateWithLifecycle()
    val voiceModeratorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
    val voicePttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
    val voicePttActive by voice.pttActive.collectAsStateWithLifecycle()
    val activeCallLabel by state.host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
    val presenceStatus = state.host.session.presenceConfig.collectAsStateWithLifecycle().value.status
    val unreadCount by state.host.session.unreadNotificationCount.collectAsStateWithLifecycle()
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    var showFallbackSoundSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(guestHandoffActive) {
        if (guestHandoffActive && showLogoutConfirm) {
            showLogoutConfirm = false
        }
    }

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
    val visibleUnreadCount = if (guestHandoffActive) 0 else unreadCount.coerceAtLeast(0)

    val resolvedSnack = LocalSnackbarHostState.current ?: state.snack
    val onUnlockGuestHandoff = rememberGuestHandoffUnlockAction(
        host = state.host,
        snackbarHostState = resolvedSnack,
    )
    val onTapPrivacyShield = rememberPrivacyShieldTapAction(
        host = state.host,
        privacyShield = privacyShield,
        snackbarHostState = resolvedSnack,
    )

    val notificationsLabel = if (unreadCount > 0) {
        viewerStringResource("shell_topbar_notifications_count", "Notifications (%1\$d)", unreadCount)
    } else {
        viewerStringResource("shell_notification_center_notifications", "Notifications")
    }
    val soundMixerLabel = viewerStringResource("shell_login_sound", "Sound")
    val soundLabel = if (audioSettings.masterMuted) {
        viewerStringResource("service_action_unmute_audio", "Unmute world audio")
    } else {
        viewerStringResource("service_action_mute_audio", "Mute world audio")
    }
    val soundIcon = if (audioSettings.masterMuted) {
        LinkpointIcons.Media.VolumeMuted
    } else {
        LinkpointIcons.Media.VolumeOn
    }
    val presenceStatusLabel = presenceStatus.localizedLabel()
    val accountHubLabel = viewerStringResource("shell_root_account_menu", "Account menu (%1\$s)", presenceStatusLabel)
    val pocketModeLabel = if (pocketModeEnabled) {
        viewerStringResource("pocket_mode_resume_3d_world", "Resume 3D World")
    } else {
        viewerStringResource("pocket_mode_quick_prefs_title", "Pocket 3D-Off Mode")
    }
    val privacyShieldLabel = when {
        privacyShield.screenRecordingActive -> viewerStringResource(
            "privacy_shield_topbar_recording_action",
            "Show screen recording protection status",
        )

        privacyShield.guestHandoffActive -> viewerStringResource(
            "privacy_shield_topbar_pill_cd",
            "Privacy Shield",
        )

        else -> viewerStringResource(
            "privacy_shield_topbar_turn_off_action",
            "Turn off Privacy Shield",
        )
    }
    val unlockGuestModeLabel = viewerStringResource("guest_handoff_topbar_unlock_action", "Unlock Guest Mode")
    val hiddenLocationLabel = viewerStringResource("shell_root_location_hidden", "Location Hidden")
    val themeAndLayoutLabel = viewerStringResource("shell_root_theme_and_layout", "Theme and layout")
    val myProfileLabel = viewerStringResource("shell_root_my_profile", "My Profile")
    val logOutLabel = viewerStringResource("shell_root_log_out", "Log Out")
    val parcelStatus = state.parcelStatus
    val onOpenParcelStatus = state.onOpenParcelStatus

    val unreadStateLabel = if (visibleUnreadCount > 0) {
        viewerPluralStringResource(
            "shell_tab_unread_count",
            "%1\$d unread",
            "%1\$d unread",
            visibleUnreadCount,
            visibleUnreadCount,
        )
    } else {
        null
    }
    val audioStateLabel = when (soundIndicator.state) {
        HeaderSoundState.ERROR -> viewerStringResource("social_voice_pill_error", "Audio error")

        HeaderSoundState.MASTER_MUTED -> viewerStringResource("world_sound_world_audio_muted", "WORLD AUDIO MUTED")

        HeaderSoundState.VOICE_LIVE -> when {
            !activeCallLabel.isNullOrBlank() -> activeCallLabel.orEmpty()
            voiceModeratorMuted -> viewerStringResource("social_voice_pill_mod_muted", "Muted by moderator")
            voiceListenOnly -> viewerStringResource("social_voice_pill_listen_only", "Listen only")
            voicePttEnabled && !voicePttActive -> viewerStringResource("social_voice_pill_ptt", "Push to talk")
            activeSpeakers > 0 -> viewerStringResource("social_voice_pill_live_count", "Live (%1\$d)", activeSpeakers)
            voiceMicMuted -> viewerStringResource("social_voice_pill_muted", "Mic muted")
            else -> viewerStringResource("social_voice_pill_live", "Live")
        }

        HeaderSoundState.MUSIC_ACTIVE -> viewerStringResource("parcel_audio_bar_badge_live", "LIVE")

        HeaderSoundState.IDLE -> null
    }
    val triggerStateDescription = listOfNotNull(unreadStateLabel, audioStateLabel)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(", ")

    val performUiAudio = rememberUiAudioPerformer()
    val headerActions = buildList {
        if (guestHandoffActive) {
            add(
                OverflowMenuAction(
                    label = unlockGuestModeLabel,
                    icon = LinkpointIcons.System.Locked,
                    onClick = onUnlockGuestHandoff,
                    testTag = "topbar_guest_handoff_unlock_menu_item",
                ),
            )
        }
        if (parcelStatus != null && onOpenParcelStatus != null) {
            val parcelStatusLabel = if (parcelStatus.hideLocation || guestHandoffActive) {
                hiddenLocationLabel
            } else {
                parcelStatus.parcelName?.takeIf { it.isNotBlank() }
                    ?: parcelStatus.regionName?.takeIf { it.isNotBlank() }
                    ?: "—"
            }
            add(
                OverflowMenuAction(
                    label = parcelStatusLabel,
                    icon = LinkpointIcons.Status.Info,
                    onClick = onOpenParcelStatus,
                    testTag = "topbar_parcel_status_menu_item",
                    // ui-audio-quiet: parcel status sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
        add(
            OverflowMenuAction(
                label = soundMixerLabel,
                icon = soundIndicator.icon,
                onClick = {
                    val onOpenSound = state.onOpenSoundSheet
                    if (onOpenSound != null) {
                        onOpenSound()
                    } else {
                        showFallbackSoundSheet = true
                    }
                },
                testTag = "topbar_sound_sheet_menu_item",
                // ui-audio-quiet: sound sheet emits modal transition audio
                playInteractionSound = false,
            ),
        )
        add(
            OverflowMenuAction(
                label = soundLabel,
                icon = soundIcon,
                onClick = {
                    state.host.toggleMasterMute()
                    if (!state.host.audioSettings.value.masterMuted) {
                        performUiAudio(UiInteractionSound.TOGGLE_ON)
                    }
                },
                testTag = "topbar_sound_mute_menu_item",
                playInteractionSound = false,
            ),
        )
        if (!guestHandoffActive) {
            add(
                OverflowMenuAction(
                    label = pocketModeLabel,
                    icon = LinkpointIcons.Inventory.Object,
                    onClick = { state.host.setPocketModeEnabled(!pocketModeEnabled) },
                    testTag = "topbar_pocket_mode_menu_item",
                ),
            )
        }
        if (privacyShield.isActive) {
            add(
                OverflowMenuAction(
                    label = privacyShieldLabel,
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = onTapPrivacyShield,
                    testTag = "topbar_privacy_shield_menu_item",
                ),
            )
        }
        if (!guestHandoffActive) {
            state.onOpenAccountHub?.let { openAccountHub ->
                add(
                    OverflowMenuAction(
                        label = accountHubLabel,
                        icon = LinkpointIcons.Avatar.AccountCircle,
                        onClick = openAccountHub,
                        testTag = "topbar_account_hub_menu_item",
                        // ui-audio-quiet: account hub sheet emits modal transition audio
                        playInteractionSound = false,
                    ),
                )
            }
            add(
                OverflowMenuAction(
                    label = state.balance,
                    icon = LinkpointIcons.System.Wallet,
                    onClick = state.onOpenBalance,
                    testTag = "topbar_balance_pill",
                    // ui-audio-quiet: balance dialog emits modal transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = notificationsLabel,
                    icon = LinkpointIcons.Comms.Notifications,
                    onClick = state.host::openNotificationDrawer,
                    testTag = "topbar_notifications_menu_item",
                    // ui-audio-quiet: notification drawer emits modal transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = themeAndLayoutLabel,
                    icon = LinkpointIcons.System.ThemeStudio,
                    onClick = state.onOpenAppearance,
                    testTag = "topbar_appearance_button",
                    // ui-audio-quiet: appearance sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = myProfileLabel,
                    icon = LinkpointIcons.Avatar.AccountCircle,
                    onClick = state.onOpenMyProfile,
                    testTag = "topbar_my_profile_button",
                    // ui-audio-quiet: profile sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = logOutLabel,
                    icon = LinkpointIcons.System.Logout,
                    onClick = { showLogoutConfirm = true },
                    destructive = true,
                    testTag = "topbar_logout_button",
                    // ui-audio-quiet: logout confirmation dialog emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
    }

    val cs = MaterialTheme.colorScheme
    val triggerBadge: (@Composable () -> Unit)? = when {
        visibleUnreadCount > 0 -> {
            {
                ShellTabBadge(
                    count = visibleUnreadCount,
                    destination = NavDestination.MORE,
                    modifier = Modifier.clearAndSetSemantics {
                        testTag = "${triggerTestTag}_badge"
                    },
                )
            }
        }

        soundIndicator.state != HeaderSoundState.IDLE -> {
            val statusColor = when (soundIndicator.state) {
                HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> cs.error
                HeaderSoundState.VOICE_LIVE, HeaderSoundState.MUSIC_ACTIVE -> cs.primary
                HeaderSoundState.IDLE -> cs.primary
            }
            val statusContentColor = when (soundIndicator.state) {
                HeaderSoundState.ERROR, HeaderSoundState.MASTER_MUTED -> cs.onError
                HeaderSoundState.VOICE_LIVE, HeaderSoundState.MUSIC_ACTIVE -> cs.onPrimary
                HeaderSoundState.IDLE -> cs.onPrimary
            }
            {
                val badgeInset = LocalLinkpointDensity.current.compactSpacing
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = statusColor,
                    contentColor = statusContentColor,
                    applySurfaceTreatment = false,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .padding(top = badgeInset, end = badgeInset)
                        .size(10.dp)
                        .clearAndSetSemantics {
                            testTag = "${triggerTestTag}_audio_badge"
                        },
                ) {}
            }
        }

        else -> null
    }

    ThemedOverflowActionMenu(
        actions = headerActions,
        modifier = modifier,
        contentDescription = viewerStringResource("inventory_preview_more_actions", "More actions"),
        iconTint = iconTint,
        triggerTestTag = triggerTestTag,
        menuTestTag = menuTestTag,
        triggerMinSize = triggerMinSize,
        stateDescription = triggerStateDescription,
        triggerBadge = triggerBadge,
    )

    if (showFallbackSoundSheet) {
        UnifiedSoundSheetDialog(
            host = state.host,
            onDismiss = { showFallbackSoundSheet = false },
            voiceContent = {},
        )
    }

    if (!guestHandoffActive && showLogoutConfirm) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("shell_root_confirm_logout_title", "Log Out?"),
            message = viewerStringResource(
                "shell_root_confirm_logout_message",
                "Disconnect from the current Second Life / OpenSim session and return to the login screen?",
            ),
            confirmLabel = logOutLabel,
            onConfirm = {
                showLogoutConfirm = false
                state.onLogout()
            },
            onDismiss = { showLogoutConfirm = false },
            confirmTestTag = "topbar_logout_confirm",
        )
    }
}

/**
 * Shared rail-header action section for viewports where the top header bar is omitted and global
 * header actions (Balance, Notifications, Theme & Layout, My Profile, Log Out) fold into the start
 * rail.
 *
 * When safety modes (Guest Handoff, Pocket Mode, or Privacy Shield) are active, compact `>= 48.dp`
 * status/unlock triggers render above the overflow trigger matching [HeaderActionIcons] gating
 * rules while keeping the default unlocked rail header height unchanged (`48.dp`).
 *
 * When [topContent] is provided, it renders centered above the safety triggers and overflow trigger
 * inside a single semantic heading [Column] so narrow slim rails (such as LCARS `76.dp`) give
 * badges the full rail width while keeping every `48.dp` touch target intact.
 */
@Composable
fun ShellCompactRailHeaderSection(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    headerTestTag: String = "shell_compact_rail_header",
    triggerTestTag: String = "shell_rail_header_actions_button",
    menuTestTag: String = "shell_rail_header_actions_menu",
    iconTint: Color = LocalContentColor.current,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    topContent: (@Composable ColumnScope.() -> Unit)? = null,
    topContentSpacing: Dp = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    ),
) {
    val guestHandoffState by state.host.guestHandoffState.collectAsStateWithLifecycle()
    val guestHandoffActive = guestHandoffState.active
    val pocketModeEnabled by state.host.pocketModeEnabled.collectAsStateWithLifecycle()
    val privacyShield by state.host.privacyShieldState.collectAsStateWithLifecycle()
    val showPocketModePill = !guestHandoffActive && pocketModeEnabled
    val hasActiveSafetyPills = guestHandoffActive || showPocketModePill || privacyShield.isActive

    val resolvedSnack = LocalSnackbarHostState.current ?: state.snack
    val onUnlockGuestHandoff = rememberGuestHandoffUnlockAction(
        host = state.host,
        snackbarHostState = resolvedSnack,
    )
    val onTapPrivacyShield = rememberPrivacyShieldTapAction(
        host = state.host,
        privacyShield = privacyShield,
        snackbarHostState = resolvedSnack,
    )

    if (topContent != null || hasActiveSafetyPills) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(topContentSpacing),
        ) {
            topContent?.invoke(this)
            if (guestHandoffActive) {
                GuestHandoffHeaderPill(
                    compact = true,
                    onClick = onUnlockGuestHandoff,
                )
            }
            if (showPocketModePill) {
                PocketModeHeaderPill(
                    compact = true,
                    onClick = { state.host.setPocketModeEnabled(false) },
                )
            }
            if (privacyShield.isActive) {
                PrivacyShieldHeaderPill(
                    privacyShield = privacyShield,
                    compact = true,
                    onClick = onTapPrivacyShield,
                )
            }
            if (leadingContent != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leadingContent()
                    ShellCompactHeaderOverflowMenu(
                        state = state,
                        triggerTestTag = triggerTestTag,
                        menuTestTag = menuTestTag,
                        iconTint = iconTint,
                    )
                }
            } else {
                ShellCompactHeaderOverflowMenu(
                    state = state,
                    triggerTestTag = triggerTestTag,
                    menuTestTag = menuTestTag,
                    iconTint = iconTint,
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .linkpointHeading()
                .testTag(headerTestTag),
            horizontalArrangement = if (leadingContent != null) Arrangement.SpaceEvenly else Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leadingContent?.invoke(this)
            ShellCompactHeaderOverflowMenu(
                state = state,
                triggerTestTag = triggerTestTag,
                menuTestTag = menuTestTag,
                iconTint = iconTint,
            )
        }
    }
}

/**
 * Preserves [ErrorRecoveryBanner] at the top of the shell body whenever the top bar is omitted
 * (whether header actions were merged into the start rail or collapsed into the compact bottom
 * bar).
 */
@Composable
fun ShellCompactMergedHeaderContent(
    host: ViewerHost,
    merged: Boolean,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        if (merged) {
            ShellTopBarFrame(
                host = host,
                applyStatusBarsPadding = false,
            ) {}
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

private const val SHELL_STACKED_WORDMARK_LINE_TOP = "LINK"
private const val SHELL_STACKED_WORDMARK_LINE_BOTTOM = "POINT"

/**
 * Shared stacked two-line rail monogram ("LINK" / "POINT") used by architectural rail shells.
 * Renders in [ShellChromeState.layout]'s `displayFontFamily` at `0.2.em` letter spacing, merges
 * descendants under [ViewerResourceBridge.stringResByName("shell_logo_content_description", "Linkpoint logo")], and enforces
 * [ShellChromeState.look]'s text contrast floor against [surfaceColor].
 */
@Composable
fun ShellStackedRailWordmark(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    foregroundColor: Color = MaterialTheme.colorScheme.onSurface,
    surfaceColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val wordmarkColor = ColorContrast.ensureMinContrast(
        fg = foregroundColor,
        bg = surfaceColor,
        minRatio = state.look.textFloor,
    )
    val wordmarkContentDescription = stringResource(ViewerResourceBridge.stringResByName("shell_logo_content_description", "Linkpoint logo"))
    val wordmarkStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = state.layout.displayFontFamily,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.em,
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = wordmarkContentDescription
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_TOP,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = SHELL_STACKED_WORDMARK_LINE_BOTTOM,
            style = wordmarkStyle,
            color = wordmarkColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Renders a shell header alongside its bottom hairline divider. In compact height ([overlayRule]
 * true), the divider overlays the bottom edge of the header box so the total top bar height stays
 * at or below `48.dp` without shrinking `48.dp` interactive touch targets.
 */
@Composable
fun ShellHeaderWithBottomRule(
    overlayRule: Boolean,
    rule: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (overlayRule) {
        Box(Modifier.fillMaxWidth()) {
            content()
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                rule()
            }
        }
    } else {
        content()
        rule()
    }
}

const val SHELL_TOP_BAR_FRAME_TEST_TAG: String = "shell_top_bar_frame"

/**
 * Shared top-bar frame that anchors [ErrorRecoveryBanner] inside the `Scaffold` `topBar` slot
 * with top and horizontal safe-area insets (status bar, desktop caption bar, and display cutouts)
 * across all 17 shells.
 */
@Composable
fun ShellTopBarFrame(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    applyStatusBarsPadding: Boolean = true,
    applySurfaceTreatment: Boolean = false,
    bannerOutsideSurface: Boolean = false,
    bannerOutsideSurfaceGap: Dp = LocalLinkpointDensity.current.microSpacing,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    shape: Shape = RectangleShape,
    border: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    glassAlpha: Float = 0.82f,
    cornerRadius: Dp? = null,
    clampToBookLeadingPane: Boolean = true,
    availableWidthDpOverride: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowWidthDp = rememberWindowWidthDp()
    val useStartRail = LocalShellCompactHeightPolicy.current.useStartRail
    val bookLeadingPaneWidthDp = if (clampToBookLeadingPane) {
        rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    } else {
        null
    }
    var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
    val fallbackRailWidthDp = if (bookLeadingPaneWidthDp != null && useStartRail) {
        rememberAdaptiveRailWidth(
            resolvePackRailBaseWidth(LpLayoutModel.geometryFor(LocalLinkpointLayout.current.key)),
        )
    } else {
        0.dp
    }
    val bookTopBarMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
        resolveBookLeadingPaneCanopyMaxWidth(
            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
            useStartRail = useStartRail,
            startRailWidthDp = leadingOffsetDp ?: fallbackRailWidthDp,
            horizontalPadding = if (!useStartRail) leadingOffsetDp ?: 0.dp else 0.dp,
        )
    } else {
        null
    }
    val resolvedTopBarMaxWidthDp = availableWidthDpOverride?.coerceAtLeast(0.dp) ?: bookTopBarMaxWidthDp
    val bookClampModifier = if (bookTopBarMaxWidthDp != null) {
        Modifier.widthIn(max = bookTopBarMaxWidthDp)
    } else {
        Modifier
    }
    val statusBarPaddingModifier = when {
        !applyStatusBarsPadding -> Modifier
        bookTopBarMaxWidthDp != null -> Modifier.safeBookLeadingTopBarPadding(useStartRail = useStartRail)
        else -> Modifier.safeTopBarPadding()
    }
    val topBarContent: @Composable () -> Unit = {
        if (!applySurfaceTreatment) {
            Column(
                modifier = bookClampModifier
                    .then(modifier)
                    .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                    .fillMaxWidth()
                    .then(statusBarPaddingModifier),
            ) {
                ErrorRecoveryBanner(host)
                if (contentModifier === Modifier) {
                    content()
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(contentModifier),
                        content = content,
                    )
                }
            }
        } else {
            val cs = MaterialTheme.colorScheme
            val fallbackColor = if (containerColor != Color.Unspecified) containerColor else cs.surfaceContainer
            val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else cs.onSurface
            if (bannerOutsideSurface) {
                val bannerActive = rememberErrorRecoveryBannerActive(host)
                Column(
                    modifier = bookClampModifier
                        .then(modifier)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                        .fillMaxWidth()
                        .then(statusBarPaddingModifier),
                    verticalArrangement = if (bannerActive && bannerOutsideSurfaceGap > 0.dp) {
                        Arrangement.spacedBy(bannerOutsideSurfaceGap)
                    } else {
                        Arrangement.Top
                    },
                ) {
                    ErrorRecoveryBanner(host)
                    DecoratedChromeSurface(
                        color = fallbackColor,
                        contentColor = resolvedContentColor,
                        shape = shape,
                        border = border,
                        tonalElevation = tonalElevation,
                        shadowElevation = shadowElevation,
                        applySurfaceTreatment = true,
                        glassAlpha = glassAlpha,
                        cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(containerModifier),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(contentModifier),
                            content = content,
                        )
                    }
                }
            } else {
                DecoratedChromeSurface(
                    color = fallbackColor,
                    contentColor = resolvedContentColor,
                    shape = shape,
                    border = border,
                    tonalElevation = tonalElevation,
                    shadowElevation = shadowElevation,
                    applySurfaceTreatment = true,
                    glassAlpha = glassAlpha,
                    cornerRadius = cornerRadius ?: if (shape == RectangleShape) 0.dp else null,
                    modifier = bookClampModifier
                        .fillMaxWidth()
                        .then(containerModifier)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG),
                ) {
                    Column(
                        modifier = modifier
                            .fillMaxWidth()
                            .then(statusBarPaddingModifier),
                    ) {
                        ErrorRecoveryBanner(host)
                        if (contentModifier === Modifier) {
                            content()
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(contentModifier),
                                content = content,
                            )
                        }
                    }
                }
            }
        }
    }
    if (bookTopBarMaxWidthDp != null) {
        CompositionLocalProvider(LocalShellTopBarMaxWidthDp provides resolvedTopBarMaxWidthDp) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                contentAlignment = Alignment.TopStart,
            ) {
                topBarContent()
            }
        }
    } else if (resolvedTopBarMaxWidthDp != null) {
        CompositionLocalProvider(LocalShellTopBarMaxWidthDp provides resolvedTopBarMaxWidthDp) {
            topBarContent()
        }
    } else {
        topBarContent()
    }
}

/**
 * Shared region title text composable that attaches `Modifier.semantics { heading() }`
 * for consistent TalkBack heading navigation across all 17 shells.
 */
@Composable
fun ShellTitleHeading(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign? = null,
    contentDescription: String? = null,
    semanticText: String? = null,
) {
    val headingModifier = if (semanticText != null) {
        modifier.clearAndSetSemantics {
            heading()
            this.text = AnnotatedString(semanticText)
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    } else {
        modifier.semantics {
            heading()
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    }
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign,
        modifier = headingModifier,
    )
}

/**
 * Selectable tab container with background, optional border, content color, and shape-matched
 * focus ring. Uses [Box] instead of non-clickable Material3 [Surface] so pointer events are never
 * intercepted before [shellTabSelectable].
 */
@Composable
fun ShellTabSurface(
    selected: Boolean,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = LocalLinkpointLook.current.navIndicatorShape,
    contentColor: Color = LocalContentColor.current,
    border: BorderStroke? = null,
    contentAlignment: Alignment = Alignment.Center,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color, shape)
            .then(if (border != null) Modifier.themedBorder(border = border, shape = shape) else Modifier)
            .shellTabSelectable(
                selected = selected,
                shape = shape,
                onClick = onClick,
                interactionSource = interactionSource,
            ),
        contentAlignment = contentAlignment,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}
