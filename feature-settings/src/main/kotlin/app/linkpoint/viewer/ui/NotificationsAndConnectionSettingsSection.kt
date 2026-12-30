package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

const val SETTINGS_KEYWORD_ALERTS_PANEL_KEY = "settings_keyword_alerts_panel"
const val SETTINGS_NOTIFICATIONS_PANEL_KEY = "settings_notifications_panel"
const val SETTINGS_CONNECTION_PANEL_KEY = "settings_connection_panel"

@Composable
fun resolveKeywordAlertStyle(
    style: KeywordHighlightStyle,
    baseSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
): ResolvedKeywordAlertStyle {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    return remember(style, cs, lp, baseSurface, highContrast) {
        KeywordAlertStyleResolver.resolve(
            style = style,
            colorScheme = cs,
            linkpointColors = lp,
            baseSurface = baseSurface,
            highContrast = highContrast,
        )
    }
}

@Composable
fun resolveKeywordHighlightColor(style: KeywordHighlightStyle): Color = resolveKeywordAlertStyle(style).chipAccent

@Composable
internal fun uiSoundSuppressionSummary(
    effectiveState: UiSoundRowEffectiveState,
): String? = when (effectiveState.source) {
    UiSoundEffectiveSource.PARENT_MUTED ->
        viewerStringResource("sound_ui_source_parent_muted", "Muted by category")

    UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE ->
        viewerStringResource("sound_ui_source_silent_notification_tone", "Silent notification tone")

    else -> null
}

@Composable
internal fun friendPresenceSoundSuppressionSummary(
    onlineState: UiSoundRowEffectiveState,
    offlineState: UiSoundRowEffectiveState,
): String? = when {
    !onlineState.parentEnabled && !offlineState.parentEnabled ->
        viewerStringResource("sound_ui_source_parent_muted", "Muted by category")

    (onlineState.perEventEnabled || offlineState.perEventEnabled) &&
        !onlineState.canPlayForeground &&
        !offlineState.canPlayForeground &&
        (onlineState.isSuppressedBySilentChannelTone || offlineState.isSuppressedBySilentChannelTone) ->
        viewerStringResource("sound_ui_source_silent_notification_tone", "Silent notification tone")

    else -> null
}

@Composable
fun FriendPresenceAlertsSubsection(
    toastEnabled: Boolean,
    localChatEnabled: Boolean,
    soundEnabled: Boolean,
    onToastChange: (Boolean) -> Unit,
    onLocalChatChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    soundSummary: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = viewerStringResource("friend_presence_alerts_title", "Friend Presence Alerts"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.primary,
            modifier = Modifier.testTag("${testTagPrefix}_heading"),
        )
        Text(
            text = viewerStringResource("friend_presence_alerts_desc", "Control how friend login and logout alerts appear. Contact Set rules still override muted or highlighted friends."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_toast_title", "Floating toasts"),
            summary = viewerStringResource("friend_presence_toast_desc", "Show pop-up alerts when friends log in or out"),
            checked = toastEnabled,
            onCheckedChange = onToastChange,
            modifier = Modifier.testTag("${testTagPrefix}_toast_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_local_chat_title", "Local chat notices"),
            summary = viewerStringResource("friend_presence_local_chat_desc", "Post friend online and offline notices to Local Chat"),
            checked = localChatEnabled,
            onCheckedChange = onLocalChatChange,
            modifier = Modifier.testTag("${testTagPrefix}_local_chat_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("friend_presence_sound_title", "Foreground chime"),
            summary = soundSummary ?: viewerStringResource("friend_presence_sound_desc", "Play a chime when a friend comes online"),
            checked = soundEnabled,
            onCheckedChange = onSoundChange,
            modifier = Modifier.testTag("${testTagPrefix}_sound_toggle"),
        )
        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            contentColor = cs.onSurfaceVariant,
            useDefaultBorder = false,
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(localChatEnabled)
                .testTag("${testTagPrefix}_local_chat_preview"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = viewerStringResource("friend_presence_local_chat_preview", "System: Aria Linden is now online"),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            )
        }
    }
}

