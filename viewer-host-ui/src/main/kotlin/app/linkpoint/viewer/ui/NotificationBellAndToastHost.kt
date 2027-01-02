package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.ContrastSafeContainerColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberToastSwipeDismissState
import app.linkpoint.viewer.ui.components.toastSwipeToDismiss
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Filter tabs for [NotificationCenterDrawer], matching the approved Stitch layout. */
enum class NotificationFilterTab(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = UiComponentsR.string.enum_notification_filter_tab_all),
    ACTIONABLE("Actionable", labelRes = UiComponentsR.string.enum_notification_filter_tab_actionable),
    LINKS("Links", labelRes = ViewerResourceBridge.stringResByName("enum_notification_filter_tab_links")),
    ALERTS("Alerts", labelRes = UiComponentsR.string.enum_notification_filter_tab_alerts),
}

/**
 * Badged Notification Center bell button used in [HeaderActionIcons] (all shells) and
 * in [WorldScreen] Zen mode. Uses `MaterialTheme.colorScheme` tokens exclusively.
 */
@Composable
fun NotificationBellButton(
    host: ViewerHost,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tonalFloating: Boolean = false,
    testTagName: String = "topbar_notifications_button",
    minSize: Dp = 48.dp,
    playInteractionSound: Boolean = false,
    colors: IconButtonColors? = null,
) {
    val unreadCount by host.session.unreadNotificationCount.collectAsStateWithLifecycle()
    val doNotDisturb by host.session.doNotDisturb.collectAsStateWithLifecycle()
    val permissions by host.session.scriptPermissions.collectAsStateWithLifecycle()
    val hasCaution = permissions.any { it.requiresCaution }
    val cs = MaterialTheme.colorScheme

    val badgeLabel = when {
        unreadCount <= 0 -> null
        unreadCount > 99 -> "99+"
        else -> unreadCount.toString()
    }
    val notificationsLabel = stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_notifications"))
    val unreadLabel = pluralStringResource(UiComponentsR.plurals.shell_badge_unread_cd, unreadCount, unreadCount)
    val securityWarningLabel = stringResource(UiComponentsR.string.shell_notification_bell_security_warning_cd)
    val doNotDisturbLabel = stringResource(UiComponentsR.string.shell_notification_bell_do_not_disturb_cd)
    val accessibilityDesc = buildString {
        append(notificationsLabel)
        if (unreadCount > 0) append(", $unreadLabel")
        if (hasCaution) append(", $securityWarningLabel")
        if (doNotDisturb) append(", $doNotDisturbLabel")
    }

    val iconContent: @Composable () -> Unit = {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (doNotDisturb) LinkpointIcons.Comms.NotificationsMuted else LinkpointIcons.Comms.Notifications,
                contentDescription = null,
                tint = when {
                    hasCaution -> cs.error
                    unreadCount > 0 -> cs.primary
                    else -> cs.onSurfaceVariant
                },
            )
            if (badgeLabel != null) {
                val effectiveFontScale = currentEffectiveFontScale()
                val baseOffsetPadding = LocalLinkpointDensity.current.menuItemHorizontalPadding
                val badgeBottomPadding = if (effectiveFontScale > 1.0f) {
                    (baseOffsetPadding - baseOffsetPadding * (effectiveFontScale - 1.0f)).coerceAtLeast(0.dp)
                } else {
                    baseOffsetPadding
                }
                val badgeStartPadding = if (effectiveFontScale > 1.5f) {
                    LocalLinkpointDensity.current.listSpacing
                } else {
                    baseOffsetPadding
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = if (hasCaution) cs.error else cs.primaryContainer,
                    contentColor = if (hasCaution) cs.onError else cs.onPrimaryContainer,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = badgeStartPadding, bottom = badgeBottomPadding)
                        .testTag("${testTagName}_badge"),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
                    )
                }
            }
        }
    }

    if (tonalFloating) {
        val floatingColors = resolveNotificationBellFloatingColors(
            colorScheme = cs,
            look = LocalLinkpointLook.current,
            hasCaution = hasCaution,
            glassEnabled = LocalGlassEffectsEnabled.current,
        )
        ThemedFilledTonalIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = floatingColors.container,
                contentColor = floatingColors.content,
            ),
            playInteractionSound = playInteractionSound,
            modifier = modifier
                .defaultMinSize(minWidth = minSize.coerceAtLeast(48.dp), minHeight = minSize.coerceAtLeast(48.dp))
                .semantics { contentDescription = accessibilityDesc }
                .testTag(testTagName),
            content = iconContent,
        )
    } else {
        ThemedIconButton(
            onClick = onClick,
            colors = colors,
            minSize = minSize,
            playInteractionSound = playInteractionSound,
            modifier = modifier
                .defaultMinSize(minWidth = minSize, minHeight = minSize)
                .semantics { contentDescription = accessibilityDesc }
                .testTag(testTagName),
            content = iconContent,
        )
    }
}

