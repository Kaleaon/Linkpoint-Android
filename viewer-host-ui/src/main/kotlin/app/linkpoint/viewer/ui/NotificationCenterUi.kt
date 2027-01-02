package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.PredictiveBackDrawerContainer
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.cappedFractionalWidth
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Resolved container and foreground colors for the Mark All Read action button. */
data class NotificationMarkAllReadButtonColors(
    val containerColor: Color,
    val contentColor: Color,
)

/**
 * Resolves container and content colors for the Notification Center "Mark All Read" button.
 * In Brutalist mode, produces a flat opaque container (`alpha == 1.0f`) paired with a
 * contrast-verified foreground (>= 4.5:1 AA, >= 7.0:1 AAA high-contrast); non-Brutalist packs
 * preserve their translucent subtle primary container tint and primary label color.
 */
fun resolveNotificationMarkAllReadButtonColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
): NotificationMarkAllReadButtonColors {
    val usesWireframeChrome = look.usesWireframeChromePolicy
    val containerColor = colorScheme.subtleContainerTint(
        tone = ContainerTone.PRIMARY,
        alpha = 0.18f,
        highContrast = look.highContrast,
        brutalist = usesWireframeChrome,
    )
    val contentColor = if (usesWireframeChrome) {
        ColorContrast.bestOnColor(
            container = containerColor,
            preferred = colorScheme.onPrimaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )
    } else {
        colorScheme.primary
    }
    return NotificationMarkAllReadButtonColors(
        containerColor = containerColor,
        contentColor = contentColor,
    )
}

/** Visual severity level for system/alert notification cards. */
enum class NotificationAlertSeverity {
    CRITICAL,
    WARNING,
    SUCCESS,
    INFO,
}

/** Classifies [NotificationCategory.ALERTS] records into severity accents for `SYSTEM` cards. */
fun resolveNotificationAlertSeverity(item: NotificationRecord): NotificationAlertSeverity? {
    if (item.category != NotificationCategory.ALERTS) return null
    return when {
        item.requiresCaution ||
            item.modal ||
            item.kind == NotificationKind.MISSED_VOICE_CALL ||
            (item.kind == NotificationKind.SIMULATOR_ALERT && RegionRestartAlertDetector.isRegionRestartAlert(item)) -> {
            NotificationAlertSeverity.CRITICAL
        }

        item.kind == NotificationKind.FRIEND_PRESENCE && item.referenceId == NotificationRecord.FRIEND_PRESENCE_ONLINE -> {
            NotificationAlertSeverity.SUCCESS
        }

        // Simulator alert text is not a structured success signal; negated or hostile
        // messages must never receive a reassuring success accent merely for a keyword.
        item.kind == NotificationKind.SIMULATOR_ALERT -> NotificationAlertSeverity.WARNING

        else -> NotificationAlertSeverity.INFO
    }
}

/**
 * Filters notifications for the full-screen [NoticesScreen] based on the active
 * [ScreenSubViewRegistry.SCREEN_NOTICES] shell sub-view (`im` vs `system`).
 * Keeps [NotificationCategory.LINKS] accessible under `im` so web links are never hidden.
 */
fun filterNoticesForSubView(
    notifications: List<NotificationRecord>,
    activeSubView: String?,
): List<NotificationRecord> = when (activeSubView) {
    "system" -> notifications.filter { it.category == NotificationCategory.ALERTS }

    else -> notifications.filter {
        it.category == NotificationCategory.ACTIONABLE || it.category == NotificationCategory.LINKS
    }
}

/**
 * Dedicated full-screen Notices hub hosted under `MoreScreen.NOTICES`.
 * Observes `ScreenSubViewRegistry.SCREEN_NOTICES` (`IM` / `SYSTEM`) from the shell
 * `SubViewBarHost` and shares summary, actions, and card rendering with [NotificationCenterDrawer].
 */
@Composable
fun NoticesScreen(host: ViewerHost) {
    val hostSnack = LocalSnackbarHostState.current
    val localSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: localSnack
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("notices_screen"),
    ) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            contentModifier = Modifier.testTag("notices_screen_content"),
        ) {
            NotificationHubContent(
                host = host,
                fullScreen = true,
                snack = snack,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = localSnack,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeAreaChromePadding(),
            )
        }
    }
}

/**
 * Persistent slide-over Notification Center drawer matching the approved Stitch layout.
 * Includes `Do Not Disturb`, category filter chips (`All`, `Actionable`, `Links`, `Alerts`),
 * interactive cards for debit warnings, web links, offers, script dialogs, and simulator alerts,
 * plus dismissed/archived history and `Clear Read`.
 */
