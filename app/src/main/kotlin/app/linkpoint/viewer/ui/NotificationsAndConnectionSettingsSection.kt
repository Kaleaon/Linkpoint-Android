package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel

internal const val SETTINGS_NOTIFICATIONS_PANEL_KEY = "settings_notifications_panel"
internal const val SETTINGS_CONNECTION_PANEL_KEY = "settings_connection_panel"

private const val TOTAL_NOTIFICATION_CHANNELS = 4

/**
 * Top-level Notifications settings panel exposing background alert preferences and Android
 * notification channel shortcuts for Private IMs, Group Chat, Local Chat, and World Alerts.
 */
@Composable
internal fun NotificationsSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current

    val notifyPrivateIm by host.notifyPrivateIm.collectAsState()
    val notifyGroupChat by host.notifyGroupChat.collectAsState()
    val notifyLocalChat by host.notifyLocalChat.collectAsState()
    val notifyWorldAlerts by host.notifyWorldAlerts.collectAsState()
    val notifyChatBubbles by host.notifyChatBubbles.collectAsState()
    val permissionVersion by host.notificationPermissionVersion.collectAsState()

    var osNotificationsEnabled by remember(ctx, permissionVersion) {
        mutableStateOf(isOsNotificationsEnabled(ctx))
    }
    var postNotificationsGranted by remember(ctx, permissionVersion) {
        mutableStateOf(isPostNotificationsPermissionGranted(ctx))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                osNotificationsEnabled = isOsNotificationsEnabled(ctx)
                postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val requestNotificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        host.onNotificationPermissionResult(granted)
        osNotificationsEnabled = isOsNotificationsEnabled(ctx)
        postNotificationsGranted = isPostNotificationsPermissionGranted(ctx)
    }

    val activeChannels = listOf(
        notifyPrivateIm,
        notifyGroupChat,
        notifyLocalChat,
        notifyWorldAlerts,
    ).count { it }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)

    fun openAppNotificationSettings() {
        val _ = runCatching {
            val intent = buildAppNotificationSettingsIntent(ctx.packageName)
            if (ctx !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    fun openChannelSettings(channel: BackgroundNotificationChannel) {
        host.backgroundNotifications.ensureChannelsRegistered()
        val _ = runCatching {
            val intent = BackgroundNotificationManager.buildChannelSettingsIntent(ctx.packageName, channel)
            if (ctx !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    val canRequestRuntimePermission = shouldRequestRuntimeNotificationPermission(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postNotificationsGranted,
        alreadyRequested = host.hasRequestedNotificationPermission(),
        shouldShowRationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (ctx as? Activity)?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.POST_NOTIFICATIONS)
            } == true,
    )

    ThemedToolPanel(
        title = stringResource(R.string.settings_notifications_panel_title),
        subtitle = if (osNotificationsEnabled) {
            pluralStringResource(
                R.plurals.settings_notifications_panel_subtitle,
                TOTAL_NOTIFICATION_CHANNELS,
                activeChannels,
                TOTAL_NOTIFICATION_CHANNELS,
            )
        } else {
            stringResource(R.string.settings_notifications_panel_subtitle_blocked)
        },
        accentColor = panelAccent,
        modifier = modifier.testTag(SETTINGS_NOTIFICATIONS_PANEL_KEY),
    ) {
        if (!osNotificationsEnabled) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = cs.errorContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, cs.error.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_notifications_blocked_banner"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsOff,
                            contentDescription = null,
                            tint = cs.error,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_notifications_blocked_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onErrorContainer,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_notifications_blocked_body),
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
                                    R.string.settings_notifications_allow_button
                                } else {
                                    R.string.settings_notifications_open_settings_button
                                },
                            ),
                        )
                    }
                }
            }
        }
        NotificationCategorySettingRow(
            title = stringResource(R.string.settings_notify_private_im_title),
            summary = if (notifyPrivateIm) {
                stringResource(R.string.settings_notify_private_im_summary_on)
            } else {
                stringResource(R.string.settings_notify_private_im_summary_off)
            },
            checked = notifyPrivateIm,
            onCheckedChange = { host.setNotifyPrivateIm(it) },
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            onOpenChannelSettings = ::openChannelSettings,
            toggleTag = "settings_notify_private_im_toggle",
            channelButtonTag = "settings_notify_private_im_channel_button",
        )
        NotificationCategorySettingRow(
            title = stringResource(R.string.settings_notify_group_chat_title),
            summary = if (notifyGroupChat) {
                stringResource(R.string.settings_notify_group_chat_summary_on)
            } else {
                stringResource(R.string.settings_notify_group_chat_summary_off)
            },
            checked = notifyGroupChat,
            onCheckedChange = { host.setNotifyGroupChat(it) },
            channel = BackgroundNotificationChannel.GROUP_CHAT,
            onOpenChannelSettings = ::openChannelSettings,
            toggleTag = "settings_notify_group_chat_toggle",
            channelButtonTag = "settings_notify_group_chat_channel_button",
        )
        NotificationCategorySettingRow(
            title = stringResource(R.string.settings_notify_local_chat_title),
            summary = if (notifyLocalChat) {
                stringResource(R.string.settings_notify_local_chat_summary_on)
            } else {
                stringResource(R.string.settings_notify_local_chat_summary_off)
            },
            checked = notifyLocalChat,
            onCheckedChange = { host.setNotifyLocalChat(it) },
            channel = BackgroundNotificationChannel.LOCAL_CHAT,
            onOpenChannelSettings = ::openChannelSettings,
            toggleTag = "settings_notify_local_chat_toggle",
            channelButtonTag = "settings_notify_local_chat_channel_button",
        )
        NotificationCategorySettingRow(
            title = stringResource(R.string.settings_notify_world_alerts_title),
            summary = if (notifyWorldAlerts) {
                stringResource(R.string.settings_notify_world_alerts_summary_on)
            } else {
                stringResource(R.string.settings_notify_world_alerts_summary_off)
            },
            checked = notifyWorldAlerts,
            onCheckedChange = { host.setNotifyWorldAlerts(it) },
            channel = BackgroundNotificationChannel.WORLD_ALERTS,
            onOpenChannelSettings = ::openChannelSettings,
            toggleTag = "settings_notify_world_alerts_toggle",
            channelButtonTag = "settings_notify_world_alerts_channel_button",
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_notify_chat_bubbles_title),
            summary = if (notifyChatBubbles) {
                stringResource(R.string.settings_notify_chat_bubbles_summary_on)
            } else {
                stringResource(R.string.settings_notify_chat_bubbles_summary_off)
            },
            checked = notifyChatBubbles,
            onCheckedChange = { host.setNotifyChatBubbles(it) },
            modifier = Modifier.testTag("settings_notify_chat_bubbles_toggle"),
        )
    }
}

