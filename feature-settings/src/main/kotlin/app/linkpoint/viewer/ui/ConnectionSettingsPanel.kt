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
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredTrafficSubsystem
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
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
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
    val autoReconnect by host.autoReconnect.collectAsStateWithLifecycle()
    val keepWifiOn by host.keepWifiOn.collectAsStateWithLifecycle()
    val androidHandoffEnabled by host.androidHandoffEnabled.collectAsStateWithLifecycle()
    val localHandoffReleaseEnabled by host.localHandoffReleaseEnabled.collectAsStateWithLifecycle()
    val dataSaverMode by host.cellularDataSaverMode.collectAsStateWithLifecycle()
    val dataSaverPreset by host.cellularDataSaverPreset.collectAsStateWithLifecycle()
    val effectiveDataSaverPreset by host.effectiveCellularDataSaverPreset.collectAsStateWithLifecycle()
    val dataBudgetMb by host.cellularDataBudgetMb.collectAsStateWithLifecycle()
    val hourlyDataBudgetMb by host.cellularHourlyDataBudgetMb.collectAsStateWithLifecycle()
    val dataSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val meteredSessionBytes by host.meteredSessionBytes.collectAsStateWithLifecycle()
    val meteredTrafficSnapshot by host.meteredTrafficSnapshot.collectAsStateWithLifecycle()
    val budgetWarningActive by host.cellularBudgetWarningActive.collectAsStateWithLifecycle()
    val hourlyBudgetWarningActive by host.cellularHourlyBudgetWarningActive.collectAsStateWithLifecycle()
    val thermalCoordinationEnabled by host.cellularThermalCoordinationEnabled.collectAsStateWithLifecycle()
    val thermalPresetState by host.thermalPresetState.collectAsStateWithLifecycle()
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
                .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("settings_proxy_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_proxy_row_title),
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
                            FeatureSettingsR.string.settings_proxy_status_badge_active
                        } else {
                            ViewerResourceBridge.stringResByName("settings_proxy_status_badge_direct", "Direct")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = proxyBadgeFg,
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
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
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_android_handoff_section"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.settings_connection_handoff_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_title),
                summary = if (androidHandoffEnabled) {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_summary_on)
                } else {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_enabled_summary_off)
                },
                checked = androidHandoffEnabled,
                onCheckedChange = { host.setAndroidHandoffEnabled(it) },
                modifier = Modifier.testTag("settings_android_handoff_toggle"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_title),
                summary = if (localHandoffReleaseEnabled) {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_summary_on)
                } else {
                    stringResource(FeatureSettingsR.string.settings_connection_handoff_local_release_summary_off)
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
                    text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_title),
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
                            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_badge_active)
                        } else {
                            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_badge_standby)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dataSaverActive) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            }
            Text(
                text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_summary),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverMode.entries.map { mode ->
                    val modeLabel = when (mode) {
                        CellularDataSaverMode.OFF -> viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
                        CellularDataSaverMode.AUTO_ON_METERED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_auto)
                        CellularDataSaverMode.ALWAYS_ON -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_always)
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
                text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_title),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverPreset.entries.map { preset ->
                    val presetLabel = when (preset) {
                        CellularDataSaverPreset.BALANCED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_balanced)
                        CellularDataSaverPreset.STRICT -> viewerStringResource("settings_cellular_data_saver_preset_strict", "Strict (256 px)")
                        CellularDataSaverPreset.ULTRA -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_ultra)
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
            val voiceCapLabel = dataSaverPreset.maxVoiceBitrateBps?.let { bps ->
                stringResource(FeatureSettingsR.string.settings_cellular_data_saver_voice_cap_kbps, bps / 1_000)
            } ?: stringResource(FeatureSettingsR.string.settings_cellular_data_saver_voice_unlimited)
            Text(
                text = stringResource(
                    FeatureSettingsR.string.settings_cellular_data_saver_preset_details,
                    dataSaverPreset.maxTextureDimension,
                    dataSaverPreset.meshMaxConcurrent,
                    voiceCapLabel,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_cellular_preset_details"),
            )
            val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
            val sessionMbText = remember(meteredSessionBytes, activeLocaleTags) {
                LocaleFormatters.formatDecimal(
                    CellularDataSaverPolicy.bytesToMegabytes(meteredSessionBytes),
                    decimals = 1,
                )
            }
            val forecastRateMbPerHour = meteredTrafficSnapshot.forecast.mbPerHour
            val forecastRateText = remember(forecastRateMbPerHour, activeLocaleTags) {
                forecastRateMbPerHour?.let { mbPerHr ->
                    LocaleFormatters.formatDecimal(mbPerHr, decimals = 1)
                }
            }
            val forecastDisplayValue = if (forecastRateText != null) {
                val baseRate = stringResource(
                    FeatureSettingsR.string.settings_cellular_data_saver_forecast_rate_mb_hr,
                    forecastRateText,
                )
                val etaMinutes = meteredTrafficSnapshot.forecast.estimatedMinutesToSessionBudget
                    ?: meteredTrafficSnapshot.forecast.estimatedMinutesToHourlyBudget
                if (etaMinutes != null) {
                    val etaText = stringResource(
                        FeatureSettingsR.string.settings_cellular_data_saver_forecast_eta_minutes,
                        etaMinutes,
                    )
                    "$baseRate · $etaText"
                } else {
                    baseRate
                }
            } else {
                "—"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_usage_label, sessionMbText),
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
                    Text(stringResource(FeatureSettingsR.string.settings_cellular_data_saver_usage_reset))
                }
            }
            Text(
                text = stringResource(
                    FeatureSettingsR.string.settings_cellular_data_saver_forecast_label,
                    forecastDisplayValue,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_cellular_hourly_forecast"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_cellular_breakdown_section"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                ) {
                    val breakdown = meteredTrafficSnapshot.breakdown
                    for (subsystem in MeteredTrafficSubsystem.entries) {
                        val subsystemLabel = when (subsystem) {
                            MeteredTrafficSubsystem.TEXTURES -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_textures)
                            MeteredTrafficSubsystem.MESHES -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_meshes)
                            MeteredTrafficSubsystem.MATERIALS -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_materials)
                            MeteredTrafficSubsystem.SCULPTS -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_sculpts)
                            MeteredTrafficSubsystem.UDP -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_udp)
                            MeteredTrafficSubsystem.PARCEL_AUDIO -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_parcel_audio)
                            MeteredTrafficSubsystem.VOICE -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_voice)
                            MeteredTrafficSubsystem.OTHER -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_breakdown_other)
                        }
                        val subsystemBytes = breakdown.bytesFor(subsystem)
                        val subsystemMbText = remember(subsystemBytes, activeLocaleTags) {
                            LocaleFormatters.formatDecimal(
                                CellularDataSaverPolicy.bytesToMegabytes(subsystemBytes),
                                decimals = 1,
                            )
                        }
                        ThemedSurface(
                            containerColor = cs.surfaceVariant,
                            shape = LocalLinkpointLook.current.tileShape,
                            modifier = Modifier.testTag("settings_cellular_breakdown_${subsystem.key}"),
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Text(
                                text = stringResource(
                                    FeatureSettingsR.string.settings_cellular_data_saver_breakdown_item,
                                    subsystemLabel,
                                    subsystemMbText,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                ),
                            )
                        }
                    }
                }
            }
            Text(
                text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_budget_title),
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
                        stringResource(FeatureSettingsR.string.settings_cellular_data_saver_budget_off)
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
                    message = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_budget_warning, sessionMbText, dataBudgetMb),
                    tone = StatusBadgeTone.ERROR,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_cellular_budget_warning"),
                )
            }
            Text(
                text = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_hourly_budget_title),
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
                for (optionMb in CellularDataSaverPolicy.HOURLY_BUDGET_OPTIONS_MB) {
                    val hourlyLabel = if (optionMb == 0) {
                        stringResource(FeatureSettingsR.string.settings_cellular_data_saver_budget_off)
                    } else {
                        stringResource(FeatureSettingsR.string.settings_cellular_data_saver_hourly_budget_mb, optionMb)
                    }
                    ThemedChip(
                        label = hourlyLabel,
                        selected = hourlyDataBudgetMb == optionMb,
                        accent = panelAccent,
                        role = Role.RadioButton,
                        onClick = { host.setCellularHourlyDataBudgetMb(optionMb) },
                        modifier = Modifier.testTag("settings_cellular_hourly_budget_$optionMb"),
                    )
                }
            }
            if (hourlyBudgetWarningActive && hourlyDataBudgetMb > 0) {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        FeatureSettingsR.string.settings_cellular_data_saver_hourly_budget_warning,
                        forecastRateText ?: "—",
                        hourlyDataBudgetMb,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_cellular_hourly_budget_warning"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_thermal_title),
                summary = if (thermalCoordinationEnabled) {
                    stringResource(FeatureSettingsR.string.settings_cellular_data_saver_thermal_summary_on)
                } else {
                    stringResource(FeatureSettingsR.string.settings_cellular_data_saver_thermal_summary_off)
                },
                checked = thermalCoordinationEnabled,
                onCheckedChange = { host.setCellularThermalCoordinationEnabled(it) },
                modifier = Modifier.testTag("settings_cellular_thermal_coordination_toggle"),
            )
            if (thermalPresetState.thermalStepDownActive) {
                val effectivePresetLabel = when (effectiveDataSaverPreset) {
                    CellularDataSaverPreset.BALANCED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_balanced)
                    CellularDataSaverPreset.STRICT -> viewerStringResource("settings_cellular_data_saver_preset_strict", "Strict (256 px)")
                    CellularDataSaverPreset.ULTRA -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_ultra)
                }
                ThemedInlineStatusBanner(
                    message = stringResource(
                        FeatureSettingsR.string.settings_cellular_data_saver_thermal_active_banner,
                        effectivePresetLabel,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_cellular_thermal_stepdown_status"),
                )
            }
        }
    }
}
