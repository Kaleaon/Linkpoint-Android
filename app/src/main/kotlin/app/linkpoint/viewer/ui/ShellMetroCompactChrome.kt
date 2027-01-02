package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

val METRO_COMPACT_HEADER_MIN_HEIGHT: Dp = 48.dp
val METRO_COMPACT_APPBAR_MIN_HEIGHT: Dp = 48.dp
internal val METRO_COMPACT_APPBAR_MORE_BUTTON_WIDTH: Dp = 48.dp
internal val METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH: Dp = 96.dp
internal val METRO_COMPACT_APPBAR_FULL_STATUS_MIN_WIDTH: Dp = 120.dp
internal val METRO_COMPACT_APPBAR_BALANCE_ONLY_WIDTH_THRESHOLD: Dp = 320.dp
internal val METRO_COMPACT_APPBAR_PILL_SLOT_WIDTH: Dp = 50.dp
internal val METRO_COMPACT_APPBAR_SOUND_SLOT_WIDTH: Dp = 50.dp
internal val METRO_COMPACT_APPBAR_ICON_SLOT_WIDTH: Dp = 48.dp

/**
 * Deterministic horizontal width-budget allocation for [MetroCompactAppBarRow] in compact World
 * mode. Reserves [METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH] for `metro_appbar_status_text` and
 * [METRO_COMPACT_APPBAR_MORE_BUTTON_WIDTH] for `metro_appbar_more_button` before allocating
 * inline slots to [HeaderActionIcons].
 */
@Immutable
internal data class MetroCompactAppBarWidthBudget(
    val availableWidthDp: Dp,
    val remainingStatusWidthDp: Dp,
    val preferBalanceOnlyStatus: Boolean,
    val slotVisibility: HeaderActionSlotVisibility,
    val foldedGuestHandoff: Boolean = false,
    val foldedPocketMode: Boolean,
    val foldedPrivacyShield: Boolean,
    val foldedSound: Boolean,
    val foldedNotifications: Boolean,
    val foldedAccountHub: Boolean,
)

internal fun resolveMetroCompactAppBarAvailableWidthDp(
    localAvailableWidthDp: Dp?,
    constraintMaxWidthDp: Dp,
    fallbackWidthDp: Dp,
): Dp {
    val finiteConstraint = constraintMaxWidthDp.takeIf { it != Dp.Infinity && it > 0.dp }
    val validLocal = localAvailableWidthDp?.takeIf { it != Dp.Infinity && it > 0.dp }
    return when {
        validLocal != null && finiteConstraint != null -> minOf(validLocal, finiteConstraint)
        finiteConstraint != null -> finiteConstraint
        validLocal != null -> validLocal
        else -> fallbackWidthDp.coerceAtLeast(0.dp)
    }
}

/**
 * Computes which [HeaderActionIcons] slots stay inline vs. fold into [ThemedOverflowActionMenu]
 * so `metro_appbar_status_text` keeps at least [METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH] and
 * `metro_appbar_more_button` stays unclipped with a `48.dp` touch target across phone widths,
 * density profiles, active safety pills, and narrow foldable book panes.
 *
 * Allocation priority (highest kept inline first):
 * 1. `metro_appbar_more_button` (always pinned)
 * 2. Active safety pills (`GuestHandoffHeaderPill`, `PocketModeHeaderPill`, `PrivacyShieldHeaderPill`)
 * 3. Account Hub (`topbar_account_hub_button`)
 * 4. Notifications (`topbar_notifications_button`)
 * 5. Sound (`topbar_sound_button`)
 */