fun resolveNotificationBellFloatingColors(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    hasCaution: Boolean,
    glassEnabled: Boolean = true,
): ContrastSafeContainerColors = if (hasCaution) {
    colorScheme.opaqueContainerColors(ContainerTone.ERROR)
} else {
    ContrastSafeContainerColors(
        container = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
        content = colorScheme.onSurface,
    )
}

/**
 * Pure, JVM-testable accessibility helpers for [AlertToastHost] live-region politeness.
 * Reserves `LiveRegionMode.Assertive` for critical/error alerts so routine toasts announce
 * politely without interrupting active TalkBack speech.
 */
object AlertToastAccessibility {
    fun isCriticalOrErrorAlert(record: NotificationRecord): Boolean = record.requiresCaution || record.modal || RegionRestartAlertDetector.isRegionRestartAlert(record)

    fun Modifier.alertToastLiveRegion(record: NotificationRecord): Modifier = if (isCriticalOrErrorAlert(record)) {
        linkpointAssertiveAlert()
    } else {
        linkpointPoliteStatus()
    }
}

/**
 * Floating overlay host for live non-modal simulator alerts (`AlertMessage`, `AgentAlertMessage`
 * with `modal = false`, `MeanCollisionAlert`, and `ImDialog.FROM_TASK_AS_ALERT`).
 *
 * Mounted on the root `Box` so toasts float cleanly over the 3D `WorldScreen` without shifting or
 * resizing the viewport. Capped at 2 simultaneous cards and auto-dismissed after 6 seconds.
 */
