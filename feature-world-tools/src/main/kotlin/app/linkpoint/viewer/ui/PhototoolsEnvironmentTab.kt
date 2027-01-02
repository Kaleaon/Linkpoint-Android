package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.PhototoolsWaterPresets
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
fun waterPresetLabelRes(presetKey: String): Int = when (presetKey.trim().lowercase()) {
    "default" -> FeatureWorldToolsR.string.world_phototools_water_preset_default
    "clear tropical" -> FeatureWorldToolsR.string.world_phototools_water_preset_clear_tropical
    "glass calm" -> FeatureWorldToolsR.string.world_phototools_water_preset_glass_calm
    "deep ocean" -> FeatureWorldToolsR.string.world_phototools_water_preset_deep_ocean
    "murky" -> FeatureWorldToolsR.string.world_phototools_water_preset_murky
    else -> FeatureWorldToolsR.string.world_quick_prefs_sky_preset_region
}

@Composable
fun PhototoolsEnvironmentTabContent(
    host: ViewerHost,
    controlCap: GraphicsControlCapabilities,
    envLockedByRlva: Boolean,
    showMyEnvironments: Boolean,
    onShowMyEnvironmentsChange: (Boolean) -> Unit,
    onOpenEepEditor: () -> Unit,
    expandedAccordions: Set<String> = emptySet(),
    onToggleAccordion: (String) -> Unit = {},
) {
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()
    val weatherSettings by host.weatherSettings.collectAsStateWithLifecycle()
    val skyState by host.phototoolsSkyState.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    val backendCap = controlCap.backend
    val cs = MaterialTheme.colorScheme
    var matchResetSignal by remember { mutableIntStateOf(0) }

    fun resolveActiveWater(waterPreset: String = skyState.activeWaterPreset): Water = PhototoolsWaterPresets.resolveWaterForPreset(waterPreset)
        ?: host.session.environment.value.sample(System.currentTimeMillis() / 1000.0).water

    fun applyCustomSun(
        azimuthDeg: Float,
        elevationDeg: Float,
        base: Sky = Env.DEFAULT_SKY,
    ) {
        val sky =
            buildPhototoolsSky(
                base = base,
                azimuthDeg = azimuthDeg.toDouble(),
                elevationDeg = elevationDeg.toDouble(),
            )
        host.session.setFixedEnvironment(sky, resolveActiveWater())
    }

    fun applyWaterPreset(preset: String) {
        if (envLockedByRlva) return
        host.auroraWeather.setPhototoolsWaterPreset(preset)
        val resolvedWater = PhototoolsWaterPresets.resolveWaterForPreset(preset)
        if (resolvedWater == null) {
            if (skyState.activeAssetId == null && skyState.activePreset == "Region") {
                val _ = host.session.clearFixedEnvironment()
            } else {
                val nowSeconds = System.currentTimeMillis() / 1000.0
                val currentSky = host.session.environment.value.sample(nowSeconds).sky
                val _ = host.session.clearFixedEnvironment()
                val regionWater = host.session.environment.value.sample(nowSeconds).water
                host.session.setFixedEnvironment(currentSky, regionWater, skyState.activeAssetId)
            }
        } else {
            val currentSky = host.session.environment.value.sample(System.currentTimeMillis() / 1000.0).sky
            host.session.setFixedEnvironment(currentSky, resolvedWater, skyState.activeAssetId)
        }
    }

    // Live EEP Sky Presets & Sun Positioning
    ThemedSectionTitle(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_section_eep_sky),
        fillMaxWidth = true,
    )
    PhototoolsEepActionsSection(
        host = host,
        hasActiveInventoryPreset = skyState.activeAssetId != null,
        envLockedByRlva = envLockedByRlva,
        resetSignal = matchResetSignal,
        onShowMyEnvironmentsChange = onShowMyEnvironmentsChange,
        onOpenEepEditor = onOpenEepEditor,
    )
    if (envLockedByRlva) {
        Text(
            text = stringResource(UiComponentsR.string.world_phototools_sky_env_locked_rlva),
            style = MaterialTheme.typography.labelSmall,
            color = cs.tertiary,
            modifier = Modifier.testTag("phototools_rlva_env_locked"),
        )
    }
    if (skyState.activeAssetId != null) {
        ThemedChip(
            selected = true,
            enabled = !envLockedByRlva,
            onClick = { if (!envLockedByRlva) onShowMyEnvironmentsChange(true) },
            label = { Text(skyState.activePreset) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_active_inventory_preset"),
        )
    }
    if (showMyEnvironments) {
        MyEnvironmentsPickerSheet(
            host = host,
            onDismiss = { onShowMyEnvironmentsChange(false) },
        )
    }
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        for (preset in listOf("Region", "Midday", "Golden Hour", "Sunset", "Midnight")) {
            ThemedChip(
                selected = skyState.activeAssetId == null && skyState.activePreset == preset,
                enabled = !envLockedByRlva,
                onClick = {
                    if (envLockedByRlva) return@ThemedChip
                    matchResetSignal++
                    when (preset) {
                        "Region" -> {
                            host.auroraWeather.setPhototoolsSkyPreset("Region")
                            val activeWater = PhototoolsWaterPresets.resolveWaterForPreset(skyState.activeWaterPreset)
                            if (activeWater == null) {
                                val _ = host.session.clearFixedEnvironment()
                            } else {
                                val _ = host.session.clearFixedEnvironment()
                                val regionSky = host.session.environment.value.sample(System.currentTimeMillis() / 1000.0).sky
                                host.session.setFixedEnvironment(regionSky, activeWater)
                            }
                        }

                        "Midday" -> {
                            host.auroraWeather.setPhototoolsSkyPreset("Midday", azimuthDeg = 20f, elevationDeg = 76f)
                            host.session.setFixedEnvironment(middaySky(), resolveActiveWater())
                        }

                        "Golden Hour" -> {
                            host.auroraWeather.setPhototoolsSkyPreset("Golden Hour", azimuthDeg = 245f, elevationDeg = 18f)
                            host.session.setFixedEnvironment(goldenHourSky(), resolveActiveWater())
                        }

                        "Sunset" -> {
                            host.auroraWeather.setPhototoolsSkyPreset("Sunset", azimuthDeg = 265f, elevationDeg = 6f)
                            host.session.setFixedEnvironment(sunsetSky(), resolveActiveWater())
                        }

                        "Midnight" -> {
                            host.auroraWeather.setPhototoolsSkyPreset("Midnight", azimuthDeg = 180f, elevationDeg = -28f)
                            host.session.setFixedEnvironment(midnightSky(), resolveActiveWater())
                        }
                    }
                },
                label = { Text(stringResource(skyPresetLabelRes(preset))) },
                modifier = Modifier.testTag("phototools_eep_${preset.lowercase().replace(' ', '_')}"),
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_sun_azimuth),
            value = skyState.sunAzimuthDeg,
            enabled = !envLockedByRlva,
            onValueChange = {
                if (envLockedByRlva) return@ThemedLabeledSlider
                host.auroraWeather.setPhototoolsSkyPreset("Custom", azimuthDeg = it, elevationDeg = skyState.sunElevationDeg)
                applyCustomSun(it, skyState.sunElevationDeg)
            },
            valueRange = 0f..360f,
            unit = SliderValueUnit.DEGREES,
            sliderModifier = Modifier.testTag("phototools_sun_azimuth"),
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_sun_elevation),
            value = skyState.sunElevationDeg,
            enabled = !envLockedByRlva,
            onValueChange = {
                if (envLockedByRlva) return@ThemedLabeledSlider
                host.auroraWeather.setPhototoolsSkyPreset("Custom", azimuthDeg = skyState.sunAzimuthDeg, elevationDeg = it)
                applyCustomSun(skyState.sunAzimuthDeg, it)
            },
            valueRange = -35f..88f,
            unit = SliderValueUnit.DEGREES,
            sliderModifier = Modifier.testTag("phototools_sun_elevation"),
        )
    }

    PhototoolsWaterPresetSection(
        activeWaterPreset = skyState.activeWaterPreset,
        cloudsPaused = auroraSettings.cloudsPaused,
        envLockedByRlva = envLockedByRlva,
        onSelectWaterPreset = { applyWaterPreset(it) },
        onCloudsPausedChange = { paused ->
            if (!envLockedByRlva) {
                host.setAuroraCloudsPaused(paused)
            }
        },
    )

    val defaultAurora = remember { AuroraRenderSettings() }
    val atmosphereHasOverride = auroraSettings.skyAuroraForcePreview ||
        abs(auroraSettings.godRaysIntensity - defaultAurora.godRaysIntensity) > 0.01f ||
        abs(auroraSettings.skyAuroraIntensity - defaultAurora.skyAuroraIntensity) > 0.01f ||
        abs(auroraSettings.fogDensityMultiplier - defaultAurora.fogDensityMultiplier) > 0.01f ||
        abs(auroraSettings.bloomStrength - defaultAurora.bloomStrength) > 0.01f ||
        cinematicLook.bloomLensFlare
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_atmosphere_aurora),
        icon = LinkpointIcons.System.EffectsSparkle,
        expanded = "env_atmosphere" in expandedAccordions,
        onToggle = { onToggleAccordion("env_atmosphere") },
        hasActiveOverride = atmosphereHasOverride,
        activeBadgeTestTag = "phototools_accordion_active_env_atmosphere",
        headerAccessory = controlCap.optionalPostFxBadgeKey?.let { badgeKey ->
            { BackendCapabilityBadge(badgeKey.localizedLabel()) }
        },
        modifier = Modifier.testTag("phototools_accordion_env_atmosphere"),
    ) {
        controlCap.phototoolsPostFxNoticeKey?.let { noticeKey ->
            ThemedInlineStatusBanner(
                message = stringResource(
                    when (noticeKey) {
                        PhototoolsPostFxNoticeKey.BATTERY_SAVER ->
                            FeatureWorldToolsR.string.settings_graphics_phototools_postfx_battery_saver_notice

                        PhototoolsPostFxNoticeKey.THERMAL_THROTTLING ->
                            FeatureWorldToolsR.string.settings_graphics_phototools_postfx_thermal_notice

                        PhototoolsPostFxNoticeKey.THERMAL_PRE_THROTTLE ->
                            FeatureWorldToolsR.string.phototools_offscreen_disabled_thermal_pre_throttle

                        PhototoolsPostFxNoticeKey.CONSTRAINED_TIER ->
                            FeatureWorldToolsR.string.settings_graphics_phototools_postfx_constrained_notice

                        PhototoolsPostFxNoticeKey.GOVERNOR_CONSERVE ->
                            FeatureWorldToolsR.string.settings_graphics_phototools_postfx_governor_conserve_notice
                    },
                ),
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.Status.Info,
                modifier = Modifier.testTag("phototools_postfx_cap_notice"),
            )
        }
        ThemedChip(
            selected = controlCap.skyAuroraEnabled && auroraSettings.skyAuroraForcePreview,
            enabled = controlCap.skyAuroraEnabled && !envLockedByRlva,
            onClick = {
                if (!envLockedByRlva) {
                    host.setAuroraSkyForcePreview(!auroraSettings.skyAuroraForcePreview)
                }
            },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_phototools_force_sky_aurora_preview)) },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_aurora_preview"),
        )
        val phototoolsGodRaysBadgeLabel = controlCap.godRaysBadgeKey?.localizedLabel()
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_god_rays),
            summary = when (controlCap.godRaysSummaryKey) {
                OptionalPostFxSummaryKey.BATTERY_SAVER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_god_rays_summary_battery_saver)

                OptionalPostFxSummaryKey.THERMAL_THROTTLING,
                OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE,
                ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_god_rays_summary_thermal)

                OptionalPostFxSummaryKey.CONSTRAINED_TIER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_god_rays_summary_constrained)

                OptionalPostFxSummaryKey.GOVERNOR_CONSERVE ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_god_rays_summary_governor_conserve)

                OptionalPostFxSummaryKey.AVAILABLE -> null
            },
            value = auroraSettings.godRaysIntensity,
            enabled = controlCap.godRaysEnabled && !envLockedByRlva,
            onValueChange = {
                if (envLockedByRlva) return@ThemedLabeledSlider
                if (!auroraSettings.godRaysEnabled && it > 0.01f) {
                    host.setAuroraGodRaysEnabled(true)
                }
                host.setAuroraGodRaysIntensity(it)
            },
            valueRange = 0f..1f,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_god_rays_slider"),
            titleAccessory = phototoolsGodRaysBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
        )
        val phototoolsSkyAuroraBadgeLabel = controlCap.skyAuroraBadgeKey?.localizedLabel()
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_sky_aurora),
            summary = when (controlCap.skyAuroraSummaryKey) {
                OptionalPostFxSummaryKey.BATTERY_SAVER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_sky_aurora_summary_battery_saver)

                OptionalPostFxSummaryKey.THERMAL_THROTTLING,
                OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE,
                ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_sky_aurora_summary_thermal)

                OptionalPostFxSummaryKey.CONSTRAINED_TIER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_sky_aurora_summary_constrained)

                OptionalPostFxSummaryKey.GOVERNOR_CONSERVE ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_sky_aurora_summary_governor_conserve)

                OptionalPostFxSummaryKey.AVAILABLE -> null
            },
            value = auroraSettings.skyAuroraIntensity,
            enabled = controlCap.skyAuroraEnabled && !envLockedByRlva,
            onValueChange = {
                if (envLockedByRlva) return@ThemedLabeledSlider
                if (!auroraSettings.skyAuroraEnabled && it > 0.01f) {
                    host.auroraWeather.setAuroraSkyEnabled(true)
                }
                host.auroraWeather.setAuroraSkyIntensity(it)
            },
            valueRange = 0f..1f,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("phototools_aurora_intensity"),
            titleAccessory = phototoolsSkyAuroraBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_fog_density),
            value = auroraSettings.fogDensityMultiplier,
            enabled = !envLockedByRlva,
            onValueChange = {
                if (!envLockedByRlva) {
                    host.setAuroraFogDensityMultiplier(it)
                }
            },
            valueRange = 0f..2f,
            unit = SliderValueUnit.MULTIPLIER,
            sliderModifier = Modifier.testTag("phototools_fog_density"),
        )
        val phototoolsBloomBadgeLabel = controlCap.bloomStrengthBadgeKey?.localizedLabel()
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_phototools_bloom_strength),
            summary = when (controlCap.bloomStrengthSummaryKey(glowOn)) {
                BloomStrengthSummaryKey.UNSUPPORTED_ES2 ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_es2)

                BloomStrengthSummaryKey.BATTERY_SAVER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_battery_saver)

                BloomStrengthSummaryKey.THERMAL_THROTTLING,
                BloomStrengthSummaryKey.THERMAL_PRE_THROTTLE,
                ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_thermal)

                BloomStrengthSummaryKey.CONSTRAINED_TIER ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_constrained)

                BloomStrengthSummaryKey.GOVERNOR_CONSERVE ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_governor_conserve)

                BloomStrengthSummaryKey.NEEDS_GLOW ->
                    stringResource(FeatureWorldToolsR.string.settings_graphics_bloom_strength_summary_needs_glow)

                BloomStrengthSummaryKey.ENABLED -> null
            },
            value = auroraSettings.bloomStrength,
            onValueChange = {
                if (!envLockedByRlva) {
                    host.setAuroraBloomStrength(it)
                }
            },
            valueRange = 0f..1.5f,
            enabled = controlCap.isBloomStrengthEnabled(glowOn) && !envLockedByRlva,
            unit = SliderValueUnit.MULTIPLIER,
            sliderModifier = Modifier.testTag("phototools_bloom_strength"),
            titleAccessory = phototoolsBloomBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
        )
        val filamentBloomEnabled = controlCap.isFilamentBloomOptionsEnabled(glowOn)
        val filamentBloomBadgeLabel = controlCap.filamentBloomOptionsBadgeKey?.localizedLabel()
        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_bloom_lens_flare),
            summary = stringResource(FeatureWorldToolsR.string.world_phototools_bloom_lens_flare_summary),
            checked = controlCap.effectiveBloomLensFlareChecked(glowOn, cinematicLook.bloomLensFlare),
            onCheckedChange = {
                if (!envLockedByRlva) {
                    host.auroraWeather.updateCinematicLook(cinematicLook.copy(bloomLensFlare = it))
                }
            },
            enabled = filamentBloomEnabled && !envLockedByRlva,
            titleAccessory = filamentBloomBadgeLabel?.let { badgeLabel ->
                { BackendCapabilityBadge(badgeLabel) }
            },
            modifier = Modifier.testTag("phototools_bloom_lens_flare"),
        )

        backendCap.phototoolsGlesNotice?.let { noticeText ->
            ThemedInlineStatusBanner(
                message = noticeText,
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.Status.Info,
                modifier = Modifier.testTag("phototools_gles_notice"),
            )
        }
    }

    PhototoolsDynamicWeatherAccordion(
        host = host,
        weatherSettings = weatherSettings,
        controlCap = controlCap,
        envLockedByRlva = envLockedByRlva,
        expanded = "env_weather" in expandedAccordions,
        onToggle = { onToggleAccordion("env_weather") },
    )
}