internal fun resolveMetroCompactAppBarWidthBudget(
    availableWidthDp: Dp,
    startPadding: Dp,
    endPadding: Dp,
    itemSpacing: Dp,
    hasHost: Boolean,
    pocketModeEnabled: Boolean,
    privacyShieldActive: Boolean,
    guestHandoffActive: Boolean = false,
): MetroCompactAppBarWidthBudget {
    val horizontalOverhead = startPadding + endPadding + itemSpacing
    val nonTrailingReserved = horizontalOverhead + METRO_COMPACT_APPBAR_MORE_BUTTON_WIDTH
    var remainingForTrailing = (availableWidthDp - nonTrailingReserved - METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH)
        .coerceAtLeast(0.dp)
    var allocatedTrailingWidth = 0.dp

    fun tryAllocate(needed: Boolean, slotWidth: Dp): Boolean {
        if (!needed) return false
        if (remainingForTrailing >= slotWidth) {
            remainingForTrailing -= slotWidth
            allocatedTrailingWidth += slotWidth
            return true
        }
        return false
    }

    val guestHandoffEligible = hasHost && guestHandoffActive
    val pocketEligible = hasHost && !guestHandoffActive && pocketModeEnabled
    val privacyEligible = hasHost && privacyShieldActive
    val accountHubEligible = !guestHandoffActive
    val notificationsEligible = hasHost && !guestHandoffActive
    val soundEligible = hasHost

    val showGuestHandoffPill = tryAllocate(guestHandoffEligible, METRO_COMPACT_APPBAR_PILL_SLOT_WIDTH)
    val showPocketModePill = tryAllocate(pocketEligible, METRO_COMPACT_APPBAR_PILL_SLOT_WIDTH)
    val showPrivacyShieldPill = tryAllocate(privacyEligible, METRO_COMPACT_APPBAR_PILL_SLOT_WIDTH)
    val showAccountHubButton = tryAllocate(accountHubEligible, METRO_COMPACT_APPBAR_ICON_SLOT_WIDTH)
    val showNotificationsButton = tryAllocate(notificationsEligible, METRO_COMPACT_APPBAR_ICON_SLOT_WIDTH)
    val showSoundButton = tryAllocate(soundEligible, METRO_COMPACT_APPBAR_SOUND_SLOT_WIDTH)

    val remainingStatusWidthDp = (availableWidthDp - nonTrailingReserved - allocatedTrailingWidth)
        .coerceAtLeast(0.dp)
    val preferBalanceOnlyStatus = availableWidthDp < METRO_COMPACT_APPBAR_BALANCE_ONLY_WIDTH_THRESHOLD ||
        remainingStatusWidthDp < METRO_COMPACT_APPBAR_FULL_STATUS_MIN_WIDTH

    return MetroCompactAppBarWidthBudget(
        availableWidthDp = availableWidthDp,
        remainingStatusWidthDp = remainingStatusWidthDp,
        preferBalanceOnlyStatus = preferBalanceOnlyStatus,
        slotVisibility = HeaderActionSlotVisibility(
            showGuestHandoffPill = showGuestHandoffPill,
            showPocketModePill = showPocketModePill,
            showPrivacyShieldPill = showPrivacyShieldPill,
            showSoundButton = showSoundButton,
            showNotificationsButton = showNotificationsButton,
            showAccountHubButton = showAccountHubButton,
        ),
        foldedGuestHandoff = guestHandoffEligible && !showGuestHandoffPill,
        foldedPocketMode = pocketEligible && !showPocketModePill,
        foldedPrivacyShield = privacyEligible && !showPrivacyShieldPill,
        foldedSound = soundEligible && !showSoundButton,
        foldedNotifications = notificationsEligible && !showNotificationsButton,
        foldedAccountHub = accountHubEligible && !showAccountHubButton,
    )
}

/**
 * True on compact phones (`< 680.dp`) when viewing the live 3D [NavDestination.WORLD], where
 * Metro collapses the top eyebrow [ShellHeaderRow] and slims its pivot/app bars to `48.dp`.
 */
fun isMetroCompactWorldMode(state: ShellChromeState): Boolean = !state.isWide && state.selectedDestination == NavDestination.WORLD

/**
 * Resolves the minimum height of Metro's [ShellHeaderRow]: `48.dp` on compact phones to trim
 * non-World fixed chrome while preserving `48.dp` touch targets, and `toolbarHeight` on wide
 * viewports to preserve the `64.dp` Metro header contract.
 */
fun resolveMetroCompactHeaderMinHeight(
    isWide: Boolean,
    toolbarHeight: Dp,
): Dp = if (isWide) toolbarHeight else METRO_COMPACT_HEADER_MIN_HEIGHT

/**
 * Resolves the minimum height of `shell_metro_appbar`: `48.dp` on compact phones to keep total
 * non-Zen World chrome at or under `96.dp`, while preserving the pack's `dockBarHeightDp` contract
 * on wide viewports.
 */