@Composable
fun AlertToastHost(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    applyTopInsetPadding: Boolean = true,
) {
    val toasts by host.activeAlertToasts.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val displayPrivacy = LocalDisplayPrivacyPolicy.current
    if (toasts.isEmpty()) return
    val redactedTitle = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_redacted_notification_title"))
    val redactedBody = stringResource(ViewerResourceBridge.stringResByName("privacy_shield_redacted_notification_body"))
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT))
    val conferenceFallback = stringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE))
    val lureFallback = stringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_LURE_FALLBACK))
    val teleportRequestFallback = stringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.NOTIF_OFFER_TELEPORT_REQUEST_FALLBACK))
    val hiddenLocationLabel = stringResource(
        ViewerResourceBridge.stringResByName("shell_root_location_hidden", PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION),
    )

    Column(
        modifier = modifier
            .then(
                if (applyTopInsetPadding) {
                    Modifier.safeTopBarPadding()
                } else {
                    Modifier
                },
            )
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .then(
                if (applyTopInsetPadding) {
                    Modifier.padding(LocalLinkpointLook.current.densityTokens.screenContentPadding)
                } else {
                    Modifier
                },
            )
            .testTag("alert_toast_host"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        toasts.forEach { item ->
            key(item.id) {
                val swipeState = rememberToastSwipeDismissState(key = item.id)
                val isGroupNotice = item.kind == NotificationKind.GROUP_NOTICE
                val isFriendPresence = item.kind == NotificationKind.FRIEND_PRESENCE
                val isFriendOnline = isFriendPresence && item.referenceId != NotificationRecord.FRIEND_PRESENCE_OFFLINE
                val friendUuid = if (isFriendPresence && !privacyShield.isActive && !displayPrivacy.hideNames) {
                    notificationIdentityUuid(item.senderId)
                } else {
                    null
                }
                val toastClickLabel = when {
                    privacyShield.isActive -> stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss"))
                    isGroupNotice -> stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_notifications"))
                    isFriendPresence && friendUuid != null -> stringResource(UiComponentsR.string.friend_presence_open_profile)
                    else -> stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_dismiss"))
                }
                val toastIcon = when {
                    isGroupNotice -> LinkpointIcons.Comms.GroupNotice
                    isFriendPresence -> LinkpointIcons.Avatar.Profile
                    else -> LinkpointIcons.Comms.Notifications
                }
                ThemedSurface(
                    onClick = {
                        when {
                            privacyShield.isActive -> host.dismissAlertToast(item.id)

                            isGroupNotice -> {
                                host.dismissAlertToast(item.id, markRead = false)
                                host.openNotificationDrawer()
                            }

                            isFriendPresence -> {
                                if (friendUuid != null) {
                                    host.dismissAlertToast(item.id, markRead = false)
                                    host.openProfile(
                                        friendUuid,
                                        item.senderName?.takeIf { it.isNotBlank() } ?: item.title,
                                    )
                                } else {
                                    host.dismissAlertToast(item.id)
                                }
                            }

                            else -> host.dismissAlertToast(item.id)
                        }
                    },
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    modifier = with(AlertToastAccessibility) {
                        Modifier
                            .fillMaxWidth()
                            .toastSwipeToDismiss(
                                state = swipeState,
                                onDismiss = { host.dismissAlertToast(item.id) },
                            )
                            .alertToastLiveRegion(item)
                            .semantics {
                                role = Role.Button
                                onClick(label = toastClickLabel, action = null)
                            }
                            .testTag("alert_toast_card_${item.id}")
                    },
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    val toastIconTint = when {
                        isFriendPresence && !isFriendOnline -> surfaceCs.onSurfaceVariant
                        else -> surfaceCs.primary
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointLook.current.densityTokens.cardPadding, top = LocalLinkpointLook.current.densityTokens.listSpacing, end = LocalLinkpointLook.current.densityTokens.compactSpacing, bottom = LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = toastIcon,
                            contentDescription = null,
                            tint = toastIconTint,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp),
                        )
                        val resolvedTitle = localizedNotificationTitle(
                            record = item,
                            hideNames = displayPrivacy.hideNames,
                            anonymousResidentLabel = anonymousResidentLabel,
                        )
                        val resolvedSubtitle = localizedNotificationSubtitle(
                            record = item,
                            hideNames = displayPrivacy.hideNames,
                            anonymousResidentLabel = anonymousResidentLabel,
                        )
                        val resolvedBody = localizedNotificationBody(
                            record = item,
                            hideNames = displayPrivacy.hideNames,
                            anonymousResidentLabel = anonymousResidentLabel,
                        )
                        val displayTitle = if (privacyShield.isActive) {
                            redactedTitle
                        } else if (displayPrivacy.hideNames) {
                            PrivacyShieldPolicy.redactNotificationTitle(
                                item = item.copy(title = resolvedTitle),
                                hideNames = true,
                                anonymousResidentLabel = anonymousResidentLabel,
                                conferenceFallback = conferenceFallback,
                            )
                        } else {
                            resolvedTitle
                        }
                        val displaySubtitle = if (privacyShield.isActive) {
                            ""
                        } else if (displayPrivacy.hideNames) {
                            PrivacyShieldPolicy.redactNotificationSubtitle(
                                item = item.copy(subtitle = resolvedSubtitle),
                                hideNames = true,
                                anonymousResidentLabel = anonymousResidentLabel,
                            )
                        } else {
                            resolvedSubtitle
                        }
                        val displayBody = if (privacyShield.isActive) {
                            redactedBody
                        } else if (displayPrivacy.requiresPrivateVisibility) {
                            PrivacyShieldPolicy.redactNotificationBody(
                                item = item.copy(body = resolvedBody),
                                hideNames = displayPrivacy.hideNames,
                                hideLocation = displayPrivacy.hideLocation,
                                anonymousResidentLabel = anonymousResidentLabel,
                                lureFallback = lureFallback,
                                teleportRequestFallback = teleportRequestFallback,
                                hiddenLocationLabel = hiddenLocationLabel,
                            )
                        } else {
                            resolvedBody
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = surfaceCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (displaySubtitle.isNotBlank()) {
                                Text(
                                    text = displaySubtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = surfaceCs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (displayBody.isNotBlank()) {
                                Text(
                                    text = displayBody,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = surfaceCs.onSurfaceVariant,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        ThemedIconButton(
                            onClick = { host.dismissAlertToast(item.id) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("alert_toast_dismiss_${item.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("login_disconnect_dismiss_cd")),
                                tint = surfaceCs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
