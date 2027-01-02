package app.linkpoint.viewer.ui

import android.os.Build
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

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
    val preferredBrowserBehavior by host.preferredBrowserBehavior.collectAsStateWithLifecycle()
    val autoReconnect by host.autoReconnect.collectAsStateWithLifecycle()
    val keepWifiOn by host.keepWifiOn.collectAsStateWithLifecycle()
    val exactAlarmSchedulerState by host.backgroundKeepaliveExactAlarmState.collectAsStateWithLifecycle()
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
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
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
            FeatureSettingsR.string.settings_connection_subtitle_reconnect_on
        } else {
            FeatureSettingsR.string.settings_connection_subtitle_reconnect_off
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
            text = stringResource(FeatureSettingsR.string.settings_connection_max_bandwidth_title),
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
            text = stringResource(FeatureSettingsR.string.settings_connection_max_bandwidth_summary),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = stringResource(FeatureSettingsR.string.settings_connection_disk_cache_title),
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
                Text(stringResource(FeatureSettingsR.string.settings_connection_open_cache_manager))
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Text(
            text = stringResource(FeatureSettingsR.string.settings_connection_web_browser_title),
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
            val browserOptions = listOf(
                Triple(
                    PreferredBrowserBehavior.IN_APP_ALL,
                    FeatureSettingsR.string.settings_connection_web_browser_in_app_all,
                    "settings_web_browser_in_app_all",
                ),
                Triple(
                    PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
                    FeatureSettingsR.string.settings_connection_web_browser_in_app_sl_only,
                    "settings_web_browser_in_app_sl_only",
                ),
                Triple(
                    PreferredBrowserBehavior.SYSTEM_BROWSER,
                    FeatureSettingsR.string.settings_connection_web_browser_system,
                    "settings_web_browser_system",
                ),
            )
            for ((behavior, labelRes, tag) in browserOptions) {
                val isSelected = preferredBrowserBehavior == behavior
                ThemedChip(
                    label = stringResource(labelRes),
                    selected = isSelected,
                    icon = if (isSelected) LinkpointIcons.Status.Confirm else null,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setPreferredBrowserBehavior(behavior) },
                    modifier = Modifier.testTag(tag),
                )
            }
        }
        Text(
            text = stringResource(
                when (preferredBrowserBehavior) {
                    PreferredBrowserBehavior.IN_APP_ALL ->
                        FeatureSettingsR.string.settings_connection_web_browser_summary_in_app_all

                    PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY ->
                        FeatureSettingsR.string.settings_connection_web_browser_summary_in_app_sl_only

                    PreferredBrowserBehavior.SYSTEM_BROWSER ->
                        FeatureSettingsR.string.settings_connection_web_browser_summary_system
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        val rowShape = LocalLinkpointLook.current.tileShape
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_connection_auto_reconnect_title),
            summary = if (autoReconnect) {
                stringResource(FeatureSettingsR.string.settings_connection_auto_reconnect_summary_on)
            } else {
                stringResource(FeatureSettingsR.string.settings_connection_auto_reconnect_summary_off)
            },
            checked = autoReconnect,
            onCheckedChange = { host.setAutoReconnect(it) },
            modifier = Modifier.testTag("settings_auto_reconnect_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_background_keep_wifi_on_title),
            summary = if (keepWifiOn) {
                stringResource(FeatureSettingsR.string.settings_background_keep_wifi_on_summary_on)
            } else {
                stringResource(FeatureSettingsR.string.settings_background_keep_wifi_on_summary_off)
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
                .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("settings_battery_optimization_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_background_battery_opt_title),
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
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                )
            }
        }
        if (batterySettingsUnavailable) {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureSettingsR.string.settings_background_battery_opt_unavailable),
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
                    .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                    .testTag("settings_exact_alarm_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_background_exact_alarm_title),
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
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            }
            if (exactAlarmSettingsUnavailable) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureSettingsR.string.settings_background_exact_alarm_unavailable),
                    tone = StatusBadgeTone.WARNING,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_exact_alarm_unavailable_notice"),
                )
            }
        }
    }
}