fun resolveMetroCompactAppBarMinHeight(
    isWide: Boolean,
    dockBarHeight: Dp,
): Dp = if (isWide) dockBarHeight else METRO_COMPACT_APPBAR_MIN_HEIGHT

fun resolveMetroCompactPivotContentPadding(
    spacingUnit: Dp,
    compactPhoneMode: Boolean,
): PaddingValues = PaddingValues(
    start = spacingUnit.coerceIn(12.dp, 16.dp),
    end = (spacingUnit * 1.5f).coerceIn(16.dp, 24.dp),
    top = 0.dp,
    bottom = if (compactPhoneMode) 0.dp else (spacingUnit * 0.3f).coerceIn(2.dp, 6.dp),
)

@Composable
fun MetroCompactPivotTab(
    dest: NavDestination,
    active: Boolean,
    badgeCount: Int,
    compactPhoneMode: Boolean,
    navShape: Shape,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val verticalPadding = if (compactPhoneMode) {
        PaddingValues(vertical = 2.dp)
    } else {
        PaddingValues(top = 2.dp, bottom = 4.dp)
    }
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(navShape)
            .shellTabSelectable(
                selected = active,
                shape = navShape,
                onClick = onSelect,
            )
            .padding(verticalPadding)
            .testTag("nav_tab_${dest.testTagKey}"),
        verticalArrangement = if (compactPhoneMode) Arrangement.Center else Arrangement.Bottom,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                style = if (compactPhoneMode) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineLarge
                },
                fontWeight = FontWeight.Light,
                letterSpacing = if (compactPhoneMode) (-0.25).sp else (-0.5).sp,
                color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ShellTabBadge(
                count = badgeCount,
                destination = dest,
                active = active,
                activeTabContainerColor = cs.background,
                modifier = Modifier.padding(top = if (compactPhoneMode) 2.dp else LocalLinkpointDensity.current.microSpacing),
            )
        }
        Spacer(Modifier.height(if (compactPhoneMode) 2.dp else 3.dp))
        Box(
            modifier = Modifier
                .width(if (active) (if (compactPhoneMode) 36.dp else 44.dp) else 0.dp)
                .height(3.dp)
                .background(if (active) cs.primary else Color.Transparent),
        )
    }
}

/**
 * Computes Metro secondary overflow destinations by subtracting the active [visiblePivotDestinations]
 * from [NavDestination.ALL_ITEMS] so any destination absent from the pivot remains reachable.
 */
fun resolveMetroOverflowDestinations(
    visiblePivotDestinations: List<NavDestination> = NavDestination.COMPACT_PIVOT_ITEMS,
    allDestinations: List<NavDestination> = NavDestination.ALL_ITEMS,
): List<NavDestination> = allDestinations.filterNot { it in visiblePivotDestinations }

