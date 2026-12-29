package app.linkpoint.viewer.ui

import android.os.Build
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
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

/**
 * Top-level Connection & Background settings panel exposing foreground UDP bandwidth cap presets,
 * disk cache quick-select chips, an advanced Cache Manager shortcut, auto-reconnect, Wi-Fi
 * keep-awake, and Android battery optimization status with ON_RESUME refresh.
 */
@Composable
internal fun ConnectionSettingsPanel(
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
            R.string.settings_connection_subtitle_reconnect_on
        } else {
            R.string.settings_connection_subtitle_reconnect_off
        },
    )
    val batterySubtitle = stringResource(
        when (batteryComplianceState) {
            BatteryComplianceState.UNRESTRICTED -> R.string.settings_connection_subtitle_battery_unrestricted
            BatteryComplianceState.OPTIMIZED -> R.string.settings_connection_subtitle_battery_optimized
            BatteryComplianceState.RESTRICTED -> R.string.settings_connection_subtitle_battery_restricted
        },
    )
    val baseSubtitle = stringResource(
        R.string.settings_connection_panel_subtitle,
        reconnectSubtitle,
        batterySubtitle,
    )
    val panelSubtitle = if (showExactAlarmSetting) {
        val exactAlarmSubtitle = stringResource(
            if (exactAlarmAllowed) {
                R.string.settings_connection_subtitle_exact_alarm_allowed
            } else {
                R.string.settings_connection_subtitle_exact_alarm_restricted
            },
        )
        stringResource(
            R.string.settings_connection_panel_subtitle,
            baseSubtitle,
            exactAlarmSubtitle,
        )
    } else {
        baseSubtitle
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_connection_panel_title),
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
            text = stringResource(R.string.settings_connection_max_bandwidth_title),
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
                    label = stringResource(R.string.settings_connection_bandwidth_kbps, formattedKbps),
                    selected = maxBandwidthKbps == presetKbps,
                    accent = panelAccent,
                    role = Role.RadioButton,
                    onClick = { host.setMaxBandwidthKbps(presetKbps) },
                    modifier = Modifier.testTag("settings_max_bandwidth_$presetKbps"),
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_connection_max_bandwidth_summary),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.settings_connection_disk_cache_title),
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
                    stringResource(R.string.settings_cache_size_gb, presetMb / 1024)
                } else {
                    stringResource(R.string.settings_cache_size_mb, presetMb)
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
                Text(stringResource(R.string.settings_connection_open_cache_manager))
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        val proxySummary = proxyRoutingStatusSummary(proxyConfig)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .clip(MaterialTheme.shapes.small)
                .audioClickable(role = Role.Button) {
                    showProxySettingsSheet = true
                }
                .padding(vertical = 6.dp)
                .testTag("settings_proxy_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_proxy_row_title),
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
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("settings_proxy_status_badge"),
            ) {
                Text(
                    text = stringResource(
                        if (proxyConfig.isAnyProxyEnabled) {
                            R.string.settings_proxy_status_badge_active
                        } else {
                            R.string.settings_proxy_status_badge_direct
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
                .audioClickable(role = Role.Button) {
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
                    text = stringResource(R.string.settings_background_battery_opt_title),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> R.string.settings_background_battery_opt_unrestricted
                            BatteryComplianceState.OPTIMIZED -> R.string.settings_background_battery_opt_optimized
                            BatteryComplianceState.RESTRICTED -> R.string.settings_background_battery_opt_restricted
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
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("settings_battery_optimization_badge"),
            ) {
                Text(
                    text = stringResource(
                        when (batteryComplianceState) {
                            BatteryComplianceState.UNRESTRICTED -> R.string.settings_background_battery_opt_badge_unrestricted
                            BatteryComplianceState.OPTIMIZED -> R.string.settings_background_battery_opt_badge_optimized
                            BatteryComplianceState.RESTRICTED -> R.string.settings_background_battery_opt_badge_restricted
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
                message = stringResource(R.string.settings_background_battery_opt_unavailable),
                tone = StatusBadgeTone.WARNING,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_battery_optimization_unavailable_notice"),
            )
        }
        if (showExactAlarmSetting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .clip(MaterialTheme.shapes.small)
                    .audioClickable(role = Role.Button) {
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
                        text = stringResource(R.string.settings_background_exact_alarm_title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                R.string.settings_background_exact_alarm_allowed
                            } else {
                                R.string.settings_background_exact_alarm_restricted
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
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("settings_exact_alarm_badge"),
                ) {
                    Text(
                        text = stringResource(
                            if (exactAlarmAllowed) {
                                R.string.settings_background_exact_alarm_badge_allowed
                            } else {
                                R.string.settings_background_exact_alarm_badge_restricted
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
                    message = stringResource(R.string.settings_background_exact_alarm_unavailable),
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
                text = stringResource(R.string.settings_connection_handoff_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_connection_handoff_enabled_title),
                summary = if (androidHandoffEnabled) {
                    stringResource(R.string.settings_connection_handoff_enabled_summary_on)
                } else {
                    stringResource(R.string.settings_connection_handoff_enabled_summary_off)
                },
                checked = androidHandoffEnabled,
                onCheckedChange = { host.setAndroidHandoffEnabled(it) },
                modifier = Modifier.testTag("settings_android_handoff_toggle"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.settings_connection_handoff_local_release_title),
                summary = if (localHandoffReleaseEnabled) {
                    stringResource(R.string.settings_connection_handoff_local_release_summary_on)
                } else {
                    stringResource(R.string.settings_connection_handoff_local_release_summary_off)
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
                    text = stringResource(R.string.settings_cellular_data_saver_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedSurface(
                    containerColor = if (dataSaverActive) cs.primaryContainer else cs.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("settings_cellular_data_saver_status_badge"),
                ) {
                    Text(
                        text = if (dataSaverActive) {
                            stringResource(R.string.settings_cellular_data_saver_badge_active)
                        } else {
                            stringResource(R.string.settings_cellular_data_saver_badge_standby)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dataSaverActive) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.settings_cellular_data_saver_summary),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverMode.entries.map { mode ->
                    val modeLabel = when (mode) {
                        CellularDataSaverMode.OFF -> stringResource(R.string.settings_cellular_data_saver_mode_off)
                        CellularDataSaverMode.AUTO_ON_METERED -> stringResource(R.string.settings_cellular_data_saver_mode_auto)
                        CellularDataSaverMode.ALWAYS_ON -> stringResource(R.string.settings_cellular_data_saver_mode_always)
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
                text = stringResource(R.string.settings_cellular_data_saver_preset_title),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            ThemedSegmentedSelector(
                options = CellularDataSaverPreset.entries.map { preset ->
                    val presetLabel = when (preset) {
                        CellularDataSaverPreset.BALANCED -> stringResource(R.string.settings_cellular_data_saver_preset_balanced)
                        CellularDataSaverPreset.STRICT -> stringResource(R.string.settings_cellular_data_saver_preset_strict)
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
                    text = stringResource(R.string.settings_cellular_data_saver_usage_label, sessionMbText),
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
                    Text(stringResource(R.string.settings_cellular_data_saver_usage_reset))
                }
            }
            Text(
                text = stringResource(R.string.settings_cellular_data_saver_budget_title),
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
                        stringResource(R.string.settings_cellular_data_saver_budget_off)
                    } else {
                        stringResource(R.string.settings_cellular_data_saver_budget_mb, optionMb)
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
                    message = stringResource(
                        R.string.settings_cellular_data_saver_budget_warning,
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