private val CONNECTION_CACHE_QUICK_PRESETS_MB = listOf(256, 512, 1024, 2048)

/**
 * Top-level Connection & Background settings panel exposing foreground UDP bandwidth cap presets,
 * disk cache quick-select chips, an advanced Cache Manager shortcut, auto-reconnect, Wi-Fi
 * keep-awake, and Android battery optimization status with ON_RESUME refresh.
 */
@Composable
fun ConnectionSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    onOpenCacheManager: (() -> Unit)? = null,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current

    val maxBandwidthKbps by host.maxBandwidthKbps.collectAsStateWithLifecycle()
    val cacheTotalLimitMb by host.cacheTotalLimitMb.collectAsStateWithLifecycle()
    val autoReconnect by host.autoReconnect.collectAsStateWithLifecycle()
    val keepWifiOn by host.keepWifiOn.collectAsStateWithLifecycle()
    val androidHandoffEnabled by host.androidHandoffEnabled.collectAsStateWithLifecycle()
    val localHandoffReleaseEnabled by host.localHandoffReleaseEnabled.collectAsStateWithLifecycle()
    val dataSaverMode by host.cellularDataSaverMode.collectAsStateWithLifecycle()
    val dataSaverPreset by host.cellularDataSaverPreset.collectAsStateWithLifecycle()
    val dataBudgetMb by host.cellularDataBudgetMb.collectAsStateWithLifecycle()
    val dataSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val meteredSessionBytes by host.meteredSessionBytes.collectAsStateWithLifecycle()
    val budgetWarningActive by host.cellularBudgetWarningActive.collectAsStateWithLifecycle()
    val exactAlarmSchedulerState by host.backgroundKeepaliveExactAlarmState.collectAsStateWithLifecycle()
    val proxyConfig by host.proxyConfig.collectAsStateWithLifecycle()
    var showProxySettingsSheet by rememberSaveable { mutableStateOf(false) }
    var batteryComplianceState by remember(ctx) {
        mutableStateOf(readBatteryComplianceState(ctx))
    }
    var batterySettingsUnavailable by remember(ctx) { mutableStateOf(false) }
    val showExactAlarmSetting = isExactAlarmSettingApplicable(sdkInt)
    var exactAlarmAllowed by remember(ctx, sdkInt) {
        mutableStateOf(readExactAlarmAllowed(ctx, sdkInt))
    }
    var exactAlarmSettingsUnavailable by remember(ctx) { mutableStateOf(false) }
    LaunchedEffect(exactAlarmSchedulerState.canScheduleExactAlarms, sdkInt) {
        exactAlarmAllowed = readExactAlarmAllowed(ctx, sdkInt)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ctx, host, sdkInt) {
        host.refreshMeteredTrafficSample()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                host.refreshMeteredTrafficSample()
                batteryComplianceState = readBatteryComplianceState(ctx)
                batterySettingsUnavailable = false
                exactAlarmAllowed = readExactAlarmAllowed(ctx, sdkInt)
                exactAlarmSettingsUnavailable = false
                host.syncBackgroundKeepalive()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONNECTIVITY, presetGroup, cs, lp)
    val reconnectSubtitle = stringResource(
        if (autoReconnect) {
            ViewerResourceBridge.stringResByName("settings_connection_subtitle_reconnect_on", "Auto-reconnect on")
        } else {
            ViewerResourceBridge.stringResByName("settings_connection_subtitle_reconnect_off", "Auto-reconnect off")
        },
    )
    val batterySubtitle = stringResource(
        when (batteryComplianceState) {
            BatteryComplianceState.UNRESTRICTED -> ViewerResourceBridge.stringResByName("settings_connection_subtitle_battery_unrestricted", "Battery Unrestricted")
            BatteryComplianceState.OPTIMIZED -> ViewerResourceBridge.stringResByName("settings_connection_subtitle_battery_optimized", "Battery Optimized")
            BatteryComplianceState.RESTRICTED -> ViewerResourceBridge.stringResByName("settings_connection_subtitle_battery_restricted", "Battery Restricted")
        },
    )
    val baseSubtitle = viewerStringResource(
        "settings_connection_panel_subtitle",
        "%1\$s · %2\$s",
        reconnectSubtitle,
        batterySubtitle,
    )
    val panelSubtitle = if (showExactAlarmSetting) {
        val exactAlarmSubtitle = stringResource(
            if (exactAlarmAllowed) {
                ViewerResourceBridge.stringResByName("settings_connection_subtitle_exact_alarm_allowed", "Alarms allowed")
            } else {
                ViewerResourceBridge.stringResByName("settings_connection_subtitle_exact_alarm_restricted", "Alarms restricted")
            },
        )
        viewerStringResource(
            "settings_connection_panel_subtitle",
            "%1\$s · %2\$s",
            baseSubtitle,
            exactAlarmSubtitle,
        )
    } else {
        baseSubtitle
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_connection_panel_title", "Connection & Background"),
        subtitle = panelSubtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_CONNECTION_PANEL_KEY),
    ) {
        val densityTokens = LocalLinkpointLook.current.densityTokens
        val bandwidthLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        Text(
            text = viewerStringResource("settings_connection_max_bandwidth_title", "Maximum bandwidth"),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            for (presetKbps in Messages.BANDWIDTH_CAP_PRESETS_KBPS) {
                val formattedKbps = remember(presetKbps, bandwidthLocaleTags) {
                    LocaleFormatters.formatInteger(presetKbps)
                }
                ThemedChip(
                    label = viewerStringResource("settings_connection_bandwidth_kbps", "%1\$s kbps", formattedKbps),
                    selected = maxBandwidthKbps == presetKbps,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setMaxBandwidthKbps(presetKbps) },
                    modifier = Modifier.testTag("settings_max_bandwidth_$presetKbps"),
                )
            }
        }
        Text(
            text = viewerStringResource("settings_connection_max_bandwidth_summary", "Caps foreground simulator UDP traffic."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = viewerStringResource("settings_connection_disk_cache_title", "Disk cache capacity"),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            for (presetMb in CONNECTION_CACHE_QUICK_PRESETS_MB) {
                val presetLabel = if (presetMb >= 1024 && presetMb % 1024 == 0) {
                    viewerStringResource("settings_cache_size_gb", "%1\$d GB", presetMb / 1024)
                } else {
                    viewerStringResource("settings_cache_size_mb", "%1\$d MB", presetMb)
                }
                ThemedChip(
                    label = presetLabel,
                    selected = cacheTotalLimitMb == presetMb,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setCacheTotalLimitMb(presetMb) },
                    modifier = Modifier.testTag("settings_connection_cache_preset_$presetMb"),
                )
            }
        }
        if (onOpenCacheManager != null) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedButton(
                onClick = onOpenCacheManager,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_open_cache_manager_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.StorageCache,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(densityTokens.compactSpacing))
                Text(viewerStringResource("settings_connection_open_cache_manager", "Open advanced cache manager"))
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        val proxySummary = proxyRoutingStatusSummary(proxyConfig)
        val proxyInteractionSource = remember { MutableInteractionSource() }
        val rowShape = LocalLinkpointLook.current.tileShape
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = proxyInteractionSource,
                    shape = rowShape,
                )
                .audioClickable(
                    interactionSource = proxyInteractionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                ) {
                    showProxySettingsSheet = true
                }
                .padding(vertical = 6.dp)
                .testTag("settings_proxy_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = viewerStringResource("settings_proxy_row_title", "Proxy Settings"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = proxySummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val (proxyBadgeBg, proxyBadgeFg) = if (proxyConfig.isAnyProxyEnabled) {
                cs.primaryContainer to cs.onPrimaryContainer
            } else {
                cs.surfaceVariant to cs.onSurfaceVariant
            }
            ThemedSurface(
                containerColor = proxyBadgeBg,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.testTag("settings_proxy_status_badge"),
            ) {
                Text(
                    text = stringResource(
                        if (proxyConfig.isAnyProxyEnabled) {
                            ViewerResourceBridge.stringResByName("settings_proxy_status_badge_active", "Active")
                        } else {
                            ViewerResourceBridge.stringResByName("settings_proxy_status_badge_direct", "Direct")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = proxyBadgeFg,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                )
            }
        }
        if (showProxySettingsSheet) {
            ProxySettingsSheet(
                host = host,
                onDismiss = { showProxySettingsSheet = false },
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = viewerStringResource("settings_connection_auto_reconnect_title", "Auto-Reconnect After Network Change"),
            summary = if (autoReconnect) {
                viewerStringResource("settings_connection_auto_reconnect_summary_on", "Active — if the connection drops or you switch networks, Linkpoint logs back in at your last location automatically")
            } else {
                viewerStringResource("settings_connection_auto_reconnect_summary_off", "Off — a dropped connection stays logged out until you sign in again")
            },
            checked = autoReconnect,
            onCheckedChange = { host.setAutoReconnect(it) },
            modifier = Modifier.testTag("settings_auto_reconnect_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_background_keep_wifi_on_title", "Keep Wi-Fi Awake While Connected"),
            summary = if (keepWifiOn) {
                viewerStringResource("settings_background_keep_wifi_on_summary_on", "Active — holds a low-latency Wi-Fi lock while active, on voice calls, or reconnecting, and releases it when idle in the background")
            } else {
                viewerStringResource("settings_background_keep_wifi_on_summary_off", "Off — lets Android sleep Wi-Fi when idle to save battery")
            },
            checked = keepWifiOn,
            onCheckedChange = { host.setKeepWifiOn(it) },
            modifier = Modifier.testTag("settings_keep_wifi_on_toggle"),
        )
        val batteryInteractionSource = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(rowShape)
                .themedInteractiveState(
                    interactionSource = batteryInteractionSource,
                    shape = rowShape,
                )
                .audioClickable(
                    interactionSource = batteryInteractionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                ) {
                    val outcome = openBatteryOptimizationSettings(ctx)
                    batterySettingsUnavailable = outcome == BatterySettingsLaunchOutcome.UNAVAILABLE
                }
                .padding(vertical = 6.dp)
                .testTag("settings_battery_optimization_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = viewerStringResource("settings_background_battery_opt_title", "Android Battery Optimization"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_unrestricted", "Unrestricted — Android will not pause Linkpoint in the background. Tap to review system settings.")
                            BatteryComplianceState.OPTIMIZED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_optimized", "Optimized — Android may throttle or pause background sessions. Tap to open system battery settings.")
                            BatteryComplianceState.RESTRICTED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_restricted", "Restricted — Android blocks background sessions and service restarts. Tap to open battery settings and choose Optimized or Unrestricted.")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val (badgeContainerColor, badgeContentColor) = when (batteryComplianceState) {
                BatteryComplianceState.UNRESTRICTED -> cs.primaryContainer to cs.onPrimaryContainer
                BatteryComplianceState.OPTIMIZED -> cs.surfaceVariant to cs.onSurfaceVariant
                BatteryComplianceState.RESTRICTED -> cs.errorContainer to cs.onErrorContainer
            }
            ThemedSurface(
                containerColor = badgeContainerColor,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.testTag("settings_battery_optimization_badge"),
            ) {
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_badge_unrestricted", "Unrestricted")
                            BatteryComplianceState.OPTIMIZED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_badge_optimized", "Optimized")
                            BatteryComplianceState.RESTRICTED -> ViewerResourceBridge.stringResByName("settings_background_battery_opt_badge_restricted", "Restricted")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContentColor,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                )
            }
        }
        if (batterySettingsUnavailable) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_background_battery_opt_unavailable", "Could not open system battery settings automatically. Open Android Settings, go to Apps, select Linkpoint, and choose Battery."),
                tone = StatusBadgeTone.WARNING,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_battery_optimization_unavailable_notice"),
            )
        }
        if (showExactAlarmSetting) {
            val exactAlarmInteractionSource = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .clip(rowShape)
                    .themedInteractiveState(
                        interactionSource = exactAlarmInteractionSource,
                        shape = rowShape,
                    )
                    .audioClickable(
                        interactionSource = exactAlarmInteractionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                    ) {
                        val outcome = openExactAlarmPermissionSettings(ctx, sdkInt)
                        exactAlarmSettingsUnavailable = outcome == ExactAlarmSettingsLaunchOutcome.UNAVAILABLE
                    }
                    .padding(vertical = 6.dp)
                    .testTag("settings_exact_alarm_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = viewerStringResource("settings_background_exact_alarm_title", "Alarms & reminders"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                ViewerResourceBridge.stringResByName("settings_background_exact_alarm_allowed", "Allowed — Linkpoint can schedule exact 25-second background keepalive alarms during Doze. Tap to review system settings.")
                            } else {
                                ViewerResourceBridge.stringResByName("settings_background_exact_alarm_restricted", "Restricted — Android may delay 25-second background keepalive alarms under Doze and drop idle sessions. Tap to allow Alarms & reminders.")
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                val (alarmBadgeContainerColor, alarmBadgeContentColor) = if (exactAlarmAllowed) {
                    cs.primaryContainer to cs.onPrimaryContainer
                } else {
                    cs.errorContainer to cs.onErrorContainer
                }
                ThemedSurface(
                    containerColor = alarmBadgeContainerColor,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier.testTag("settings_exact_alarm_badge"),
                ) {
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                ViewerResourceBridge.stringResByName("settings_background_exact_alarm_badge_allowed", "Allowed")
                            } else {
                                ViewerResourceBridge.stringResByName("settings_background_exact_alarm_badge_restricted", "Restricted")
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = alarmBadgeContentColor,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            if (exactAlarmSettingsUnavailable) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource("settings_background_exact_alarm_unavailable", "Could not open Alarms & reminders settings automatically. Open Android Settings, go to Apps, select Linkpoint, and allow Alarms & reminders."),
                    tone = StatusBadgeTone.WARNING,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_exact_alarm_unavailable_notice"),
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_android_handoff_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = viewerStringResource("settings_connection_handoff_section_title", "Device Handoff (Android 17)"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = viewerStringResource("settings_connection_handoff_enabled_title", "Android 17 Handoff (Continue On)"),
                summary = if (androidHandoffEnabled) {
                    viewerStringResource("settings_connection_handoff_enabled_summary_on", "Active — lets nearby Android 17 devices continue your region and active tab (or open a web SLURL on desktop)")
                } else {
                    viewerStringResource("settings_connection_handoff_enabled_summary_off", "Off — Linkpoint will not advertise active session navigation to nearby Android 17 devices")
                },
                checked = androidHandoffEnabled,
                onCheckedChange = { host.setAndroidHandoffEnabled(it) },
                modifier = Modifier.testTag("settings_android_handoff_toggle"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("settings_connection_handoff_local_release_title", "Local-Network Session Release"),
                summary = if (localHandoffReleaseEnabled) {
                    viewerStringResource("settings_connection_handoff_local_release_summary_on", "Opted in — briefly advertises a single-use local Wi-Fi release token during handoff so this device logs out cleanly before the other device signs in")
                } else {
                    viewerStringResource("settings_connection_handoff_local_release_summary_off", "Off — receiving devices sign in normally without requesting an automatic LAN logout from this device")
                },
                checked = localHandoffReleaseEnabled,
                onCheckedChange = { host.setLocalHandoffReleaseEnabled(it) },
                enabled = androidHandoffEnabled,
                modifier = Modifier.testTag("settings_local_handoff_release_toggle"),
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_cellular_data_saver_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = viewerStringResource("settings_cellular_data_saver_title", "Cellular Data Saver"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedSurface(
                    containerColor = if (dataSaverActive) cs.primaryContainer else cs.surfaceVariant,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier.testTag("settings_cellular_data_saver_status_badge"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = if (dataSaverActive) {
                            viewerStringResource("settings_cellular_data_saver_badge_active", "Active")
                        } else {
                            viewerStringResource("settings_cellular_data_saver_badge_standby", "Standby")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dataSaverActive) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            Text(
                text = viewerStringResource("settings_cellular_data_saver_summary", "Caps texture resolution, pauses predictive preloading, and holds parcel audio on metered cellular networks without changing saved Wi-Fi settings"),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverMode.entries.map { mode ->
                    val modeLabel = when (mode) {
                        CellularDataSaverMode.OFF -> viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
                        CellularDataSaverMode.AUTO_ON_METERED -> viewerStringResource("settings_cellular_data_saver_mode_auto", "Auto on cellular")
                        CellularDataSaverMode.ALWAYS_ON -> viewerStringResource("settings_cellular_data_saver_mode_always", "Always on")
                    }
                    ThemedSegmentedOption(
                        value = mode,
                        label = modeLabel,
                        testTag = "settings_cellular_mode_${mode.key}",
                    )
                },
                selectedValue = dataSaverMode,
                onSelect = { host.setCellularDataSaverMode(it) },
                role = Role.RadioButton,
                compact = true,
            )
            Text(
                text = viewerStringResource("settings_cellular_data_saver_preset_title", "Cellular Texture Preset"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverPreset.entries.map { preset ->
                    val presetLabel = when (preset) {
                        CellularDataSaverPreset.BALANCED -> viewerStringResource("settings_cellular_data_saver_preset_balanced", "Balanced (512 px)")
                        CellularDataSaverPreset.STRICT -> viewerStringResource("settings_cellular_data_saver_preset_strict", "Strict (256 px)")
                    }
                    ThemedSegmentedOption(
                        value = preset,
                        label = presetLabel,
                        testTag = "settings_cellular_preset_${preset.key}",
                    )
                },
                selectedValue = dataSaverPreset,
                onSelect = { host.setCellularDataSaverPreset(it) },
                role = Role.RadioButton,
                compact = true,
            )
            val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
            val sessionMbText = remember(meteredSessionBytes, activeLocaleTags) {
                LocaleFormatters.formatDecimal(
                    CellularDataSaverPolicy.bytesToMegabytes(meteredSessionBytes),
                    decimals = 1,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = viewerStringResource("settings_cellular_data_saver_usage_label", "Session metered usage: %1\$s MB", sessionMbText),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_cellular_session_usage"),
                )
                ThemedButton(
                    onClick = { host.resetMeteredSessionTraffic() },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.testTag("settings_cellular_usage_reset"),
                ) {
                    Text(viewerStringResource("settings_cellular_data_saver_usage_reset", "Reset"))
                }
            }
            Text(
                text = viewerStringResource("settings_cellular_data_saver_budget_title", "Session MB Warning Limit"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (optionMb in CellularDataSaverPolicy.BUDGET_OPTIONS_MB) {
                    val budgetLabel = if (optionMb == 0) {
                        viewerStringResource("settings_cellular_data_saver_budget_off", "Off")
                    } else {
                        viewerStringResource("settings_cellular_data_saver_budget_mb", "%1\$d MB", optionMb)
                    }
                    ThemedChip(
                        label = budgetLabel,
                        selected = dataBudgetMb == optionMb,
                        accent = panelAccent,
                        role = Role.RadioButton,
                        onClick = { host.setCellularDataBudgetMb(optionMb) },
                        modifier = Modifier.testTag("settings_cellular_budget_$optionMb"),
                    )
                }
            }
            if (budgetWarningActive && dataBudgetMb > 0) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        "settings_cellular_data_saver_budget_warning",
                        "Session cellular usage (%1\$s MB) has reached your %2\$d MB warning limit.",
                        sessionMbText,
                        dataBudgetMb,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_cellular_budget_warning"),
                )
            }
        }
    }
}

fun evaluateOsNotificationsEnabled(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    areNotificationsEnabled: Boolean,
): Boolean = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
    postNotificationsGranted && areNotificationsEnabled
} else {
    areNotificationsEnabled
}

fun shouldRequestRuntimeNotificationPermission(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !postNotificationsGranted

fun shouldOpenNotificationSettingsAfterDenial(
    sdkInt: Int,
    granted: Boolean,
    shouldShowRationale: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !shouldShowRationale

fun buildAppNotificationSettingsIntent(packageName: String): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
}

fun isPostNotificationsPermissionGranted(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    context.checkSelfPermission(
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED

@Composable
fun rememberOsNotificationsEnabled(
    context: Context,
    lifecycle: Lifecycle,
    permissionVersions: StateFlow<Int>,
    initialEnabled: Boolean,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    checker: (Context) -> Boolean = ::isOsNotificationsEnabled,
): Boolean {
    val appContext = remember(context) { context.applicationContext ?: context }
    val currentChecker by rememberUpdatedState(checker)
    // Refresh events belong to one long-lived producer, not to recomposition keys.
    // The permission result already increments permissionVersions; its launcher
    // must not also schedule another query. The resume counter and the last
    // checked pair live outside the effect: an effect restart (for example on
    // pause) replays the current pair, and that replay must not schedule a
    // second OS check or reset the retained result to initialEnabled. Only a
    // future resume or a new permission version is a new pair.
    val resumes = remember(lifecycle) { MutableStateFlow(0L) }
    DisposableEffect(lifecycle) {
        val observer = lifecycle.observeFutureResumes { resumes.value += 1 }
        onDispose { lifecycle.removeObserver(observer) }
    }
    var enabled by remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf(initialEnabled)
    }
    val lastChecked = remember(appContext, lifecycle, permissionVersions, ioDispatcher) {
        mutableStateOf<Pair<Int, Long>?>(null)
    }
    LaunchedEffect(appContext, lifecycle, permissionVersions, ioDispatcher) {
        combine(permissionVersions, resumes) { permission, resume -> permission to resume }
            .collectLatest { pair ->
                if (lastChecked.value == pair) return@collectLatest
                lastChecked.value = pair
                val check = currentChecker
                enabled = withContext(ioDispatcher) { check(appContext) }
            }
    }
    return enabled
}

/**
 * Ignore lifecycle catch-up (synchronous or deferred) while already resumed; require an
 * [Lifecycle.Event.ON_PAUSE] transition before firing on a subsequent [Lifecycle.Event.ON_RESUME].
 * The panel's initial check already covers the current permission/OS state.
 */
fun Lifecycle.observeFutureResumes(onResume: () -> Unit): LifecycleEventObserver {
    var readyForNextResume = !currentState.isAtLeast(Lifecycle.State.RESUMED)
    var observingLiveEvents = false
    val observer = LifecycleEventObserver { _, event ->
        if (!observingLiveEvents) return@LifecycleEventObserver
        when (event) {
            Lifecycle.Event.ON_PAUSE -> readyForNextResume = true

            Lifecycle.Event.ON_RESUME -> {
                if (readyForNextResume) {
                    readyForNextResume = false
                    onResume()
                }
            }

            else -> Unit
        }
    }
    addObserver(observer)
    observingLiveEvents = true
    return observer
}

fun isOsNotificationsEnabled(context: Context): Boolean {
    val postGranted = isPostNotificationsPermissionGranted(context)
    val nm = context.getSystemService(NotificationManager::class.java)
    val nmEnabled = runCatching { nm?.areNotificationsEnabled() ?: true }.getOrDefault(true)
    return evaluateOsNotificationsEnabled(
        sdkInt = Build.VERSION.SDK_INT,
        postNotificationsGranted = postGranted,
        areNotificationsEnabled = nmEnabled,
    )
}

enum class BatteryComplianceState {
    UNRESTRICTED,
    OPTIMIZED,
    RESTRICTED,
}

enum class BatterySettingsLaunchOutcome {
    OPENED_BATTERY_OPTIMIZATION_LIST,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

enum class ExactAlarmSettingsLaunchOutcome {
    OPENED_EXACT_ALARM_SETTINGS,
    OPENED_APP_DETAILS_FALLBACK,
    UNAVAILABLE,
}

fun isExactAlarmSettingApplicable(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

fun readExactAlarmAllowed(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = EventReminderScheduler.canScheduleExactAlarms(context, sdkInt)

/**
 * Opens package-scoped Android Alarms & reminders settings on API 31+, falling back to
 * Linkpoint's App Info screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM
 * omits or fails to resolve [Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM].
 */
fun openExactAlarmPermissionSettings(
    context: Context,
    sdkInt: Int = Build.VERSION.SDK_INT,
): ExactAlarmSettingsLaunchOutcome {
    val primary = EventReminderScheduler.buildExactAlarmSettingsIntent(context, sdkInt).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (primary.resolveActivity(context.packageManager) != null && runCatching { context.startActivity(primary) }.isSuccess) {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            primary.action == Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
        ) {
            ExactAlarmSettingsLaunchOutcome.OPENED_EXACT_ALARM_SETTINGS
        } else {
            ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
        }
    }
    if (primary.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
        fallback.resolveActivity(context.packageManager) != null &&
        runCatching { context.startActivity(fallback) }.isSuccess
    ) {
        return ExactAlarmSettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return ExactAlarmSettingsLaunchOutcome.UNAVAILABLE
}

fun classifyBatteryComplianceState(
    isIgnoringBatteryOptimizations: Boolean,
    isBackgroundRestricted: Boolean,
    isStandbyBucketRestricted: Boolean = false,
): BatteryComplianceState = when {
    isIgnoringBatteryOptimizations -> BatteryComplianceState.UNRESTRICTED
    isBackgroundRestricted || isStandbyBucketRestricted -> BatteryComplianceState.RESTRICTED
    else -> BatteryComplianceState.OPTIMIZED
}

fun readBatteryComplianceState(context: Context): BatteryComplianceState {
    val powerManager = context.getSystemService(PowerManager::class.java)
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val usageStatsManager = context.getSystemService(UsageStatsManager::class.java)
    val ignoringBatteryOptimizations = runCatching {
        powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)
    val backgroundRestricted = runCatching {
        activityManager?.isBackgroundRestricted == true
    }.getOrDefault(false)
    val standbyBucketRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            val bucket = usageStatsManager?.appStandbyBucket
            bucket != null && bucket >= UsageStatsManager.STANDBY_BUCKET_RESTRICTED
        }.getOrDefault(false)
    } else {
        false
    }
    return classifyBatteryComplianceState(
        isIgnoringBatteryOptimizations = ignoringBatteryOptimizations,
        isBackgroundRestricted = backgroundRestricted,
        isStandbyBucketRestricted = standbyBucketRestricted,
    )
}

fun buildBatteryOptimizationSettingsIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

fun launchBatterySettingsWithFallback(
    resolvePrimary: () -> Boolean,
    startPrimary: () -> Unit,
    resolveFallback: () -> Boolean,
    startFallback: () -> Unit,
): BatterySettingsLaunchOutcome {
    if (resolvePrimary() && runCatching { startPrimary() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_BATTERY_OPTIMIZATION_LIST
    }
    if (resolveFallback() && runCatching { startFallback() }.isSuccess) {
        return BatterySettingsLaunchOutcome.OPENED_APP_DETAILS_FALLBACK
    }
    return BatterySettingsLaunchOutcome.UNAVAILABLE
}

/**
 * Opens Android's battery optimization list, falling back to Linkpoint's package-scoped App Info
 * screen ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) when an OEM omits or fails to launch
 * [Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS].
 */
fun openBatteryOptimizationSettings(context: Context): BatterySettingsLaunchOutcome {
    val primary = buildBatteryOptimizationSettingsIntent().apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val fallback = buildAppDetailsSettingsIntent(context.packageName).apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return launchBatterySettingsWithFallback(
        resolvePrimary = { primary.resolveActivity(context.packageManager) != null },
        startPrimary = { context.startActivity(primary) },
        resolveFallback = { fallback.resolveActivity(context.packageManager) != null },
        startFallback = { context.startActivity(fallback) },
    )
}