/**
 * Top-level Connection & Background settings panel exposing auto-reconnect, Wi-Fi keep-awake,
 * and Android battery optimization status with ON_RESUME refresh.
 */
@Composable
internal fun ConnectionSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current

    val autoReconnect by host.autoReconnect.collectAsState()
    val keepWifiOn by host.keepWifiOn.collectAsState()
    val powerManager = remember(ctx) { ctx.getSystemService(PowerManager::class.java) }
    var ignoringBatteryOptimizations by remember(ctx, powerManager) {
        mutableStateOf(
            runCatching { powerManager?.isIgnoringBatteryOptimizations(ctx.packageName) == true }
                .getOrDefault(false),
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx, powerManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoringBatteryOptimizations = runCatching {
                    powerManager?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                }.getOrDefault(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONNECTIVITY, presetGroup, cs, lp)
    val reconnectSubtitle = stringResource(
        if (autoReconnect) {
            R.string.settings_connection_subtitle_reconnect_on
        } else {
            R.string.settings_connection_subtitle_reconnect_off
        },
    )
    val batterySubtitle = stringResource(
        if (ignoringBatteryOptimizations) {
            R.string.settings_connection_subtitle_battery_unrestricted
        } else {
            R.string.settings_connection_subtitle_battery_optimized
        },
    )

    ThemedToolPanel(
        title = stringResource(R.string.settings_connection_panel_title),
        subtitle = stringResource(
            R.string.settings_connection_panel_subtitle,
            reconnectSubtitle,
            batterySubtitle,
        ),
        accentColor = panelAccent,
        modifier = modifier.testTag(SETTINGS_CONNECTION_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.settings_connection_auto_reconnect_title),
            summary = if (autoReconnect) {
                stringResource(R.string.settings_connection_auto_reconnect_summary_on)
            } else {
                stringResource(R.string.settings_connection_auto_reconnect_summary_off)
            },
            checked = autoReconnect,
            onCheckedChange = { host.setAutoReconnect(it) },
            modifier = Modifier.testTag("settings_auto_reconnect_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_background_keep_wifi_on_title),
            summary = if (keepWifiOn) {
                stringResource(R.string.settings_background_keep_wifi_on_summary_on)
            } else {
                stringResource(R.string.settings_background_keep_wifi_on_summary_off)
            },
            checked = keepWifiOn,
            onCheckedChange = { host.setKeepWifiOn(it) },
            modifier = Modifier.testTag("settings_keep_wifi_on_toggle"),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button) {
                    val _ = runCatching {
                        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        if (ctx !is Activity) {
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        ctx.startActivity(intent)
                    }
                }
                .padding(vertical = 6.dp)
                .testTag("settings_battery_optimization_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_background_battery_opt_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = if (ignoringBatteryOptimizations) {
                        stringResource(R.string.settings_background_battery_opt_unrestricted)
                    } else {
                        stringResource(R.string.settings_background_battery_opt_restricted)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Surface(
                color = if (ignoringBatteryOptimizations) cs.primaryContainer else cs.surfaceVariant,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = if (ignoringBatteryOptimizations) {
                        stringResource(R.string.settings_background_battery_opt_badge_unrestricted)
                    } else {
                        stringResource(R.string.settings_background_battery_opt_badge_optimized)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ignoringBatteryOptimizations) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun NotificationCategorySettingRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    channel: BackgroundNotificationChannel,
    onOpenChannelSettings: (BackgroundNotificationChannel) -> Unit,
    toggleTag: String,
    channelButtonTag: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ThemedSwitchRow(
            title = title,
            summary = summary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(toggleTag),
        )
        ThemedButton(
            onClick = { onOpenChannelSettings(channel) },
            modifier = Modifier.testTag(channelButtonTag),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Icon(
                imageVector = Icons.Filled.Notifications,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(stringResource(R.string.settings_notification_channel_shortcut, channel.displayName))
        }
    }
}

internal fun evaluateOsNotificationsEnabled(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    areNotificationsEnabled: Boolean,
): Boolean = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
    postNotificationsGranted && areNotificationsEnabled
} else {
    areNotificationsEnabled
}

internal fun shouldRequestRuntimeNotificationPermission(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    alreadyRequested: Boolean,
    shouldShowRationale: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU &&
    !postNotificationsGranted &&
    (!alreadyRequested || shouldShowRationale)

internal fun buildAppNotificationSettingsIntent(packageName: String): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
}

private fun isPostNotificationsPermissionGranted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED

private fun isOsNotificationsEnabled(context: Context): Boolean {
    val postGranted = isPostNotificationsPermissionGranted(context)
    val nm = context.getSystemService(NotificationManager::class.java)
    val nmEnabled = runCatching { nm?.areNotificationsEnabled() ?: true }.getOrDefault(true)
    return evaluateOsNotificationsEnabled(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postGranted,
        areNotificationsEnabled = nmEnabled,
    )
}
