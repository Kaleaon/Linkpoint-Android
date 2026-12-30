package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyChatBubbles
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.data.radarAlertChatRange
import app.linkpoint.viewer.data.radarAlertDrawDistance
import app.linkpoint.viewer.data.radarAlertLocalChat
import app.linkpoint.viewer.data.radarAlertRegion
import app.linkpoint.viewer.data.radarAlertToast
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Compact Notification Alerts summary card in Settings showing how many of the five unified
 * background notification categories are active, navigating directly to the
 * Notification Alerts & Tones panel in [SoundScreen], and exposing Incoming Voice Call Alerts
 * and Floating Chat Bubbles controls.
 */
@Composable
fun NotificationsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenSoundNotifications: () -> Unit = {},
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    osNotificationsEnabledChecker: (Context) -> Boolean = ::isOsNotificationsEnabled,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val notifyIncomingVoiceCalls by host.notifyIncomingVoiceCalls.collectAsStateWithLifecycle()
    val notifyMissedVoiceCalls by host.notifyMissedVoiceCalls.collectAsStateWithLifecycle()
    val notifyAppUpdates by host.notifyAppUpdates.collectAsStateWithLifecycle()
    val incomingVoiceCallChannelRevision by host.incomingVoiceCallChannelRevision.collectAsStateWithLifecycle()
    val incomingVoiceCallRingtoneUri by host.incomingVoiceCallRingtoneUri.collectAsStateWithLifecycle()
    val notifyPrivateIm by host.notifyPrivateIm.collectAsStateWithLifecycle()
    val notifyVipFriendIm by host.notifyVipFriendIm.collectAsStateWithLifecycle()
    val notifyGroupChat by host.notifyGroupChat.collectAsStateWithLifecycle()
    val notifyInventoryOffers by host.notifyInventoryOffers.collectAsStateWithLifecycle()
    val notifyLindenSales by host.notifyLindenSales.collectAsStateWithLifecycle()
    val notifyWorldAlerts by host.notifyWorldAlerts.collectAsStateWithLifecycle()
    val notifyLocalChat by host.notifyLocalChat.collectAsStateWithLifecycle()
    val notifyRadarAlerts by host.notifyRadarAlerts.collectAsStateWithLifecycle()
    val notifyMcpApprovals by host.notifyMcpApprovals.collectAsStateWithLifecycle()
    val notifyEventReminders by host.notifyEventReminders.collectAsStateWithLifecycle()
    val radarAlertChatRange by host.radarAlertChatRange.collectAsStateWithLifecycle()
    val radarAlertDrawDistance by host.radarAlertDrawDistance.collectAsStateWithLifecycle()
    val radarAlertRegion by host.radarAlertRegion.collectAsStateWithLifecycle()
    val radarAlertLocalChat by host.radarAlertLocalChat.collectAsStateWithLifecycle()
    val radarAlertToast by host.radarAlertToast.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val notificationToneUris by host.notificationToneUris.collectAsStateWithLifecycle()
    val friendPresenceToast by host.friendPresenceToast.collectAsStateWithLifecycle()
    val friendPresenceLocalChat by host.friendPresenceLocalChat.collectAsStateWithLifecycle()
    val radarChimeState = UiSoundRowEffectiveState.resolve(
        effect = UiSoundEffect.RADAR_ALERT,
        settings = audioSettings,
        notificationToneUris = notificationToneUris,
    )
    val friendOnlineState = UiSoundRowEffectiveState.resolve(
        effect = UiSoundEffect.FRIEND_ONLINE,
        settings = audioSettings,
        notificationToneUris = notificationToneUris,
    )
    val friendOfflineState = UiSoundRowEffectiveState.resolve(
        effect = UiSoundEffect.FRIEND_OFFLINE,
        settings = audioSettings,
        notificationToneUris = notificationToneUris,
    )
    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val notifyChatBubbles by host.notifyChatBubbles.collectAsStateWithLifecycle()
    val permissionVersion by host.notificationPermissionVersion.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    var postNotificationsGranted by remember(ctx, permissionVersion, lifecycleOwner) {
        mutableStateOf(isPostNotificationsPermissionGranted(ctx))
    }
    val osNotificationsEnabled = rememberOsNotificationsEnabled(
        context = ctx,
        lifecycle = lifecycleOwner.lifecycle,
        permissionVersions = host.notificationPermissionVersion,
        initialEnabled = postNotificationsGranted,
        ioDispatcher = ioDispatcher,
        checker = osNotificationsEnabledChecker,
    )
    DisposableEffect(lifecycleOwner, ctx) {
        val observer = lifecycleOwner.lifecycle.observeFutureResumes {
            postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
        }
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val activity = LocalActivity.current

    fun openAppNotificationSettings() {
        val _ = runCatching {
            val intent = buildAppNotificationSettingsIntent(ctx.packageName)
            if (ctx !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    val requestNotificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        host.onNotificationPermissionResult(granted)
        postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
        val shouldShowRationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (activity ?: ctx.findActivity())?.shouldShowRequestPermissionRationale(
                Manifest.permission.POST_NOTIFICATIONS,
            ) == true
        if (shouldOpenNotificationSettingsAfterDenial(
                sdkInt = Build.VERSION.SDK_INT,
                granted = granted,
                shouldShowRationale = shouldShowRationale,
            )
        ) {
            openAppNotificationSettings()
        }
    }

    val extraChannelStates = listOf(
        notifyIncomingVoiceCalls to viewerStringResource("sound_notif_channel_voice_incoming_call_title", "Incoming Voice Calls"),
        notifyMissedVoiceCalls to viewerStringResource("sound_notif_channel_voice_missed_call_title", "Missed Voice Calls"),
        notifyAppUpdates to viewerStringResource("sound_notif_channel_app_updates_title", "App Updates"),
    )
    val totalNotificationChannels = BackgroundNotificationChannel.entries.size + extraChannelStates.size
    val activeLabels = BackgroundNotificationChannel.entries.mapNotNull { channel ->
        val enabled = when (channel) {
            BackgroundNotificationChannel.PRIVATE_IM -> notifyPrivateIm
            BackgroundNotificationChannel.VIP_FRIEND_IM -> notifyVipFriendIm
            BackgroundNotificationChannel.GROUP_CHAT -> notifyGroupChat
            BackgroundNotificationChannel.LOCAL_CHAT -> notifyLocalChat
            BackgroundNotificationChannel.INVENTORY_OFFERS -> notifyInventoryOffers
            BackgroundNotificationChannel.LINDEN_SALES -> notifyLindenSales
            BackgroundNotificationChannel.WORLD_ALERTS -> notifyWorldAlerts
            BackgroundNotificationChannel.RADAR_ALERTS -> notifyRadarAlerts
            BackgroundNotificationChannel.KEYWORD_ALERTS -> keywordAlertConfig.enabled
            BackgroundNotificationChannel.MCP_APPROVALS -> notifyMcpApprovals
            BackgroundNotificationChannel.EVENT_REMINDERS -> notifyEventReminders
            BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES -> true
        }
        if (!enabled) return@mapNotNull null
        when (channel) {
            BackgroundNotificationChannel.PRIVATE_IM -> viewerStringResource("sound_notif_channel_private_im_title", "Private IMs")
            BackgroundNotificationChannel.VIP_FRIEND_IM -> viewerStringResource("notif_channel_vip_friend_im_name", "VIP Friend IMs")
            BackgroundNotificationChannel.GROUP_CHAT -> viewerStringResource("sound_notif_channel_group_chat_title", "Group Chat & Notices")
            BackgroundNotificationChannel.LOCAL_CHAT -> viewerStringResource("sound_notif_channel_local_chat_title", "Local Chat")
            BackgroundNotificationChannel.INVENTORY_OFFERS -> viewerStringResource("sound_notif_channel_inventory_offers_title", "Inventory Offers")
            BackgroundNotificationChannel.LINDEN_SALES -> viewerStringResource("notif_channel_linden_sales_name", "L\$ Sales & Tips")
            BackgroundNotificationChannel.WORLD_ALERTS -> viewerStringResource("sound_notif_channel_world_alerts_title", "World Alerts")
            BackgroundNotificationChannel.RADAR_ALERTS -> viewerStringResource("sound_notif_channel_radar_alerts_title", "Radar Presence")
            BackgroundNotificationChannel.KEYWORD_ALERTS -> viewerStringResource("sound_notif_channel_keyword_alerts_title", "Keyword Alerts")
            BackgroundNotificationChannel.MCP_APPROVALS -> viewerStringResource("sound_notif_channel_mcp_approvals_title", "MCP Approvals")
            BackgroundNotificationChannel.EVENT_REMINDERS -> viewerStringResource("notif_channel_event_reminders_name", "Event Reminders")
            BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES -> viewerStringResource("notif_channel_scheduled_group_notices_name", "Scheduled Group Notices")
        }
    } + extraChannelStates.mapNotNull { (enabled, label) -> if (enabled) label else null }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)

    fun openIncomingVoiceCallChannelSettings() {
        val activeRevision = incomingVoiceCallChannelRevision
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val toneUri = incomingVoiceCallRingtoneUri
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm != null) {
                    VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        incomingRevision = activeRevision,
                        incomingToneUri = toneUri,
                    )
                }
            },
            buildIntent = {
                VoiceCallNotifications.buildIncomingChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.incomingVoiceCallChannelRevision.value
                        .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION),
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    val canRequestRuntimePermission = shouldRequestRuntimeNotificationPermission(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postNotificationsGranted,
    )
    ThemedToolPanel(
        title = viewerStringResource("settings_notifications_panel_title", "Notification Alerts"),
        subtitle = if (osNotificationsEnabled) {
            viewerPluralStringResource(
                "settings_notifications_panel_subtitle",
                "%1\$d of %2\$d channel active",
                "%1\$d of %2\$d channels active",
                totalNotificationChannels,
                activeLabels.size,
                totalNotificationChannels,
            )
        } else {
            viewerStringResource("settings_notifications_panel_subtitle_blocked", "Blocked in Android settings")
        },
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_NOTIFICATIONS_PANEL_KEY),
    ) {
        if (!osNotificationsEnabled) {
            val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
            ThemedSurface(
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = errorColors.container,
                border = LocalLinkpointLook.current.borderStroke(color = cs.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_notifications_blocked_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.NotificationsMuted,
                            contentDescription = null,
                            tint = errorColors.content,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = viewerStringResource("settings_notifications_blocked_title", "Android notifications are turned off"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = errorColors.content,
                        )
                    }
                    Text(
                        text = viewerStringResource("settings_notifications_blocked_body", "Background IMs, world alerts, and incoming voice calls cannot appear until notifications are enabled for Linkpoint."),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                    )
                    ThemedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canRequestRuntimePermission) {
                                host.markNotificationPermissionRequested()
                                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openAppNotificationSettings()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                            .testTag("settings_notifications_enable_button"),
                    ) {
                        Text(
                            stringResource(
                                if (canRequestRuntimePermission) {
                                    ViewerResourceBridge.stringResByName("settings_notifications_allow_button", "Allow Notifications")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_notifications_open_settings_button", "Open Android Settings")
                                },
                            ),
                        )
                    }
                }
            }
        }
        Text(
            text = if (activeLabels.isNotEmpty()) {
                viewerStringResource("settings_notifications_summary_active", "Active: %1\$s", activeLabels.joinToString(", "))
            } else {
                viewerStringResource("settings_notifications_summary_none", "All background notification categories are paused.")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
        Text(
            text = viewerStringResource("settings_notifications_summary_hint", "Customize alert toggles, custom tones, previews, and Android channels in Sound Settings."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedButton(
            onClick = {
                host.openSoundTargetKey.value = SOUND_NOTIFICATIONS_PANEL_KEY
                onOpenSoundNotifications()
            },
            modifier = Modifier.testTag("settings_open_sound_notifications_button"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(
                imageVector = LinkpointIcons.Comms.Notifications,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("settings_notifications_open_sound_button", "Alert Tones & Channels"))
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        ) {
            ThemedSwitchRow(
                title = viewerStringResource("settings_notify_incoming_voice_calls_title", "Incoming Voice Call Alerts"),
                summary = if (notifyIncomingVoiceCalls) {
                    viewerStringResource("settings_notify_incoming_voice_calls_summary_on", "Active — plays looping ringtone in-app and via CallStyle when backgrounded unless Do Not Disturb is on")
                } else {
                    viewerStringResource("settings_notify_incoming_voice_calls_summary_off", "Off — incoming voice calls stay silent and only appear inside the app")
                },
                checked = notifyIncomingVoiceCalls,
                onCheckedChange = { host.setNotifyIncomingVoiceCalls(it) },
                modifier = Modifier.testTag("settings_notify_incoming_voice_calls_toggle"),
            )
            ThemedButton(
                onClick = ::openIncomingVoiceCallChannelSettings,
                modifier = Modifier.testTag("settings_notify_incoming_voice_calls_channel_button"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Comms.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.size(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    viewerStringResource(
                        "settings_notification_channel_shortcut",
                        "Android channel settings (%1\$s)",
                        viewerStringResource("voice_incoming_channel", "Incoming Voice Calls"),
                    ),
                )
            }
        }
        ThemedSwitchRow(
            title = viewerStringResource("settings_notify_chat_bubbles_title", "Floating chat bubbles"),
            summary = if (notifyChatBubbles) {
                viewerStringResource("settings_notify_chat_bubbles_summary_on", "Active — pop out Private IM and Group Chat threads as floating bubbles on Android 11+")
            } else {
                viewerStringResource("settings_notify_chat_bubbles_summary_off", "Off — Private IM and Group Chat notifications stay in the notification shade")
            },
            checked = notifyChatBubbles,
            onCheckedChange = { host.setNotifyChatBubbles(it) },
            modifier = Modifier.testTag("settings_notify_chat_bubbles_toggle"),
        )
        ThemedHorizontalDivider()
        Text(
            text = viewerStringResource("radar_alerts_sheet_title", "Radar Presence Alerts"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_chat_range_title", "Chat range (20m)"),
            summary = viewerStringResource("radar_alert_chat_range_desc", "Notify when avatars enter or leave Say range"),
            checked = radarAlertChatRange,
            onCheckedChange = { host.setRadarAlertChatRange(it) },
            modifier = Modifier.testTag("settings_radar_alert_chat_range_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_draw_distance_title", "Draw distance"),
            summary = viewerStringResource("radar_alert_draw_distance_desc", "Notify when avatars cross draw distance"),
            checked = radarAlertDrawDistance,
            onCheckedChange = { host.setRadarAlertDrawDistance(it) },
            modifier = Modifier.testTag("settings_radar_alert_draw_distance_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_region_title", "Region enter & leave"),
            summary = viewerStringResource("radar_alert_region_desc", "Notify when avatars arrive or depart the region"),
            checked = radarAlertRegion,
            onCheckedChange = { host.setRadarAlertRegion(it) },
            modifier = Modifier.testTag("settings_radar_alert_region_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_local_chat_title", "Local chat notices"),
            checked = radarAlertLocalChat,
            onCheckedChange = { host.setRadarAlertLocalChat(it) },
            modifier = Modifier.testTag("settings_radar_alert_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_toast_title", "Floating toasts"),
            checked = radarAlertToast,
            onCheckedChange = { host.setRadarAlertToast(it) },
            modifier = Modifier.testTag("settings_radar_alert_toast_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_sound_title", "Foreground chime"),
            summary = uiSoundSuppressionSummary(radarChimeState),
            checked = radarChimeState.perEventEnabled,
            onCheckedChange = { host.setRadarAlertSound(it) },
            modifier = Modifier.testTag("settings_radar_alert_sound_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("radar_alert_background_title", "Background notifications"),
            summary = viewerStringResource("radar_alert_background_desc", "Off by default to reduce noise"),
            checked = notifyRadarAlerts,
            onCheckedChange = { host.setNotifyRadarAlerts(it) },
            modifier = Modifier.testTag("settings_radar_alert_background_toggle"),
        )
        ThemedHorizontalDivider()
        FriendPresenceAlertsSubsection(
            toastEnabled = friendPresenceToast,
            localChatEnabled = friendPresenceLocalChat,
            soundEnabled = friendOnlineState.perEventEnabled || friendOfflineState.perEventEnabled,
            onToastChange = host::setFriendPresenceToast,
            onLocalChatChange = host::setFriendPresenceLocalChat,
            onSoundChange = host::setFriendPresenceSound,
            testTagPrefix = "settings_friend_presence",
            soundSummary = friendPresenceSoundSuppressionSummary(friendOnlineState, friendOfflineState),
        )
    }
}