@Composable
fun NotificationCenterDrawer(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenFullScreen: (() -> Unit)? = null,
    onOpenNotificationSettings: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val hostSnack = LocalSnackbarHostState.current
    val localSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: localSnack

    val drawerTitle = stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_notifications", "Notifications"))
    val reducedMotion = rememberReducedMotionEnabled()
    var backProgress by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val scrimAlpha = PredictiveBackDefaults.computeDrawerTransform(
        progress = backProgress,
        widthPx = 0f,
        baseScrimAlpha = 0.55f,
        reducedMotion = reducedMotion,
    ).scrimAlpha
    AccessibleModalOverlayHost(
        paneTitle = drawerTitle,
        onDismiss = onDismiss,
        scrimColor = cs.scrim.copy(alpha = scrimAlpha),
        overlayTestTag = "notification_center_overlay",
        scrimTestTag = "notification_center_scrim",
    ) { headerFocusRequester, dismissOverlay ->
        // Slide-over drawer panel
        PredictiveBackDrawerContainer(
            onDismiss = dismissOverlay,
            onProgressChanged = { backProgress = it },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .cappedFractionalWidth(fraction = 0.88f, maxWidth = 420.dp),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = LocalLinkpointLayout.current.startDockedDrawerShape(),
                containerColor = LocalLinkpointLook.current.panelSurface,
                modifier = Modifier
                    .fillMaxSize()
                    .safeAreaChromePadding()
                    .accessibleOverlayPane(drawerTitle)
                    .testTag("notification_center_drawer"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                CompositionLocalProvider(
                    LocalPanelHeaderFocusRequester provides headerFocusRequester,
                    LocalSnackbarHostState provides snack,
                ) {
                    val hasHeaderActions = onOpenFullScreen != null || onOpenNotificationSettings != null
                    ThemedToolPanel(
                        title = drawerTitle,
                        accentColor = contentCs.primary,
                        onClose = dismissOverlay,
                        closeTestTag = "notification_drawer_close",
                        closeContentDescription = stringResource(UiComponentsR.string.social_notifications_close_cd),
                        playCloseSound = false,
                        headerActions = if (hasHeaderActions) {
                            {
                                NotificationDrawerHeaderActions(
                                    onOpenFullScreen = onOpenFullScreen,
                                    onOpenNotificationSettings = onOpenNotificationSettings,
                                )
                            }
                        } else {
                            null
                        },
                        scrollableBody = false,
                        compactHeightScrollAdaptive = false,
                        embeddedInSheet = true,
                        fillHeight = true,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        NotificationHubContent(
                            host = host,
                            fullScreen = false,
                            snack = snack,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        LinkpointSnackbarHost(
            hostState = snack,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
fun NotificationHubSummaryBanner(
    unreadCount: Int,
    totalCount: Int,
    hasClearableNotifications: Boolean,
    doNotDisturb: Boolean,
    showHubHeader: Boolean,
    onMarkAllRead: () -> Unit,
    onClearRead: () -> Unit,
    onToggleDoNotDisturb: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val isCompactScale = currentEffectiveFontScale() >= 1.5f
    val sectionSpacing = if (isCompactScale) {
        (densityTokens.listSpacing / 2).coerceAtLeast(4.dp)
    } else {
        densityTokens.listSpacing
    }
    val bannerVerticalPadding = if (isCompactScale) {
        (densityTokens.cardPadding / 2).coerceAtLeast(6.dp)
    } else {
        densityTokens.cardPadding
    }
    val unreadText = pluralStringResource(
        UiComponentsR.plurals.shell_notification_hub_unread_count,
        unreadCount,
        unreadCount,
    )
    val totalText = pluralStringResource(
        UiComponentsR.plurals.shell_notification_hub_total_count,
        totalCount,
        totalCount,
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(sectionSpacing),
    ) {
        ThemedSurface( // guardrail-allow-non-overlay-surface: inner summary card inside NotificationHubSummaryBanner
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            suppressTopRule = showHubHeader,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("notices_summary_banner"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = densityTokens.cardPadding,
                        ),
                        vertical = bannerVerticalPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
            ) {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = sectionSpacing,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showHubHeader) {
                        Text(
                            text = stringResource(UiComponentsR.string.shell_notification_hub_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            modifier = Modifier.linkpointHeading(),
                        )
                    }
                    ThemedFlowActionRow(
                        fillMaxWidth = false,
                        horizontalSpacing = densityTokens.listSpacing,
                        verticalSpacing = sectionSpacing,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = if (unreadCount > 0) contentCs.primaryContainer else contentCs.surfaceContainerHighest,
                            contentColor = if (unreadCount > 0) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = false,
                        ) {
                            Text(
                                text = unreadText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                                    .testTag("notices_unread_count"),
                            )
                        }
                        Text(
                            text = totalText,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("notices_total_count"),
                        )
                    }
                }

                // Utility action row: Mark All Read & Clear Read
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = sectionSpacing,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val markAllReadColors = resolveNotificationMarkAllReadButtonColors(
                        colorScheme = contentCs,
                        look = LocalLinkpointLook.current,
                    )
                    ThemedButton(
                        onClick = onMarkAllRead,
                        enabled = unreadCount > 0,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = markAllReadColors.containerColor,
                            contentColor = markAllReadColors.contentColor,
                        ),
                        border = LocalLinkpointLook.current.borderStroke(color = if (unreadCount > 0) contentCs.primary else contentCs.outlineVariant),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notification_mark_all_read"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.shell_notification_center_mark_all_read),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    val clearReadStateTokens = rememberThemedControlStateTokens()
                    ThemedButton(
                        onClick = onClearRead,
                        enabled = hasClearableNotifications,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notification_clear_read"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.shell_notification_center_clear_read),
                            color = if (hasClearableNotifications) {
                                contentCs.onSurfaceVariant
                            } else {
                                clearReadStateTokens.listRowDisabledTitleColor
                            },
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        // Compact Do Not Disturb row
        val dndInteractionSource = remember { MutableInteractionSource() }
        ThemedSurface( // guardrail-allow-non-overlay-surface: inner DND toggle card inside NotificationHubSummaryBanner
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .themedInteractiveState(interactionSource = dndInteractionSource)
                .audioToggleable(
                    value = doNotDisturb,
                    interactionSource = dndInteractionSource,
                    indication = LocalIndication.current,
                    role = Role.Switch,
                    onValueChange = onToggleDoNotDisturb,
                )
                .testTag("notification_dnd_row"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = if (isCompactScale) 2.dp else LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.DoNotDisturb,
                        contentDescription = null,
                        tint = if (doNotDisturb) frostedCs.primary else frostedCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.shell_notification_center_do_not_disturb),
                        style = MaterialTheme.typography.bodyMedium,
                        color = frostedCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                ThemedSwitch(
                    checked = doNotDisturb,
                    onCheckedChange = null,
                    modifier = Modifier.testTag("notification_dnd_switch"),
                )
            }
        }
    }
}

@Composable
private fun NotificationHubContent(
    host: ViewerHost,
    fullScreen: Boolean,
    snack: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val notifications by host.session.notifications.collectAsStateWithLifecycle()
    val unreadCount by host.session.unreadNotificationCount.collectAsStateWithLifecycle()
    val hasClearableNotifications = remember(notifications) {
        notifications.any { it.status != NotificationStatus.UNREAD }
    }
    val doNotDisturb by host.session.doNotDisturb.collectAsStateWithLifecycle()
    val livePermissions by host.session.scriptPermissions.collectAsStateWithLifecycle()
    val liveExperiencePermissions by host.session.experiencePermissions.collectAsStateWithLifecycle()
    val liveOffers by host.session.offers.collectAsStateWithLifecycle()
    val liveDialogs by host.session.dialogs.collectAsStateWithLifecycle()
    val dialogHistory by host.session.dialogHistory.collectAsStateWithLifecycle()
    val liveGroupNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeNoticesSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_NOTICES]
    var selectedFilter by rememberSaveable { mutableStateOf(NotificationFilterTab.ALL) }

    val filtered = remember(notifications, selectedFilter, activeNoticesSubView, fullScreen) {
        if (fullScreen) {
            filterNoticesForSubView(notifications, activeNoticesSubView)
        } else {
            when (selectedFilter) {
                NotificationFilterTab.ALL -> notifications
                NotificationFilterTab.ACTIONABLE -> notifications.filter { it.category == NotificationCategory.ACTIONABLE }
                NotificationFilterTab.LINKS -> notifications.filter { it.category == NotificationCategory.LINKS }
                NotificationFilterTab.ALERTS -> notifications.filter { it.category == NotificationCategory.ALERTS }
            }
        }
    }

    val look = LocalLinkpointLook.current
    val listSpacing = look.densityTokens.listSpacing
    val cardStackSpacing = look.cardStackSpacing
    val headerExtraBottomSpace = (listSpacing - cardStackSpacing).coerceAtLeast(0.dp)
    val summaryExtraBottomSpace = if (currentEffectiveFontScale() >= 1.5f) {
        headerExtraBottomSpace
    } else {
        (10.dp - cardStackSpacing).coerceAtLeast(0.dp)
    }
    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .testTag("notification_hub_list"),
        contentPadding = if (fullScreen) PaddingValues().withShellOverlayBottom() else PaddingValues(),
        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
    ) {
        item(key = "notification_summary_banner") {
            Column(modifier = Modifier.fillMaxWidth()) {
                NotificationHubSummaryBanner(
                    unreadCount = unreadCount,
                    totalCount = notifications.size,
                    hasClearableNotifications = hasClearableNotifications,
                    doNotDisturb = doNotDisturb,
                    showHubHeader = fullScreen,
                    onMarkAllRead = { host.session.markAllNotificationsRead() },
                    onClearRead = {
                        val removed = host.session.clearReadNotificationsWithSnapshot()
                        if (removed.isNotEmpty()) {
                            val msg = ctx.resources.getQuantityString(
                                UiComponentsR.plurals.shell_notification_center_cleared_undo,
                                removed.size,
                                removed.size,
                            )
                            val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                            host.scope.launch(Dispatchers.Main.immediate) {
                                val _ = showUndoSnackbar(snack, msg, undoLabel) {
                                    host.session.restoreClearedNotifications(removed)
                                }
                            }
                        }
                    },
                    onToggleDoNotDisturb = { next -> host.session.setDoNotDisturb(next) },
                )
                if (summaryExtraBottomSpace > 0.dp) {
                    Spacer(Modifier.height(summaryExtraBottomSpace))
                }
            }
        }

        if (!fullScreen) {
            item(key = "notification_filter_tabs") {
                // Horizontal filter tabs (drawer quick-triage mode)
                val filterEntries = NotificationFilterTab.entries.map { tab ->
                    SubViewEntry(
                        id = tab.name.lowercase(),
                        label = stringResource(tab.labelRes),
                    )
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedSegmentedSubViewBar(
                        entries = filterEntries,
                        selectedId = selectedFilter.name.lowercase(),
                        onSelect = { id ->
                            NotificationFilterTab.entries.firstOrNull { it.name.lowercase() == id }?.let { tab ->
                                if (selectedFilter != tab) {
                                    selectedFilter = tab
                                }
                            }
                        },
                        compact = true,
                        hideOnLcars = false,
                        testTagProvider = { entry -> "notification_filter_${entry.id}" },
                    )
                    if (headerExtraBottomSpace > 0.dp) {
                        Spacer(Modifier.height(headerExtraBottomSpace))
                    }
                }
            }
        }

        // Notification cards list or empty state
        if (filtered.isEmpty()) {
            item(key = "notification_empty_state_item") {
                val isSystemView = activeNoticesSubView == "system"
                val hasOtherInFullScreen = fullScreen && notifications.isNotEmpty()
                val hasOtherInDrawer = !fullScreen && selectedFilter != NotificationFilterTab.ALL && notifications.isNotEmpty()
                val emptyMessage = if (fullScreen) {
                    stringResource(
                        if (isSystemView) {
                            UiComponentsR.string.shell_notification_hub_empty_system
                        } else {
                            UiComponentsR.string.shell_notification_hub_empty_im
                        },
                    )
                } else {
                    stringResource(
                        UiComponentsR.string.shell_notification_center_no_notifications_in,
                        stringResource(selectedFilter.labelRes),
                    )
                }
                val emptyActionLabel = when {
                    hasOtherInFullScreen -> stringResource(
                        if (isSystemView) {
                            UiComponentsR.string.shell_notification_hub_switch_to_im
                        } else {
                            UiComponentsR.string.shell_notification_hub_switch_to_system
                        },
                    )

                    hasOtherInDrawer -> stringResource(UiComponentsR.string.shell_notification_center_show_all)

                    else -> null
                }
                val emptyAction: (() -> Unit)? = when {
                    hasOtherInFullScreen -> {
                        {
                            host.subViews.select(
                                ScreenSubViewRegistry.SCREEN_NOTICES,
                                if (isSystemView) "im" else "system",
                            )
                        }
                    }

                    hasOtherInDrawer -> {
                        { selectedFilter = NotificationFilterTab.ALL }
                    }

                    else -> null
                }
                LinkpointStateBlock(
                    message = emptyMessage,
                    actionLabel = emptyActionLabel,
                    onAction = emptyAction,
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notification_empty_state"),
                )
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                NotificationCard(
                    host = host,
                    item = item,
                    livePermissions = livePermissions,
                    liveExperiencePermissions = liveExperiencePermissions,
                    liveOffers = liveOffers,
                    liveDialogs = liveDialogs,
                    dialogHistory = dialogHistory,
                    liveGroupNotices = liveGroupNotices,
                )
            }
        }
    }
}