@Composable
fun metroOverflowMenuActions(
    state: ShellChromeState,
    includeHeaderActions: Boolean = false,
    pivotItems: List<NavDestination> = state.navLayout.pivotItems,
    foldedActions: List<OverflowMenuAction> = emptyList(),
): List<OverflowMenuAction> {
    val secondaryDestinations = if (pivotItems == state.navLayout.pivotItems) {
        state.navLayout.overflowItems
    } else {
        resolveMetroOverflowDestinations(
            visiblePivotDestinations = pivotItems,
            allDestinations = state.navLayout.wideItems,
        )
    }
    val openMenuMoreBadgeCount = resolveShellDestinationBadgesWithMoreRollup(
        baseBadges = state.destinationBadges,
        visibleNavDestinations = pivotItems + secondaryDestinations,
    )[NavDestination.MORE] ?: 0
    val balanceLabel = "${state.balance} · ${stringResource(ViewerResourceBridge.stringResByName("shell_root_refresh_balance"))}"
    val profileLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_my_profile"))
    val appearanceLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_theme_and_layout"))
    val logoutLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_log_out"))

    return buildList {
        for (dest in secondaryDestinations) {
            val destBadgeCount = if (dest == NavDestination.MORE) {
                openMenuMoreBadgeCount
            } else {
                state.badgeCount(dest)
            }
            add(
                OverflowMenuAction(
                    label = localizedTabLabel(
                        dest,
                        ShellTabLabelCasing.LOWERCASE,
                        allowCompactShortLabel = false,
                    ),
                    icon = dest.icon,
                    onClick = { state.onSelectDestination(dest) },
                    testTag = "metro_appbar_dest_${dest.testTagKey}",
                    // ui-audio-quiet: destination switch audio is dispatched centrally on route change
                    playInteractionSound = false,
                    trailingContent = if (destBadgeCount > 0) {
                        {
                            ShellTabBadge(
                                count = destBadgeCount,
                                destination = dest,
                                testTag = "metro_appbar_dest_${dest.testTagKey}_badge",
                            )
                        }
                    } else {
                        null
                    },
                ),
            )
        }
        if (foldedActions.isNotEmpty()) {
            addAll(foldedActions)
        }
        if (includeHeaderActions) {
            add(
                OverflowMenuAction(
                    label = balanceLabel,
                    icon = LinkpointIcons.System.Wallet,
                    onClick = state.onOpenBalance,
                    testTag = "metro_appbar_action_balance",
                    // ui-audio-quiet: balance modal emits transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = profileLabel,
                    icon = LinkpointIcons.Avatar.AccountCircle,
                    onClick = state.onOpenMyProfile,
                    testTag = "metro_appbar_action_profile",
                    // ui-audio-quiet: profile sheet emits transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = appearanceLabel,
                    icon = LinkpointIcons.System.ThemeStudio,
                    onClick = state.onOpenAppearance,
                    testTag = "metro_appbar_action_appearance",
                    // ui-audio-quiet: appearance sheet emits transition audio
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = logoutLabel,
                    icon = LinkpointIcons.System.Logout,
                    onClick = state.onLogout,
                    destructive = true,
                    testTag = "metro_appbar_action_logout",
                    // ui-audio-quiet: logout confirmation dialog emits transition audio
                    playInteractionSound = false,
                ),
            )
        }
    }
}

