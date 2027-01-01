package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredTrafficSubsystem
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as ViewerUiComponentsR

/**
 * Top-level Cellular Data Saver settings panel exposing metered-network mode, texture presets,
 * session usage, hourly burn-rate forecast, per-subsystem traffic attribution, session/hourly
 * budgets, and thermal-linked preset step-down with ON_RESUME metered traffic refresh.
 */
@Composable
fun CellularDataSaverSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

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

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, host) {
        host.refreshMeteredTrafficSample()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                host.refreshMeteredTrafficSample()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONNECTIVITY, presetGroup, cs, lp)
    val effectivePresetLabel = when (effectiveDataSaverPreset) {
        CellularDataSaverPreset.BALANCED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_balanced)
        CellularDataSaverPreset.STRICT -> viewerStringResource("settings_cellular_data_saver_preset_strict", "Strict (256 px)")
        CellularDataSaverPreset.ULTRA -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_preset_ultra)
    }
    val modeLabel = when (dataSaverMode) {
        CellularDataSaverMode.OFF -> viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
        CellularDataSaverMode.AUTO_ON_METERED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_auto)
        CellularDataSaverMode.ALWAYS_ON -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_always)
    }
    val panelSubtitle = when {
        dataSaverMode == CellularDataSaverMode.OFF -> modeLabel

        dataSaverActive -> viewerStringResource(
            "settings_connection_panel_subtitle",
            "%1\$s · %2\$s",
            stringResource(FeatureSettingsR.string.settings_cellular_data_saver_badge_active),
            effectivePresetLabel,
        )

        else -> viewerStringResource(
            "settings_connection_panel_subtitle",
            "%1\$s · %2\$s",
            modeLabel,
            effectivePresetLabel,
        )
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_cellular_data_saver_title),
        subtitle = panelSubtitle,
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag(SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY),
    ) {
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
                    val optionLabel = when (mode) {
                        CellularDataSaverMode.OFF -> viewerStringResource("settings_cellular_data_saver_mode_off", "Off")
                        CellularDataSaverMode.AUTO_ON_METERED -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_auto)
                        CellularDataSaverMode.ALWAYS_ON -> stringResource(FeatureSettingsR.string.settings_cellular_data_saver_mode_always)
                    }
                    ThemedSegmentedOption(
                        value = mode,
                        label = optionLabel,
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
                    ViewerUiComponentsR.string.settings_cellular_data_saver_forecast_rate_mb_hr,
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
                    text = stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_usage_label, sessionMbText),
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
                            MeteredTrafficSubsystem.TEXTURES -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_textures)
                            MeteredTrafficSubsystem.MESHES -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_meshes)
                            MeteredTrafficSubsystem.MATERIALS -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_materials)
                            MeteredTrafficSubsystem.SCULPTS -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_sculpts)
                            MeteredTrafficSubsystem.UDP -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_udp)
                            MeteredTrafficSubsystem.PARCEL_AUDIO -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_parcel_audio)
                            MeteredTrafficSubsystem.VOICE -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_voice)
                            MeteredTrafficSubsystem.OTHER -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_other)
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