@Composable
private fun PhototoolsDynamicWeatherAccordion(
    host: ViewerHost,
    weatherSettings: WeatherSettings,
    controlCap: GraphicsControlCapabilities,
    envLockedByRlva: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val weatherControlsEnabled = controlCap.auroraWeatherEnabled && !envLockedByRlva
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_aurora_dynamic_weather),
        icon = LinkpointIcons.World.Compass,
        expanded = expanded,
        onToggle = onToggle,
        hasActiveOverride = weatherSettings.preset != WeatherPreset.CLEAR,
        activeBadgeTestTag = "phototools_accordion_active_env_weather",
        headerAccessory = controlCap.auroraWeatherBadgeKey?.let { badgeKey ->
            {
                BackendCapabilityBadge(
                    label = badgeKey.localizedLabel(),
                    mergeSemantics = true,
                    modifier = Modifier.testTag("phototools_weather_capability_badge"),
                )
            }
        },
        modifier = Modifier.testTag("phototools_accordion_env_weather"),
    ) {
        val weatherNoticeMessage = when (controlCap.auroraWeatherSummaryKey) {
            AuroraWeatherSummaryKey.BATTERY_SAVER ->
                stringResource(FeatureWorldToolsR.string.settings_graphics_phototools_weather_battery_saver_notice)

            AuroraWeatherSummaryKey.OS_POWER_SAVER ->
                stringResource(FeatureWorldToolsR.string.settings_graphics_phototools_weather_os_power_saver_notice)

            AuroraWeatherSummaryKey.GAME_MODE_BATTERY ->
                stringResource(FeatureWorldToolsR.string.settings_graphics_phototools_weather_game_mode_battery_notice)

            AuroraWeatherSummaryKey.THERMAL_THROTTLING ->
                stringResource(FeatureWorldToolsR.string.settings_graphics_phototools_weather_thermal_notice)

            AuroraWeatherSummaryKey.CONSTRAINED_TIER ->
                pluralStringResource(
                    FeatureWorldToolsR.plurals.settings_graphics_phototools_weather_constrained_notice,
                    controlCap.auroraWeatherMaxDrops,
                    controlCap.auroraWeatherMaxDrops,
                )

            AuroraWeatherSummaryKey.GOVERNOR_CONSERVE ->
                stringResource(FeatureWorldToolsR.string.settings_graphics_phototools_weather_governor_conserve_notice)

            AuroraWeatherSummaryKey.AVAILABLE -> null
        }
        weatherNoticeMessage?.let { noticeMessage ->
            ThemedInlineStatusBanner(
                message = noticeMessage,
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.Status.Info,
                modifier = Modifier.testTag("phototools_weather_cap_notice"),
            )
        }
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            for (preset in WeatherPreset.entries) {
                ThemedChip(
                    selected = weatherSettings.preset == preset,
                    enabled = weatherControlsEnabled,
                    onClick = {
                        if (weatherControlsEnabled) {
                            host.auroraWeather.setWeatherPreset(preset)
                        }
                    },
                    label = { Text(stringResource(preset.labelRes())) },
                    modifier = Modifier.testTag("phototools_weather_${preset.name.lowercase()}"),
                )
            }
        }
        if (weatherSettings.preset != WeatherPreset.CLEAR) {
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_precipitation_intensity),
                value = weatherSettings.intensity,
                enabled = weatherControlsEnabled,
                onValueChange = {
                    if (weatherControlsEnabled) {
                        host.auroraWeather.updateWeatherSettings(weatherSettings.copy(intensity = it))
                    }
                },
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_weather_intensity"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_wind_strength),
                value = weatherSettings.windSpeed,
                enabled = weatherControlsEnabled,
                onValueChange = {
                    if (weatherControlsEnabled) {
                        host.auroraWeather.updateWeatherSettings(weatherSettings.copy(windSpeed = it))
                    }
                },
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_weather_wind"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_lightning_activity),
                value = weatherSettings.lightningFrequency,
                enabled = weatherControlsEnabled,
                onValueChange = {
                    if (weatherControlsEnabled) {
                        host.auroraWeather.updateWeatherSettings(weatherSettings.copy(lightningFrequency = it))
                    }
                },
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_weather_lightning"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_phototools_indoor_shelter_title),
                summary = stringResource(FeatureWorldToolsR.string.world_phototools_indoor_shelter_summary),
                checked = weatherSettings.shelterCullingEnabled,
                enabled = weatherControlsEnabled,
                onCheckedChange = {
                    if (weatherControlsEnabled) {
                        host.auroraWeather.updateWeatherSettings(weatherSettings.copy(shelterCullingEnabled = it))
                    }
                },
                modifier = Modifier.testTag("phototools_weather_shelter"),
            )
        }
    }
}