@Composable
internal fun metroFoldedHeaderOverflowActions(
    state: ShellChromeState,
    budget: MetroCompactAppBarWidthBudget,
    privacyShield: PrivacyShieldState,
    unreadNotificationCount: Int,
    doNotDisturb: Boolean,
    onOpenSound: () -> Unit,
    onOpenAccountHub: () -> Unit,
): List<OverflowMenuAction> {
    val host = state.host
    val coroutineScope = rememberCoroutineScope()
    val resolvedSnack = state.snack
    val onUnlockGuestHandoff = rememberGuestHandoffUnlockAction(
        host = host,
        snackbarHostState = resolvedSnack,
    )
    val presenceStatusLabel = rememberHeaderPresenceStatusLabel(host)
    val guestHandoffLabel = stringResource(R.string.guest_handoff_topbar_unlock_action)
    val pocketModeLabel = stringResource(ViewerResourceBridge.stringResByName("pocket_mode_resume_action"))
    val privacyShieldLabel = if (privacyShield.screenRecordingActive) {
        stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_recording_action)
    } else {
        stringResource(FeatureWorldToolsR.string.privacy_shield_topbar_turn_off_action)
    }
    val recordingLockedMessage = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_topbar_recording_locked_snackbar"))
    val soundLabel = stringResource(ViewerResourceBridge.stringResByName("shell_login_sound"))
    val notificationsLabel = stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_notifications"))
    val accountMenuLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_account_menu"), presenceStatusLabel)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val parcelStatus = state.parcelStatus
    val onOpenParcelStatus = state.onOpenParcelStatus

    return buildList {
        if (parcelStatus != null && onOpenParcelStatus != null) {
            val parcelStatusLabel = if (parcelStatus.hideLocation || privacyShield.guestHandoffActive) {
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
                    testTag = "metro_appbar_action_parcel_status",
                    // ui-audio-quiet: parcel status sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
        if (budget.foldedGuestHandoff) {
            add(
                OverflowMenuAction(
                    label = guestHandoffLabel,
                    icon = LinkpointIcons.System.Locked,
                    onClick = onUnlockGuestHandoff,
                    testTag = "metro_appbar_action_guest_handoff",
                    playInteractionSound = false,
                ),
            )
        }
        if (budget.foldedPocketMode) {
            add(
                OverflowMenuAction(
                    label = pocketModeLabel,
                    icon = LinkpointIcons.Inventory.Object,
                    onClick = { host.setPocketModeEnabled(false) },
                    testTag = "metro_appbar_action_pocket_mode",
                ),
            )
        }
        if (budget.foldedPrivacyShield) {
            val guestHandoffLockedMessage = stringResource(R.string.guest_handoff_privacy_shield_locked_snackbar)
            add(
                OverflowMenuAction(
                    label = privacyShieldLabel,
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = {
                        when (
                            PrivacyShieldPolicy.handleHeaderPillTap(privacyShield) {
                                host.setPrivacyShieldManualEnabled(false)
                            }
                        ) {
                            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE -> {
                                val _ = coroutineScope.launch {
                                    val _ = resolvedSnack.showSnackbar(recordingLockedMessage)
                                }
                            }

                            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_GUEST_HANDOFF_LOCKED_NOTICE -> {
                                val _ = coroutineScope.launch {
                                    val _ = resolvedSnack.showSnackbar(guestHandoffLockedMessage)
                                }
                            }

                            PrivacyShieldPolicy.HeaderTapOutcome.DISABLED_MANUAL,
                            PrivacyShieldPolicy.HeaderTapOutcome.NO_OP,
                            -> Unit
                        }
                    },
                    testTag = "metro_appbar_action_privacy_shield",
                ),
            )
        }
        if (budget.foldedSound) {
            add(
                OverflowMenuAction(
                    label = soundLabel,
                    icon = LinkpointIcons.Media.VolumeOn,
                    onClick = onOpenSound,
                    testTag = "metro_appbar_action_sound",
                    // ui-audio-quiet: sound sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
        if (budget.foldedNotifications) {
            add(
                OverflowMenuAction(
                    label = notificationsLabel,
                    icon = if (doNotDisturb) {
                        LinkpointIcons.Comms.NotificationsMuted
                    } else {
                        LinkpointIcons.Comms.Notifications
                    },
                    onClick = host::openNotificationDrawer,
                    testTag = "metro_appbar_action_notifications",
                    // ui-audio-quiet: notification drawer emits modal transition audio
                    playInteractionSound = false,
                    trailingContent = if (unreadNotificationCount > 0) {
                        {
                            ShellTabBadge(
                                count = unreadNotificationCount,
                                destination = NavDestination.MORE,
                                testTag = "metro_appbar_action_notifications_badge",
                            )
                        }
                    } else {
                        null
                    },
                ),
            )
        }
        if (budget.foldedAccountHub) {
            add(
                OverflowMenuAction(
                    label = accountMenuLabel,
                    icon = LinkpointIcons.Avatar.AccountCircle,
                    onClick = onOpenAccountHub,
                    testTag = "metro_appbar_action_account_hub",
                    // ui-audio-quiet: account hub sheet emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
    }
}

fun formatMetroCompactAppBarStatusText(
    destinationLabel: String,
    balance: String,
    compactWorldMode: Boolean,
    balanceFoldedIntoHeaderOverflow: Boolean,
    preferBalanceOnly: Boolean = false,
): String = if ((compactWorldMode || balanceFoldedIntoHeaderOverflow) && balance.isNotBlank()) {
    if (preferBalanceOnly) {
        balance
    } else {
        "$destinationLabel  ·  $balance"
    }
} else {
    destinationLabel
}

fun formatMetroOverflowStateDescription(
    activeOverflowLabel: String?,
    unreadLabel: String?,
): String? = when {
    activeOverflowLabel != null && unreadLabel != null -> "$activeOverflowLabel, $unreadLabel"
    activeOverflowLabel != null -> activeOverflowLabel
    unreadLabel != null -> unreadLabel
    else -> null
}

@Composable
fun MetroCompactAppBarRow(
    state: ShellChromeState,
    compactWorldMode: Boolean,
    balanceFoldedIntoHeaderOverflow: Boolean,
    pivotItems: List<NavDestination>,
) {
    val host = state.host
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens
    val localAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
    val fallbackWidthDp = state.viewportWidthDp?.takeIf { it > 0.dp } ?: rememberWindowWidthDp()
    val headerActionController = rememberHeaderActionIconsController(host)
    val guestHandoffActive = if (compactWorldMode) {
        host.guestHandoffState.collectAsStateWithLifecycle().value.active
    } else {
        false
    }
    val pocketModeEnabled = if (compactWorldMode) {
        host.pocketModeEnabled.collectAsStateWithLifecycle().value
    } else {
        false
    }
    val privacyShield = if (compactWorldMode) {
        host.privacyShieldState.collectAsStateWithLifecycle().value
    } else {
        PrivacyShieldState()
    }
    val unreadNotificationCount = if (compactWorldMode) {
        host.session.unreadNotificationCount.collectAsStateWithLifecycle().value
    } else {
        0
    }
    val doNotDisturb = if (compactWorldMode) {
        host.session.doNotDisturb.collectAsStateWithLifecycle().value
    } else {
        false
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val effectiveAvailableWidthDp = resolveMetroCompactAppBarAvailableWidthDp(
            localAvailableWidthDp = localAvailableWidthDp,
            constraintMaxWidthDp = maxWidth,
            fallbackWidthDp = fallbackWidthDp,
        )
        val widthBudget = if (compactWorldMode) {
            resolveMetroCompactAppBarWidthBudget(
                availableWidthDp = effectiveAvailableWidthDp,
                startPadding = density.sectionSpacing,
                endPadding = density.microSpacing,
                itemSpacing = lookDensity.listSpacing,
                hasHost = true,
                pocketModeEnabled = pocketModeEnabled,
                privacyShieldActive = privacyShield.isActive,
                guestHandoffActive = guestHandoffActive,
            )
        } else {
            null
        }
        val foldedActions = if (widthBudget != null) {
            metroFoldedHeaderOverflowActions(
                state = state,
                budget = widthBudget,
                privacyShield = privacyShield,
                unreadNotificationCount = unreadNotificationCount,
                doNotDisturb = doNotDisturb,
                onOpenSound = headerActionController::openSoundSheet,
                onOpenAccountHub = headerActionController::openAccountHub,
            )
        } else {
            emptyList()
        }
        val overflowActions = metroOverflowMenuActions(
            state = state,
            includeHeaderActions = false,
            pivotItems = pivotItems,
            foldedActions = foldedActions,
        )
        val foldedUnreadNotifications = if (widthBudget?.foldedNotifications == true) {
            unreadNotificationCount
        } else {
            0
        }
        val moreBadgeCount = state.badgeCount(NavDestination.MORE) + foldedUnreadNotifications
        val activeOverflowLabel = if (state.selectedDestination.pivotSelection(pivotItems) == null) {
            localizedTabLabel(
                state.selectedDestination,
                allowCompactShortLabel = false,
            )
        } else {
            null
        }
        val unreadLabel = if (moreBadgeCount > 0) {
            pluralStringResource(
                ViewerResourceBridge.pluralResByName("shell_tab_unread_count"),
                moreBadgeCount,
                moreBadgeCount,
            )
        } else {
            null
        }
        val overflowStateDescription = formatMetroOverflowStateDescription(
            activeOverflowLabel = activeOverflowLabel,
            unreadLabel = unreadLabel,
        )
        val preferBalanceOnly = widthBudget?.preferBalanceOnlyStatus
            ?: (effectiveAvailableWidthDp < METRO_COMPACT_APPBAR_BALANCE_ONLY_WIDTH_THRESHOLD)

        MetroCompactAppBarRow(
            statusText = formatMetroCompactAppBarStatusText(
                destinationLabel = localizedTabLabel(
                    state.selectedDestination,
                    ShellTabLabelCasing.LOWERCASE,
                    allowCompactShortLabel = false,
                ),
                balance = state.balance,
                compactWorldMode = compactWorldMode,
                balanceFoldedIntoHeaderOverflow = balanceFoldedIntoHeaderOverflow,
                preferBalanceOnly = preferBalanceOnly,
            ),
            actions = overflowActions,
            overflowStateDescription = overflowStateDescription,
            moreBadgeCount = moreBadgeCount,
            trailingActions = if (compactWorldMode && widthBudget != null) {
                {
                    HeaderActionIcons(
                        state = state,
                        forceCollapseSecondary = true,
                        slotVisibility = widthBudget.slotVisibility,
                        controller = headerActionController,
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
fun MetroCompactAppBarRow(
    statusText: String,
    actions: List<OverflowMenuAction>,
    overflowStateDescription: String? = null,
    moreBadgeCount: Int = 0,
    trailingActions: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .testTag("metro_appbar_status_text"),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            trailingActions?.invoke()
            ThemedOverflowActionMenu(
                actions = actions,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("tab_more")),
                triggerTestTag = "metro_appbar_more_button",
                stateDescription = overflowStateDescription,
                triggerBadge = if (moreBadgeCount > 0) {
                    {
                        ShellTabBadge(
                            count = moreBadgeCount,
                            destination = NavDestination.MORE,
                            modifier = Modifier.clearAndSetSemantics {
                                testTag = "nav_tab_badge_${NavDestination.MORE.testTagKey}"
                            },
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
internal fun MetroUltraCompactWorldOverflowActions(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
) {
    val host = state.host
    val headerActionController = rememberHeaderActionIconsController(host)
    val guestHandoffActive = host.guestHandoffState.collectAsStateWithLifecycle().value.active
    val pocketModeEnabled = host.pocketModeEnabled.collectAsStateWithLifecycle().value
    val privacyShield = host.privacyShieldState.collectAsStateWithLifecycle().value
    val unreadNotificationCount = host.session.unreadNotificationCount.collectAsStateWithLifecycle().value
    val doNotDisturb = host.session.doNotDisturb.collectAsStateWithLifecycle().value
    val allFoldedBudget = MetroCompactAppBarWidthBudget(
        availableWidthDp = 0.dp,
        remainingStatusWidthDp = 0.dp,
        preferBalanceOnlyStatus = true,
        slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
        foldedGuestHandoff = guestHandoffActive,
        foldedPocketMode = !guestHandoffActive && pocketModeEnabled,
        foldedPrivacyShield = privacyShield.isActive,
        foldedSound = true,
        foldedNotifications = !guestHandoffActive,
        foldedAccountHub = !guestHandoffActive,
    )
    val foldedHeaderActions = metroFoldedHeaderOverflowActions(
        state = state,
        budget = allFoldedBudget,
        privacyShield = privacyShield,
        unreadNotificationCount = unreadNotificationCount,
        doNotDisturb = doNotDisturb,
        onOpenSound = headerActionController::openSoundSheet,
        onOpenAccountHub = headerActionController::openAccountHub,
    )
    val balanceLabel = "${state.balance} · ${stringResource(ViewerResourceBridge.stringResByName("shell_root_refresh_balance"))}"
    val actions = buildList {
        if (!guestHandoffActive && state.balance.isNotBlank()) {
            add(
                OverflowMenuAction(
                    label = balanceLabel,
                    icon = LinkpointIcons.System.Wallet,
                    onClick = state.onOpenBalance,
                    testTag = "metro_appbar_action_balance",
                    // ui-audio-quiet: balance dialog emits modal transition audio
                    playInteractionSound = false,
                ),
            )
        }
        addAll(foldedHeaderActions)
    }
    val visibleUnreadNotificationCount = if (guestHandoffActive) 0 else unreadNotificationCount
    val unreadLabel = if (visibleUnreadNotificationCount > 0) {
        pluralStringResource(
            ViewerResourceBridge.pluralResByName("shell_tab_unread_count"),
            visibleUnreadNotificationCount,
            visibleUnreadNotificationCount,
        )
    } else {
        null
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderActionIcons(
            state = state,
            forceCollapseSecondary = true,
            slotVisibility = allFoldedBudget.slotVisibility,
            controller = headerActionController,
        )
        ThemedOverflowActionMenu(
            actions = actions,
            contentDescription = stringResource(ViewerResourceBridge.stringResByName("tab_more")),
            triggerTestTag = "metro_appbar_more_button",
            stateDescription = unreadLabel,
            triggerBadge = if (visibleUnreadNotificationCount > 0) {
                {
                    ShellTabBadge(
                        count = visibleUnreadNotificationCount,
                        destination = NavDestination.MORE,
                        modifier = Modifier.clearAndSetSemantics {
                            testTag = "metro_appbar_more_badge"
                        },
                    )
                }
            } else {
                null
            },
        )
    }
}