@Composable
private fun PhototoolsWaterPresetSection(
    activeWaterPreset: String,
    cloudsPaused: Boolean,
    envLockedByRlva: Boolean,
    onSelectWaterPreset: (String) -> Unit,
    onCloudsPausedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedHorizontalDivider()

    // Inline EEP Water Preset Picker & Cloud Drift Pause
    ThemedSectionTitle(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_section_water_preset),
        fillMaxWidth = true,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedIconButton(
            onClick = { onSelectWaterPreset(PhototoolsWaterPresets.stepPreset(activeWaterPreset, -1)) },
            enabled = !envLockedByRlva,
            modifier = Modifier.testTag("phototools_water_prev"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronLeft,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_phototools_water_prev_cd),
            )
        }
        ThemedSurface(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 40.dp),
            contentPadding = PaddingValues(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = densityTokens.cardPadding,
                ),
                vertical = densityTokens.compactSpacing,
            ),
            enabled = !envLockedByRlva,
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(waterPresetLabelRes(activeWaterPreset)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (envLockedByRlva) surfaceCs.onSurfaceVariant else surfaceCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("phototools_water_active_label"),
                )
            }
        }
        ThemedIconButton(
            onClick = { onSelectWaterPreset(PhototoolsWaterPresets.stepPreset(activeWaterPreset, 1)) },
            enabled = !envLockedByRlva,
            modifier = Modifier.testTag("phototools_water_next"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronRight,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_phototools_water_next_cd),
            )
        }
    }
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        for (preset in PhototoolsWaterPresets.PRESET_NAMES) {
            ThemedChip(
                selected = activeWaterPreset == preset,
                enabled = !envLockedByRlva,
                onClick = { onSelectWaterPreset(preset) },
                label = { Text(stringResource(waterPresetLabelRes(preset))) },
                modifier = Modifier.testTag("phototools_water_${preset.lowercase().replace(' ', '_')}"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_pause_clouds_title),
        summary = stringResource(FeatureWorldToolsR.string.world_phototools_pause_clouds_summary),
        checked = cloudsPaused,
        enabled = !envLockedByRlva,
        onCheckedChange = onCloudsPausedChange,
        modifier = Modifier.testTag("phototools_pause_clouds"),
    )
}
